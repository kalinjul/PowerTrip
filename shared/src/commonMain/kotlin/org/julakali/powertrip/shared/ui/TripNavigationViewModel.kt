package org.julakali.powertrip.shared.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.julakali.powertrip.shared.domain.CommittedTrip
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.TripRepository

/** Where turn-by-turn navigation drives: the charging stops in order, then the destination. */
data class NavigationTarget(
    val waypoints: List<LatLon>,
    val destinationName: String,
    /** What the plan says about reaching each of [waypoints]. */
    val arrivals: List<NavigationArrival>,
    val departedAtEpochMillis: Long,
)

data class NavigationArrival(
    /** The charging stop's number; `null` for the destination. */
    val stopIndex: Int?,
    val name: String,
    /** The stop's town, where the site store still knows it. */
    val place: String?,
    val minutesFromStart: Double,
    val socPercent: Double,
)

data class TripNavigationUiState(
    /** `null` without a committed trip: nothing to navigate. */
    val target: NavigationTarget? = null,
    /** The driver started turn-by-turn along [target]. */
    val driving: Boolean = false,
)

/** The committed trip as something to navigate; a re-plan changes the target, ending the trip clears it. */
class TripNavigationViewModel(private val trips: TripRepository) : ViewModel() {

    private val started = MutableStateFlow(false)

    val uiState: StateFlow<TripNavigationUiState> = combine(trips.state, started) { state, started ->
        state.committed.toUiState(started)
    }.stateIn(viewModelScope, WhileUiSubscribed, trips.state.value.committed.toUiState(started = false))

    init {
        // The next trip waits for its own start.
        viewModelScope.launch {
            trips.state.collect { if (it.committed == null) started.value = false }
        }
    }

    fun start() {
        started.value = trips.state.value.committed != null
    }

    /** Ends the drive; the trip itself stays under way. */
    fun stop() {
        started.value = false
    }
}

private fun CommittedTrip?.toUiState(started: Boolean): TripNavigationUiState {
    val target = this?.plan?.let { plan ->
        NavigationTarget(
            waypoints = plan.stops.map { it.site.position } + plan.destination.position,
            destinationName = plan.destination.name,
            arrivals = plan.stops.mapIndexed { i, stop ->
                NavigationArrival(
                    stopIndex = i + 1,
                    name = stop.site.operator ?: stop.site.name,
                    place = stop.site.address?.town,
                    minutesFromStart = stop.arrivalMinutesFromStart,
                    socPercent = stop.arrivalSocPercent,
                )
            } + NavigationArrival(null, plan.destination.name, null, plan.totalMinutes, plan.arrivalSocPercent),
            departedAtEpochMillis = committedAtEpochMillis,
        )
    }
    return TripNavigationUiState(target = target, driving = started && target != null)
}
