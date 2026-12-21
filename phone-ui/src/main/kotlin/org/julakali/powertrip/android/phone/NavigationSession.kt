package org.julakali.powertrip.android.phone

import android.location.Location
import androidx.lifecycle.viewModelScope
import com.stadiamaps.ferrostar.core.AndroidTtsObserver
import com.stadiamaps.ferrostar.core.DefaultNavigationViewModel
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.annotation.valhalla.valhallaExtendedOSRMAnnotationPublisher
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider.Companion.toOkHttpClientProvider
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import com.stadiamaps.ferrostar.core.location.toUserLocation
import com.stadiamaps.ferrostar.core.withJsonOptions
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.julakali.powertrip.shared.currentLanguageTag
import org.julakali.powertrip.shared.domain.AppCoroutineDispatchers
import org.julakali.powertrip.shared.domain.Fix
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.LocationSource
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.WaypointKind
import uniffi.ferrostar.WellKnownRouteProvider
import uniffi.ferrostar.stepAdvanceDistanceEntryAndExit
import uniffi.ferrostar.stepAdvanceDistanceToEndOfStep
import java.time.Duration

/**
 * TEMPORARY: turn-by-turn routes come from FOSSGIS's public Valhalla, a
 * third-party fair-use server, because the backend's /v1/route carries no turn
 * instructions. Everything else the app asks goes to the PowerTrip backend.
 */
// TODO route through the PowerTrip backend once it passes Valhalla's response on
const val PUBLIC_VALHALLA_ROUTE_URL = "https://valhalla1.openstreetmap.de/route"

sealed interface NavigationSessionState {
    data object Idle : NavigationSessionState
    data object FindingRoute : NavigationSessionState
    data object Navigating : NavigationSessionState
    data object NoPosition : NavigationSessionState
    data object NoRoute : NavigationSessionState
}

/** Ferrostar's location feed, served from the app's one [LocationSource]. */
private class LocationSourceProvider(private val locations: LocationSource) : NavigationLocationProviding {

    override suspend fun lastLocation(): Location? = locations.currentFix()?.toLocation()

    override fun locationUpdates(intervalMillis: Long): Flow<Location> = locations.updates.map { it.toLocation() }
}

private fun Fix.toLocation() = Location("powertrip").apply {
    latitude = position.lat
    longitude = position.lon
    time = timestampMillis
    // Fix carries none; without one Ferrostar treats the position as useless.
    accuracy = ASSUMED_ACCURACY_M
    bearingDeg?.let { bearing = it.toFloat() }
    speedMps?.let { speed = it.toFloat() }
}

/** One turn-by-turn session for as long as the navigation page lives; leaving the page ends it. */
class NavigationSessionViewModel(
    private val core: FerrostarCore,
    private val locationProvider: NavigationLocationProviding,
    private val speech: AndroidTtsObserver,
    private val dispatchers: AppCoroutineDispatchers,
) : DefaultNavigationViewModel(core, valhallaExtendedOSRMAnnotationPublisher()) {

    private val session = MutableStateFlow<NavigationSessionState>(NavigationSessionState.Idle)
    val sessionState: StateFlow<NavigationSessionState> = session.asStateFlow()

    private var routing: Job? = null
    private var waypoints: List<LatLon> = emptyList()

    init {
        core.spokenInstructionObserver = speech
        speech.start()
    }

    /**
     * Routes from where the driver is through [waypoints] and navigates that.
     * Other waypoints replace the route under way; the same ones again change nothing.
     */
    fun navigate(waypoints: List<LatLon>) {
        val settled = session.value == NavigationSessionState.Navigating || session.value == NavigationSessionState.FindingRoute
        if (waypoints == this.waypoints && settled) return
        this.waypoints = waypoints
        route()
    }

    /** Another try after [NavigationSessionState.NoRoute] or [NavigationSessionState.NoPosition]. */
    fun retry() = route()

    private fun route() {
        routing?.cancel()
        routing = viewModelScope.launch {
            val wasNavigating = session.value == NavigationSessionState.Navigating
            if (!wasNavigating) session.value = NavigationSessionState.FindingRoute
            val from = locationProvider.lastLocation()
            if (from == null) {
                session.value = NavigationSessionState.NoPosition
                return@launch
            }
            val route = runCatching {
                withContext(dispatchers.io) {
                    core.getRoutes(
                        from.toUserLocation(),
                        waypoints.map { Waypoint(coordinate = GeographicCoordinate(it.lat, it.lon), kind = WaypointKind.BREAK) },
                    )
                }
            }.getOrNull()?.firstOrNull()
            when {
                route == null -> if (!wasNavigating) session.value = NavigationSessionState.NoRoute
                wasNavigating -> core.replaceRoute(route)
                else -> {
                    core.startNavigation(route)
                    session.value = NavigationSessionState.Navigating
                }
            }
        }
    }

    override fun stopNavigation() {
        routing?.cancel()
        core.stopNavigation()
        session.value = NavigationSessionState.Idle
    }

    override fun onCleared() {
        stopNavigation()
        speech.shutdown()
    }
}

private fun ferrostarCore(locationProvider: NavigationLocationProviding) = FerrostarCore(
    wellKnownRouteProvider = WellKnownRouteProvider.Valhalla(PUBLIC_VALHALLA_ROUTE_URL, "auto")
        .withJsonOptions(mapOf("units" to "kilometers", "language" to currentLanguageTag())),
    httpClient = OkHttpClient.Builder().callTimeout(Duration.ofSeconds(15)).build().toOkHttpClientProvider(),
    locationProvider = locationProvider,
    navigationControllerConfig = NavigationControllerConfig(
        WaypointAdvanceMode.WaypointWithinRange(100.0),
        stepAdvanceDistanceEntryAndExit(30u, 5u, 32u),
        stepAdvanceDistanceToEndOfStep(10u, 32u),
        RouteDeviationTracking.StaticThreshold(15U, 50.0),
        CourseFiltering.SNAP_TO_ROUTE,
    ),
)

val phoneNavigationModule = module {
    viewModel {
        val locationProvider = LocationSourceProvider(get())
        NavigationSessionViewModel(ferrostarCore(locationProvider), locationProvider, AndroidTtsObserver(androidContext()), get())
    }
}

private const val ASSUMED_ACCURACY_M = 10f
