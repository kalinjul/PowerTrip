package org.julakali.powertrip.android.phone

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import org.julakali.powertrip.shared.domain.Fix
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.LocationSource
import org.julakali.powertrip.shared.domain.cancellableRunCatching
import org.julakali.powertrip.shared.logWarning

sealed interface NavigationSessionState {
    data object Idle : NavigationSessionState
    data object FindingRoute : NavigationSessionState

    /**
     * [routeOutdated]: the trip was re-planned, but the new route didn't come
     * and the old one is still guided. [rerouting] while another try runs.
     * [to]: the waypoints of the route actually guided, the old ones until a new route arrives.
     */
    data class Navigating(
        val routeOutdated: Boolean = false,
        val rerouting: Boolean = false,
        val to: List<LatLon> = emptyList(),
    ) : NavigationSessionState

    /** Waiting for the first fix; routing goes on by itself once it is there. */
    data object NoPosition : NavigationSessionState
    data object NoRoute : NavigationSessionState
}

/** What a session needs from the turn-by-turn library. */
interface TurnByTurnEngine {
    /** Routes from [from] through [waypoints] and guides along that, replacing a route under way. Throws when no route comes. */
    suspend fun guide(from: Fix, waypoints: List<LatLon>)

    fun stop()
}

/** One drive along a trip's waypoints: what is being routed or guided, and how that went. */
class NavigationSession(private val engine: TurnByTurnEngine, private val locations: LocationSource) {

    private val session = MutableStateFlow<NavigationSessionState>(NavigationSessionState.Idle)
    val state: StateFlow<NavigationSessionState> = session.asStateFlow()

    private var wanted: List<LatLon> = emptyList()

    /** Whether [waypoints] are already on their way to a route, or guided along. */
    fun follows(waypoints: List<LatLon>): Boolean = waypoints == wanted && when (val current = session.value) {
        NavigationSessionState.FindingRoute, NavigationSessionState.NoPosition -> true
        is NavigationSessionState.Navigating -> !current.routeOutdated || current.rerouting
        NavigationSessionState.Idle, NavigationSessionState.NoRoute -> false
    }

    suspend fun navigate(waypoints: List<LatLon>) {
        wanted = waypoints
        route()
    }

    /** Another try for the waypoints that didn't get their route. */
    suspend fun retry() = route()

    private suspend fun route() {
        val underWay = session.value as? NavigationSessionState.Navigating
        session.value = underWay?.copy(rerouting = underWay.routeOutdated) ?: NavigationSessionState.FindingRoute
        cancellableRunCatching {
            val from = locations.currentFix() ?: run {
                if (underWay == null) session.value = NavigationSessionState.NoPosition
                locations.updates.first()
            }
            engine.guide(from, wanted)
        }.onSuccess {
            session.value = NavigationSessionState.Navigating(to = wanted)
        }.onFailure { failure ->
            logWarning("No turn-by-turn route", failure)
            session.value = underWay?.copy(routeOutdated = true, rerouting = false) ?: NavigationSessionState.NoRoute
        }
    }

    fun stop() {
        engine.stop()
        session.value = NavigationSessionState.Idle
    }
}
