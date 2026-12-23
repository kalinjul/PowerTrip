package org.julakali.powertrip.shared.ui

import org.julakali.powertrip.shared.domain.usecases.SwitchOffAcModeInteractor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt
import org.julakali.powertrip.shared.domain.RangeCalculator
import org.julakali.powertrip.shared.domain.VehicleRepository
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.julakali.powertrip.shared.ChargeStopsFeature
import org.julakali.powertrip.shared.domain.ChargeSite
import org.julakali.powertrip.shared.domain.CommittedTrip
import org.julakali.powertrip.shared.domain.DEFAULT_ASSUMED_SOC_PERCENT
import org.julakali.powertrip.shared.domain.Fix
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.StopArrival
import org.julakali.powertrip.shared.domain.TimeProvider
import org.julakali.powertrip.shared.domain.TripPlanResult
import org.julakali.powertrip.shared.domain.TripRepository
import org.julakali.powertrip.shared.domain.reportedByCar
import org.julakali.powertrip.shared.domain.usecases.EndTripInteractor
import org.julakali.powertrip.shared.domain.usecases.ReplanCommittedTripInteractor
import org.julakali.powertrip.shared.domain.usecases.RestoreTripInteractor

/** Where turn-by-turn navigation drives: what is still ahead, the next waypoint first. */
data class NavigationTarget(
    /** Guidance goes to the first; the rest follows after it. */
    val waypoints: List<LatLon>,
    val destinationName: String,
    /** What is known about reaching each of [waypoints]. */
    val arrivals: List<NavigationArrival>,
    val departedAtEpochMillis: Long,
)

data class NavigationArrival(
    /** The charging stop's number in the plan; `null` for the destination and for a charger picked on the way. */
    val stopIndex: Int?,
    val name: String,
    /** The stop's town, where the site store still knows it. */
    val place: String?,
    /** `null` for a charger picked on the way: no plan says when. */
    val minutesFromStart: Double?,
    /** For a charger picked on the way, only while the car measures its level. */
    val socPercent: Double?,
    /** Along the plan's route; `null` for a charger picked on the way. */
    val kmFromStart: Double?,
)

/** The drive stands at a charger and waits to go on. */
data class StopReached(
    val name: String,
    val place: String?,
    /** What the plan charges here; `null` for a charger picked on the way. */
    val chargeToPercent: Double?,
    val chargeMinutes: Double?,
    val arrivedAtEpochMillis: Long,
    /** The stop's number in the plan, as [NavigationArrival.stopIndex]. */
    val stopIndex: Int?,
    val position: LatLon,
    /** The plan this stop is of; `null` for a charger picked on the way. */
    val planCommittedAt: Long?,
)

sealed interface TripNavigationEvent {
    /** The destination is reached; the trip ended with that. */
    data object Arrived : TripNavigationEvent

    /** The trip went on from a picked charger with a level nobody measured or planned. */
    data class LevelAssumed(val socPercent: Double) : TripNavigationEvent
}

data class TripNavigationUiState(
    /** `null` with nothing to navigate: no committed trip and no charger picked. */
    val target: NavigationTarget? = null,
    /** Guided here. A trip can be active without: sent to another app, or the app was restarted. */
    val driving: Boolean = false,
    /** Guidance rests while this is set. */
    val atStop: StopReached? = null,
    /** A charger the driver picked is driven to first, with the trip waiting behind it. */
    val chargerFirst: Boolean = false,
)

/**
 * The committed trip as something to drive, one stretch at a time: to the next stop, a rest there,
 * and on with a fresh plan. A charger picked in "charge now" goes first.
 */
class TripNavigationViewModel(
    private val trips: TripRepository,
    private val feature: ChargeStopsFeature,
    private val replanCommittedTrip: ReplanCommittedTripInteractor,
    private val endTrip: EndTripInteractor,
    private val restoreTrip: RestoreTripInteractor,
    private val time: TimeProvider,
    private val vehicles: VehicleRepository,
    private val switchOffAcMode: SwitchOffAcModeInteractor,
) : ViewModel() {

    private data class Drive(
        val started: Boolean = false,
        val detour: ChargeSite? = null,
        /** Stops of the plan committed at [passedOf] that lie behind; a newer plan starts at its own first stop. */
        val passed: Int = 0,
        val passedOf: Long? = null,
        val atStop: StopReached? = null,
        /** The level known when [atStop] was reached; a different one on leaving was typed in there. */
        val levelAtStop: Double? = null,
    ) {
        fun passedOf(trip: CommittedTrip?): Int = passed.takeIf { trip != null && passedOf == trip.committedAtEpochMillis } ?: 0

        fun atStopOf(trip: CommittedTrip?): StopReached? = atStop?.takeIf { it.planCommittedAt == null || it.planCommittedAt == trip?.committedAtEpochMillis }
    }

    private val drive = MutableStateFlow(Drive())
    private var lastFix: Fix? = null
    private var ended: Pair<CommittedTrip?, Drive>? = null

    private val events = MutableStateFlow<TripNavigationEvent?>(null)
    val event: StateFlow<TripNavigationEvent?> = events.asStateFlow()

    private val kmToNext = MutableStateFlow<Double?>(null)

    // No plan covers a picked charger, so its arrival level is only known from a level the car measures.
    private val detourSocPercent = combine(kmToNext, feature.currentEnergy, vehicles.vehicle) { km, energy, vehicle ->
        if (km == null || vehicle == null || energy == null || !energy.reportedByCar) return@combine null
        RangeCalculator.socOnArrivalPercent(vehicle, energy.socPercent, km).roundToInt().toDouble()
    }.distinctUntilChanged()

    val uiState: StateFlow<TripNavigationUiState> = combine(trips.state, drive, detourSocPercent) { state, drive, detourSoc ->
        uiState(state.committed, drive, detourSoc)
    }.stateIn(viewModelScope, WhileUiSubscribed, uiState(trips.state.value.committed, drive.value, null))

    init {
        // The next trip waits for its own start.
        viewModelScope.launch {
            trips.state.collect { state -> if (state.committed == null) drive.update { if (it.detour == null) Drive() else it.copy(passed = 0, passedOf = null) } }
        }
    }

    fun start() {
        drive.update { it.copy(started = trips.state.value.committed != null || it.detour != null) }
        endAcMode()
    }

    private fun endAcMode() {
        viewModelScope.launch { switchOffAcMode(Unit) }
    }

    /** How far guidance still has to the waypoint it drives to; `null` while it has no route. */
    fun onDriveProgress(kmToNext: Double?) {
        this.kmToNext.value = kmToNext
    }

    /** Drives to a charger the driver picked first; the trip, if there is one, goes on from there. */
    fun startTo(charger: ChargeSite) {
        kmToNext.value = null
        val trip = trips.state.value.committed
        drive.update {
            val headedThere = it.detour == null && trip?.plan?.stops?.getOrNull(it.passedOf(trip))?.site?.id == charger.id
            if (headedThere) it.copy(started = true) else it.copy(started = true, detour = charger, atStop = null)
        }
        endAcMode()
    }

    /** Ends the drive and the trip with it. */
    fun end() {
        val trip = trips.state.value.committed
        ended = trip to drive.value
        drive.value = Drive()
        if (trip != null) viewModelScope.launch { endTrip(Unit) }
    }

    /** Gives up the picked charger alone; the trip goes on as planned. */
    fun dropCharger() {
        val current = drive.value
        if (current.detour == null) return
        ended = trips.state.value.committed to current
        drive.value = current.copy(detour = null, atStop = current.atStop?.takeIf { it.planCommittedAt != null })
    }

    /** Takes back the last [end] or [dropCharger]: the trip and where the drive stood in it. */
    fun undoEnd() {
        val (trip, driven) = ended ?: return
        ended = null
        viewModelScope.launch {
            if (trip != null && trips.state.value.committed == null) restoreTrip(trip)
            drive.value = driven
        }
    }

    fun onEventHandled() {
        events.value = null
    }

    /** On from the stop: the rest of the trip is planned anew from here, with what was charged. */
    fun continueDrive() {
        val trip = trips.state.value.committed
        val reached = drive.value.atStopOf(trip) ?: return
        val level = feature.currentEnergy.value
        // The car's level, or one the driver typed in at the stop, beats what the plan charged or an assumption.
        val levelKnown = level.reportedByCar || level?.socPercent != drive.value.levelAtStop
        drive.update {
            when {
                reached.planCommittedAt == null -> it.copy(detour = null, atStop = null, started = trip != null)
                else -> it.copy(atStop = null, passed = it.passedOf(trip) + 1, passedOf = trip?.committedAtEpochMillis)
            }
        }
        if (trip == null) return
        val from = lastFix?.position ?: reached.position
        // A failed re-plan leaves the old plan's remaining stops to drive.
        viewModelScope.launch {
            val charged = (reached.chargeToPercent ?: DEFAULT_ASSUMED_SOC_PERCENT).takeUnless { levelKnown }
            val result = replanCommittedTrip(ReplanCommittedTripInteractor.Params(from, charged)).getOrNull()
            if (charged != null && reached.chargeToPercent == null && result is TripPlanResult.Planned) {
                events.value = TripNavigationEvent.LevelAssumed(charged)
            }
        }
    }

    /**
     * A fix from the drive's own location stream: the browsing one skips fixes
     * while the car stands, which is when a stop is reached.
     */
    fun onDriveFix(fix: Fix) {
        val trip = trips.state.value.committed
        val current = drive.value
        if (!current.started) return
        lastFix = fix
        val reached = current.atStopOf(trip)
        if (reached != null) {
            if (StopArrival.left(fix, reached.position)) continueDrive()
            return
        }
        val next = nextStop(trip, current)
        if (next == null) {
            if (trip != null && StopArrival.reached(fix, trip.plan.destination.position)) arrive()
            return
        }
        if (StopArrival.reached(fix, next.position)) {
            drive.update { it.copy(atStop = next.copy(arrivedAtEpochMillis = time.nowMillis()), levelAtStop = feature.currentEnergy.value?.socPercent) }
        }
    }

    private fun arrive() {
        ended = null
        drive.value = Drive()
        events.value = TripNavigationEvent.Arrived
        viewModelScope.launch { endTrip(Unit) }
    }

    /** The charger guidance goes to, as the stop it will be once reached; `null` on the way to the destination. */
    private fun nextStop(trip: CommittedTrip?, drive: Drive): StopReached? {
        drive.detour?.let { charger ->
            return StopReached(charger.operator ?: charger.name, charger.address?.town, null, null, 0L, null, charger.position, planCommittedAt = null)
        }
        val index = drive.passedOf(trip)
        val stop = trip?.plan?.stops?.getOrNull(index) ?: return null
        return StopReached(
            name = stop.site.operator ?: stop.site.name,
            place = stop.site.address?.town,
            chargeToPercent = stop.departureSocPercent,
            chargeMinutes = stop.chargeMinutes,
            arrivedAtEpochMillis = 0L,
            stopIndex = index + 1,
            position = stop.site.position,
            planCommittedAt = trip.committedAtEpochMillis,
        )
    }

    private fun uiState(trip: CommittedTrip?, drive: Drive, detourSocPercent: Double?): TripNavigationUiState {
        val passed = drive.passedOf(trip)
        val planned = trip?.plan?.let { plan ->
            plan.stops.mapIndexed { i, stop ->
                stop.site.position to NavigationArrival(
                    stopIndex = i + 1,
                    name = stop.site.operator ?: stop.site.name,
                    place = stop.site.address?.town,
                    minutesFromStart = stop.arrivalMinutesFromStart,
                    socPercent = stop.arrivalSocPercent,
                    kmFromStart = stop.kmFromStart,
                )
            }.drop(passed) + (plan.destination.position to
                NavigationArrival(null, plan.destination.name, null, plan.totalMinutes, plan.arrivalSocPercent, plan.route.distanceKm))
        }.orEmpty()
        val detour = drive.detour?.let { it.position to NavigationArrival(null, it.operator ?: it.name, it.address?.town, null, detourSocPercent, null) }
        val ahead = listOfNotNull(detour) + planned
        val target = ahead.takeIf { it.isNotEmpty() }?.let {
            NavigationTarget(
                waypoints = ahead.map { it.first },
                destinationName = trip?.plan?.destination?.name ?: ahead.last().second.name,
                arrivals = ahead.map { it.second },
                departedAtEpochMillis = trip?.committedAtEpochMillis ?: time.nowMillis(),
            )
        }
        return TripNavigationUiState(
            target = target,
            driving = drive.started && target != null,
            atStop = drive.atStopOf(trip).takeIf { drive.started },
            chargerFirst = drive.started && drive.detour != null && trip != null,
        )
    }
}
