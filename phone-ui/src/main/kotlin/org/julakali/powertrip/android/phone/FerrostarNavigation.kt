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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.julakali.powertrip.shared.currentLanguageTag
import org.julakali.powertrip.shared.data.FusedLocationSource
import org.julakali.powertrip.shared.domain.AppCoroutineDispatchers
import org.julakali.powertrip.shared.domain.Fix
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.LocationSource
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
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
 * instructions. It gets the driver's position and the trip's stops.
 */
// TODO route through the PowerTrip backend once it passes Valhalla's response on
const val PUBLIC_VALHALLA_ROUTE_URL = "https://valhalla1.openstreetmap.de/route"

private class LocationSourceProvider(private val locations: LocationSource) : NavigationLocationProviding {

    override suspend fun lastLocation(): Location? = locations.currentFix()?.toLocation()

    // The source behind this already runs at navigation's rate.
    override fun locationUpdates(intervalMillis: Long): Flow<Location> = locations.updates.map { it.toLocation() }
}

private fun Fix.toLocation() = Location("powertrip").apply {
    latitude = position.lat
    longitude = position.lon
    time = timestampMillis
    // TODO carry the real accuracy in Fix; Ferrostar ignores a position without one
    accuracy = ASSUMED_ACCURACY_M
    bearingDeg?.let { bearing = it.toFloat() }
    speedMps?.let { speed = it.toFloat() }
}

private class FerrostarEngine(
    private val core: FerrostarCore,
    private val dispatchers: AppCoroutineDispatchers,
) : TurnByTurnEngine {

    private var guiding = false

    override suspend fun guide(from: Fix, waypoints: List<LatLon>) {
        val route = withContext(dispatchers.io) {
            core.getRoutes(
                from.toLocation().toUserLocation(),
                waypoints.map { Waypoint(coordinate = GeographicCoordinate(it.lat, it.lon), kind = WaypointKind.BREAK) },
            )
        }.first()
        if (guiding) {
            core.replaceRoute(route)
        } else {
            core.startNavigation(route)
            guiding = true
        }
    }

    override fun stop() {
        core.stopNavigation()
        guiding = false
    }
}

/** The navigation page's session, as the view model Ferrostar's map reads; leaving the page ends it. */
class NavigationSessionViewModel(
    core: FerrostarCore,
    private val session: NavigationSession,
    private val speech: AndroidTtsObserver,
) : DefaultNavigationViewModel(core, valhallaExtendedOSRMAnnotationPublisher()) {

    val sessionState: StateFlow<NavigationSessionState> = session.state

    private var routing: Job? = null

    init {
        speech.start()
    }

    /** A re-plan's waypoints replace the route under way; the same ones again change nothing. */
    fun navigate(waypoints: List<LatLon>) {
        if (session.follows(waypoints)) return
        route { session.navigate(waypoints) }
    }

    fun retry() = route { session.retry() }

    private fun route(request: suspend () -> Unit) {
        routing?.cancel()
        routing = viewModelScope.launch { request() }
    }

    override fun stopNavigation() {
        routing?.cancel()
        session.stop()
    }

    override fun onCleared() {
        stopNavigation()
        speech.shutdown()
    }
}

// Ferrostar's view model reads the observer when it is built, so it is set here.
private fun ferrostarCore(locationProvider: NavigationLocationProviding, http: OkHttpClient, speech: AndroidTtsObserver) = FerrostarCore(
    wellKnownRouteProvider = WellKnownRouteProvider.Valhalla(PUBLIC_VALHALLA_ROUTE_URL, "auto")
        .withJsonOptions(mapOf("units" to "kilometers", "language" to currentLanguageTag().substringBefore('-'))),
    httpClient = http.toOkHttpClientProvider(),
    locationProvider = locationProvider,
    navigationControllerConfig = NavigationControllerConfig(
        WaypointAdvanceMode.WaypointWithinRange(100.0),
        stepAdvanceDistanceEntryAndExit(30u, 5u, 32u),
        stepAdvanceDistanceToEndOfStep(10u, 32u),
        RouteDeviationTracking.StaticThreshold(15U, 50.0),
        CourseFiltering.SNAP_TO_ROUTE,
    ),
).apply { spokenInstructionObserver = speech }

private val NavigationLocation = named("navigationLocation")

val phoneNavigationModule = module {
    // Every second and every metre: the browsing map's sparse fixes skip whole manoeuvres.
    single<LocationSource>(NavigationLocation) {
        FusedLocationSource(androidContext(), intervalMillis = NAVIGATION_FIX_INTERVAL_MILLIS, minDistanceMeters = 0f)
    }
    single { OkHttpClient.Builder().callTimeout(Duration.ofSeconds(15)).build() }
    viewModel {
        val locations = get<LocationSource>(NavigationLocation)
        val speech = AndroidTtsObserver(androidContext())
        val core = ferrostarCore(LocationSourceProvider(locations), get(), speech)
        NavigationSessionViewModel(core, NavigationSession(FerrostarEngine(core, get()), locations), speech)
    }
}

private const val ASSUMED_ACCURACY_M = 10f
private const val NAVIGATION_FIX_INTERVAL_MILLIS = 1_000L
