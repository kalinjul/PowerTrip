package org.julakali.powertrip.shared.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.julakali.powertrip.shared.ChargeStopsFeature
import org.julakali.powertrip.shared.domain.ChargeNowCandidate
import org.julakali.powertrip.shared.domain.ChargeNowResult
import org.julakali.powertrip.shared.domain.usecases.ChargeNowObserver
import org.julakali.powertrip.shared.domain.usecases.RefreshChargeNowInteractor
import org.julakali.powertrip.shared.domain.usecases.RouteToChargerInteractor
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.TripPlan
import org.julakali.powertrip.shared.domain.TripRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The best chargers around the current position, ranked. */
sealed interface ChargeNowUiState {

    /** No location yet. */
    data object NoPosition : ChargeNowUiState

    data object Loading : ChargeNowUiState

    data class Ready(val result: ChargeNowResult) : ChargeNowUiState
}

/** The phone's "Charge now" sheet, whose candidates the map shows while it is open. */
sealed interface ChargeNowSheetUiState {

    data object Closed : ChargeNowSheetUiState

    data class Open(
        val content: ChargeNowUiState,
        /** The driver's pick; `null` until there is one. */
        val selectedSiteId: String? = null,
        /** The road to the driver's pick; `null` while it is on its way, and when it didn't come. */
        val routeToSelected: Route? = null,
        /** During a drive: the chargers ahead on the trip's route, not the ones around. */
        val alongRoute: Boolean = false,
    ) : ChargeNowSheetUiState {

        val result: ChargeNowResult? = (content as? ChargeNowUiState.Ready)?.result

        /** The place of [selected] in the list: the driver's pick, else the nearest. */
        val selectedRank: Int? = result?.let { result ->
            selectedSiteId?.let(result::rankOf) ?: 1.takeUnless { result.isEmpty }
        }

        /** The candidate the list and the map highlight. */
        val selected: ChargeNowCandidate? = selectedRank?.let { result?.atRank(it) }
    }
}

/** "Charge now": ranks what is nearby, or during a drive what lies ahead on the trip, from where the sheet was opened. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChargeNowViewModel(
    private val feature: ChargeStopsFeature,
    private val observeChargeNow: ChargeNowObserver,
    private val refreshChargeNow: RefreshChargeNowInteractor,
    private val routeToCharger: RouteToChargerInteractor,
    private val trips: TripRepository,
) : ViewModel() {

    private val open = MutableStateFlow(false)
    private val selectedSiteId = MutableStateFlow<String?>(null)
    private val routeToSelected = MutableStateFlow<Route?>(null)
    private val alongRoute = MutableStateFlow(false)
    private var openedAt: LatLon? = null
    private var refreshJob: Job? = null
    private var refill: (() -> Unit)? = null
    private var listShown = false
    private var othersAsked = false
    private var routeJob: Job? = null

    // Subscribed only while open, so a reopened sheet never shows the last opening's result.
    val uiState: StateFlow<ChargeNowSheetUiState> = open.flatMapLatest { open ->
        if (open) combine(content().onEach(::routeToNearest), selectedSiteId, routeToSelected, alongRoute, ChargeNowSheetUiState::Open) else flowOf(ChargeNowSheetUiState.Closed)
    }.stateIn(viewModelScope, WhileUiSubscribed, ChargeNowSheetUiState.Closed)

    private fun content(): Flow<ChargeNowUiState> = combine(
        observeChargeNow.flow,
        refreshChargeNow.inProgress,
    ) { result, refreshing ->
        when {
            result == null -> ChargeNowUiState.NoPosition
            // Nothing stored yet: wait for the refill rather than say "nothing nearby".
            result.isEmpty && refreshing -> ChargeNowUiState.Loading
            alongRoute.value && result.relaxed.isNotEmpty() -> widened(result, refreshing)
            else -> ChargeNowUiState.Ready(result).also { listShown = true }
        }
    }.onStart { emit(ChargeNowUiState.Loading) }

    /** On a trip other networks were let in: what the store holds of them is chance until a refill has asked. */
    private fun widened(result: ChargeNowResult, refreshing: Boolean): ChargeNowUiState {
        if (!refreshing && !othersAsked) refill?.invoke()
        othersAsked = true
        // A list already on screen changes in place rather than blink.
        return if (refreshing && !listShown) ChargeNowUiState.Loading else ChargeNowUiState.Ready(result).also { listShown = true }
    }

    /** The sheet was opened: rank what is around the current position. */
    fun onSheetOpened() = openSheet(along = null)

    /** Opened during a drive: rank what lies ahead on the trip, or around when there is none. */
    fun onSheetOpenedWhileDriving() = openSheet(along = trips.state.value.committed?.plan)

    private fun openSheet(along: TripPlan?) {
        val stops = along?.stops.orEmpty().map { it.site.position }
        val position = feature.currentFix.value?.position
        alongRoute.value = along != null
        openedAt = position
        selectedSiteId.value = null
        forgetRoute()
        observeChargeNow(ChargeNowObserver.Params(position, along?.route, stops, along?.chargers))
        listShown = false
        othersAsked = false
        refreshJob?.cancel()
        // A failed refill leaves the stored sites to rank.
        refill = position?.let {
            {
                refreshJob?.cancel()
                refreshJob = viewModelScope.launch { refreshChargeNow(RefreshChargeNowInteractor.Params(it, along?.route, stops, along?.chargers)) }
            }
        }
        refill?.invoke()
        open.value = true
    }

    fun onSheetClosed() {
        open.value = false
        refreshJob?.cancel()
        forgetRoute()
    }

    /** A card or a map marker was tapped. */
    fun onCandidateSelected(siteId: String) {
        if (siteId == selectedSiteId.value) return
        selectedSiteId.value = siteId
        forgetRoute()
        val result = (uiState.value as? ChargeNowSheetUiState.Open)?.result ?: return
        result.rankOf(siteId)?.let(result::atRank)?.let(::routeTo)
    }

    /** The nearest is the pick until the driver makes one, so its road is fetched unasked. */
    private fun routeToNearest(content: ChargeNowUiState) {
        if (selectedSiteId.value != null || routeJob != null) return
        (content as? ChargeNowUiState.Ready)?.result?.atRank(1)?.let(::routeTo)
    }

    private fun routeTo(candidate: ChargeNowCandidate) {
        val from = openedAt ?: return
        routeJob = viewModelScope.launch {
            routeToSelected.value = routeToCharger(RouteToChargerInteractor.Params(from, candidate.site.position)).getOrNull()
        }
    }

    private fun forgetRoute() {
        routeJob?.cancel()
        routeJob = null
        routeToSelected.value = null
    }
}
