package org.julakali.powertrip.shared.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.julakali.powertrip.shared.domain.CommittedTrip
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.TripRepository

/** Where turn-by-turn navigation drives: the charging stops in order, then the destination. */
data class NavigationTarget(val waypoints: List<LatLon>, val destinationName: String)

data class TripNavigationUiState(
    /** `null` without a committed trip: nothing to navigate. */
    val target: NavigationTarget? = null,
)

/** The committed trip as something to navigate; a re-plan changes the target, ending the trip clears it. */
class TripNavigationViewModel(trips: TripRepository) : ViewModel() {

    val uiState: StateFlow<TripNavigationUiState> = trips.state
        .map { it.committed.toUiState() }
        .stateIn(viewModelScope, WhileUiSubscribed, trips.state.value.committed.toUiState())
}

private fun CommittedTrip?.toUiState() = TripNavigationUiState(
    target = this?.plan?.let { plan ->
        NavigationTarget(
            waypoints = plan.stops.map { it.site.position } + plan.destination.position,
            destinationName = plan.destination.name,
        )
    },
)
