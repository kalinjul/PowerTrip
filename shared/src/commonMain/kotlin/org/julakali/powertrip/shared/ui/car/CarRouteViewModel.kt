package org.julakali.powertrip.shared.ui.car

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.julakali.powertrip.shared.ChargeStopsFeature
import org.julakali.powertrip.shared.domain.Destination
import org.julakali.powertrip.shared.domain.Fix
import org.julakali.powertrip.shared.domain.StartChoice
import org.julakali.powertrip.shared.domain.TripPlan
import org.julakali.powertrip.shared.domain.TripPlanResult
import org.julakali.powertrip.shared.domain.TripRepository
import org.julakali.powertrip.shared.domain.TripState
import org.julakali.powertrip.shared.domain.reportedByCar
import org.julakali.powertrip.shared.domain.usecases.CommitTripInteractor
import org.julakali.powertrip.shared.domain.usecases.PlanTripInteractor
import org.julakali.powertrip.shared.domain.usecases.ReplanCommittedTripInteractor
import org.julakali.powertrip.shared.ui.WhileUiSubscribed
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface CarRouteUiState {

    data class Loading(val waitingForLocation: Boolean) : CarRouteUiState

    /** Never [TripPlanResult.Planned]. */
    data class Failed(val result: TripPlanResult) : CarRouteUiState

    /** No stops means the destination is in reach without charging. */
    data class Ready(val plan: TripPlan) : CarRouteUiState

    /** The active route ended elsewhere; the screen leaves. */
    data object Ended : CarRouteUiState
}

/**
 * The route to [destination] with its charging stops, planned here with the
 * live charge state — or, for an [activeRoute], the committed trip as the
 * phone keeps it.
 */
class CarRouteViewModel(
    private val feature: ChargeStopsFeature,
    private val destination: Destination,
    private val activeRoute: Boolean,
    private val planTrip: PlanTripInteractor,
    private val replanCommittedTrip: ReplanCommittedTripInteractor,
    private val commitTrip: CommitTripInteractor,
    trips: TripRepository,
) : ViewModel() {

    /** Why the last attempt found no plan; `null` after a success. */
    private val failure = MutableStateFlow<TripPlanResult?>(null)

    val uiState: StateFlow<CarRouteUiState> = combine(
        trips.state,
        planTrip.inProgress,
        replanCommittedTrip.inProgress,
        failure,
        feature.currentFix,
    ) { state, planning, replanning, failed, fix ->
        val plan = shownPlan(state)
        when {
            activeRoute && state.committed == null -> CarRouteUiState.Ended
            planning || replanning -> CarRouteUiState.Loading(waitingForLocation = fix == null)
            failed != null -> CarRouteUiState.Failed(failed)
            plan == null -> CarRouteUiState.Loading(waitingForLocation = fix == null)
            else -> CarRouteUiState.Ready(plan)
        }
    }.stateIn(viewModelScope, WhileUiSubscribed, CarRouteUiState.Loading(waitingForLocation = true))

    init {
        if (!activeRoute) {
            viewModelScope.launch { plan(feature.currentFix.filterNotNull().first()) }
        }
    }

    // A trip the phone plans to the same destination counts too.
    private fun shownPlan(state: TripState): TripPlan? =
        if (activeRoute) {
            state.committed?.plan
        } else {
            state.planned?.takeIf { it.destination.position == destination.position }
        }

    /** Plans again with the freshest position and charge state. */
    fun onRefresh() {
        val fix = feature.currentFix.value ?: return
        viewModelScope.launch {
            if (activeRoute) replan(fix, socPercent = feature.currentEnergy.value?.socPercent, storeSoc = false) else plan(fix)
        }
    }

    /**
     * "Neu planen": with the car reporting its charge, plans right away and
     * returns `true`; otherwise `false`, and the caller asks for the level,
     * which comes back through [onReplanWith].
     */
    fun onReplanRequested(): Boolean {
        if (!feature.currentEnergy.value.reportedByCar) return false
        onRefresh()
        return true
    }

    /**
     * Navigation started from a plan made here: it becomes the committed
     * trip, as sending it to Maps does on the phone. An active route is
     * committed already.
     */
    fun onNavigationStarted() {
        if (activeRoute) return
        val plan = (uiState.value as? CarRouteUiState.Ready)?.plan ?: return
        viewModelScope.launch {
            commitTrip(CommitTripInteractor.Params(plan, startSocPercent = feature.currentEnergy.value?.socPercent))
        }
    }

    /** Re-plans from the level just picked, which is kept as the stored one. */
    fun onReplanWith(socPercent: Int) {
        val fix = feature.currentFix.value ?: return
        viewModelScope.launch { replan(fix, socPercent.toDouble(), storeSoc = true) }
    }

    /** The plan had a gap only other networks could close: plans again with all of them. */
    fun onPlanWithAllNetworks() {
        val fix = feature.currentFix.value ?: return
        viewModelScope.launch {
            if (activeRoute) {
                replan(fix, socPercent = feature.currentEnergy.value?.socPercent, storeSoc = false, allNetworks = true)
            } else {
                plan(fix, allNetworks = true)
            }
        }
    }

    private suspend fun replan(fix: Fix, socPercent: Double?, storeSoc: Boolean, allNetworks: Boolean = false) {
        val result = replanCommittedTrip(
            ReplanCommittedTripInteractor.Params(from = fix.position, socPercent = socPercent, storeSoc = storeSoc, allNetworks = allNetworks),
        ).getOrDefault(TripPlanResult.NoRoute)
        failure.value = result?.takeUnless { it is TripPlanResult.Planned }
    }

    private suspend fun plan(fix: Fix, allNetworks: Boolean = false) {
        val result = planTrip(
            PlanTripInteractor.Params(
                from = fix.position,
                destination = destination,
                startSocPercent = feature.currentEnergy.value?.socPercent,
                start = StartChoice.CurrentPosition,
                allNetworks = allNetworks,
            ),
        ).getOrDefault(TripPlanResult.NoRoute)
        failure.value = result?.takeUnless { it is TripPlanResult.Planned }
    }
}
