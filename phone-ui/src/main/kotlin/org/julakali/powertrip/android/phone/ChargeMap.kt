package org.julakali.powertrip.android.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.UiComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.julakali.powertrip.shared.domain.BoundingBox
import org.julakali.powertrip.shared.domain.ChargeNowCandidate
import org.julakali.powertrip.shared.domain.ChargeSpeed
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.MapCharger
import org.julakali.powertrip.shared.domain.OperatorShortName
import org.julakali.powertrip.shared.ui.ChargeNowSheetUiState
import com.stadiamaps.ferrostar.core.NavigationUiState
import com.stadiamaps.ferrostar.core.NavigationViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.UserLocation
import java.time.Instant
import com.stadiamaps.ferrostar.maplibreui.runtime.NavigationCameraMode
import com.stadiamaps.ferrostar.maplibreui.runtime.NavigationMapState
import com.stadiamaps.ferrostar.maplibreui.runtime.rememberNavigationMapState
import com.stadiamaps.ferrostar.core.BoundingBox as RouteBounds
import org.maplibre.compose.camera.CameraMoveReason
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraState
import org.maplibre.compose.expressions.ast.Expression
import org.maplibre.compose.expressions.dsl.case
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.feature
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.dsl.switch
import org.maplibre.compose.expressions.value.ImageValue
import org.maplibre.compose.expressions.value.StringValue
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.layers.Anchor
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.MapOptions
import org.maplibre.compose.map.OrnamentOptions
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.getBaseSource
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.ClickResult
import org.maplibre.compose.util.MaplibreComposable
import org.maplibre.spatialk.geojson.Feature
import org.maplibre.spatialk.geojson.FeatureCollection
import org.maplibre.spatialk.geojson.Geometry
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position
import org.maplibre.spatialk.geojson.BoundingBox as GeoBounds

/** Off where MapLibre's native renderer can't load, such as Robolectric; a plain backdrop stands in. */
val LocalMapRendering = staticCompositionLocalOf { true }

/** OpenFreeMap needs no key. The OpenStreetMap credit comes with the tiles and has to stay on the map. */
@Composable
fun mapStyle(): BaseStyle = BaseStyle.Uri(if (isSystemInDarkTheme()) MAP_STYLE_DARK else MAP_STYLE_LIGHT)

private const val MAP_STYLE_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
private const val MAP_STYLE_DARK = "https://tiles.openfreemap.org/styles/dark"

/** A map to drive by: the light style's extruded buildings give way to the same footprints, flat. */
@Composable
@MaplibreComposable
fun FlatBuildings() {
    // The dark style has none to replace.
    if (isSystemInDarkTheme()) return
    val tiles = getBaseSource(BASE_TILES) ?: return
    Anchor.Replace(EXTRUDED_BUILDINGS) {
        FillLayer(id = "buildings-flat", source = tiles, sourceLayer = "building", minZoom = 14f, color = const(BUILDING_COLOR))
    }
}

private const val BASE_TILES = "openmaptiles"
private const val EXTRUDED_BUILDINGS = "building-3d"
private val BUILDING_COLOR = Color(0xFFDCD9D6)

fun LatLon.toPosition() = Position(longitude = lon, latitude = lat)

fun List<LatLon>.toBounds() = GeoBounds(
    west = minOf { it.lon },
    south = minOf { it.lat },
    east = maxOf { it.lon },
    north = maxOf { it.lat },
)

/** What the trip draws over the browsing map. */
data class RouteOverlay(
    val points: List<LatLon>,
    val stops: List<RouteStop>,
    val destination: LatLon,
)

data class RouteStop(val index: Int, val position: LatLon)

/** The home camera, owned by the screen so its controls can drive it. */
@Stable
class HomeCamera internal constructor(internal val map: NavigationMapState) {

    val state: CameraState get() = map.cameraState

    /** What the bar on top and the sheet below cover; a target is centred in what is left. */
    internal var covered by mutableStateOf(PaddingValues(0.dp))

    val bearing: Double get() = state.position.bearing

    /** What the drive's cards cover; the whole route is fitted into the rest. */
    internal val guidanceInsets = mutableStateOf(PaddingValues(0.dp))

    val following: Boolean get() = map.isTrackingUser

    val showsWholeRoute: Boolean get() = map.cameraMode == NavigationCameraMode.OVERVIEW

    fun follow() = map.recenter(isNavigating = true)

    fun showWholeRoute(route: RouteBounds) = map.showRouteOverview(route, guidanceInsets.value)

    suspend fun flyTo(target: LatLon, zoom: Double) {
        state.animateTo(state.position.copy(target = target.toPosition(), zoom = zoom, padding = covered))
    }

    suspend fun zoomTo(zoom: Double) {
        state.animateTo(state.position.copy(zoom = zoom))
    }

    suspend fun faceNorth() {
        state.animateTo(state.position.copy(bearing = 0.0, tilt = 0.0))
    }

    /** Back to the driver's hands after a drive: no following, flat and north up. */
    internal suspend fun release() {
        map.cameraMode = NavigationCameraMode.FREE
        faceNorth()
    }
}

@Composable
fun rememberHomeCamera(position: LatLon?): HomeCamera {
    // Free until a drive starts: browsing doesn't follow the driver around.
    val map = rememberNavigationMapState(initialCameraMode = NavigationCameraMode.FREE)
    var placed by rememberSaveable { mutableStateOf(false) }
    return remember(map) {
        if (!placed) {
            map.cameraState.position = CameraPosition(target = (position ?: FALLBACK_CENTER).toPosition(), zoom = HOME_ZOOM)
            placed = true
        }
        HomeCamera(map)
    }
}

/**
 * Home map: viewport-driven. The map reports every settled camera position
 * upward (`null` below [MIN_CHARGER_ZOOM]); the caller passes the chargers back down.
 * During a drive the same map follows the driver under Ferrostar's cards.
 */
@Composable
fun HomeMap(
    position: LatLon?,
    chargers: List<MapCharger>,
    route: RouteOverlay?,
    /** How much of the map's bottom the trip sheet covers. */
    bottomInset: Dp,
    camera: HomeCamera,
    navigation: NavigationViewModel,
    /** The end button of [driveBar]. */
    onEndDriving: () -> Unit,
    /** Sits under the map while guidance runs. */
    driveBar: @Composable (metersLeft: Double?, secondsLeft: Double?, onEnd: () -> Unit, modifier: Modifier) -> Unit,
    onViewportChanged: (BoundingBox?) -> Unit,
    onChargerTapped: (MapCharger) -> Unit,
    /** A numbered route marker, by its 1-based index. */
    onStopTapped: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** The open "charge now" sheet: once it has candidates, they replace the other chargers. */
    chargeNow: ChargeNowSheetUiState.Open? = null,
    /** A candidate's disc: selects it. */
    onCandidateTapped: (ChargeNowCandidate) -> Unit = {},
    /** The selected candidate's callout: opens its details. */
    onCandidateOpened: (ChargeNowCandidate) -> Unit = {},
) {
    val cameraState = camera.state
    val covered = PaddingValues(top = TOP_CONTROLS_HEIGHT, bottom = bottomInset)
    SideEffect { camera.covered = covered }

    // No projection to read a viewport from until the map itself is up, so the
    // first run waits for it — otherwise nothing loads until the driver pans.
    val mapLoaded = cameraState.projection != null

    val located = rememberLocatedNavigation(navigation, camera.map, position)
    val navigationState by located.navigationUiState.collectAsStateWithLifecycle()
    val guiding = navigationState.isNavigating()

    var wasGuiding by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(guiding) {
        if (wasGuiding && !guiding) camera.release()
        wasGuiding = guiding
    }

    // Load once the camera settles. Also fires for the initial position.
    LaunchedEffect(mapLoaded, cameraState.isCameraMoving) {
        if (!mapLoaded || cameraState.isCameraMoving) return@LaunchedEffect
        delay(350)
        if (cameraState.position.zoom < MIN_CHARGER_ZOOM) {
            onViewportChanged(null)
            return@LaunchedEffect
        }
        val bounds = cameraState.projection?.queryVisibleBoundingBox() ?: return@LaunchedEffect
        onViewportChanged(BoundingBox(south = bounds.south, west = bounds.west, north = bounds.north, east = bounds.east))
    }

    // Follow the first fix, then leave the camera to the user.
    var followedFirstFix by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(position != null) {
        val target = position ?: return@LaunchedEffect
        if (!followedFirstFix) {
            followedFirstFix = true
            camera.flyTo(target, HOME_ZOOM)
        }
    }

    val routePoints = route?.points.orEmpty()

    // Fit once per new route; afterwards the driver may pan freely.
    LaunchedEffect(mapLoaded, routePoints) {
        if (!mapLoaded || routePoints.isEmpty()) return@LaunchedEffect
        cameraState.animateTo(routePoints.toBounds(), padding = covered + BOUNDS_PADDING)
    }

    var mapSize by remember { mutableStateOf(IntSize.Zero) }
    ChargeNowCamera(
        chargeNow = chargeNow,
        position = position,
        route = route,
        mapLoaded = mapLoaded,
        camera = cameraState,
        mapSize = { mapSize },
        coveredTop = TOP_CONTROLS_HEIGHT,
        coveredBottom = bottomInset,
    )
    // Until there are candidates — loading, no position, nothing nearby — the map stays as it was.
    val showsCandidates = chargeNow?.selected != null

    val images = rememberMarkerImages()

    // One map for browsing and driving: Ferrostar adds its cards, route line and
    // following camera only while it navigates.
    val puckStyle = navigationPuckStyle()
    val routeLine = navigationRouteLine()
    val currentDriveBar by rememberUpdatedState(driveBar)
    val components = remember { navigationComponents { metersLeft, secondsLeft, onEnd, modifier -> currentDriveBar(metersLeft, secondsLeft, onEnd, modifier) } }
    // Ferrostar only lets go of following on a gesture; a moved overview is none any more either.
    LaunchedEffect(camera) {
        snapshotFlow { cameraState.moveReason }.collect { reason ->
            if (reason == CameraMoveReason.GESTURE && camera.showsWholeRoute) camera.map.cameraMode = NavigationCameraMode.FREE
        }
    }
    NavigationView(
        modifier = modifier.onSizeChanged { mapSize = it },
        baseStyle = mapStyle(),
        navigationMapState = camera.map,
        viewModel = located,
        locationPuckStyle = puckStyle,
        theme = PowerTripNavigationTheme,
        views = components,
        mapViewInsets = camera.guidanceInsets,
        routeOverlayBuilder = routeLine,
        // The compass and scale bar would sit under the search bar; ours replace them.
        mapOptions = MapOptions(ornamentOptions = OrnamentOptions(isCompassEnabled = false, isScaleBarEnabled = false)),
        // Above the trip sheet while browsing; during a drive Ferrostar clears its own cards.
        ornamentPadding = if (guiding) null else PaddingValues(bottom = bottomInset),
        onTapExit = onEndDriving,
    ) { _ ->
        FlatBuildings()
        if (route != null) RouteLayers(route, images, onStopTapped)
        if (chargeNow != null && showsCandidates) {
            // Not during guidance: Ferrostar draws the road it follows.
            if (!guiding) chargeNow.routeToSelected?.let { RoadToCharger(it.points) }
            ChargeNowMarkers(chargeNow, images, onCandidateTapped, onCandidateOpened)
        } else {
            ChargerLayers(chargers, images, onChargerTapped)
        }
    }
}

@Composable
@MaplibreComposable
private fun RoadToCharger(points: List<LatLon>) {
    if (points.size < 2) return
    val line = rememberGeoJsonSource(GeoJsonData.Features(LineString(points.map { it.toPosition() })))
    LineLayer(id = "charge-now-road", source = line, color = const(MaterialTheme.colorScheme.primary), width = const(ROUTE_WIDTH))
}

/** Dots when zoomed out, pills from [PILL_ZOOM] on. */
@Composable
@MaplibreComposable
private fun ChargerLayers(chargers: List<MapCharger>, images: MarkerImages, onChargerTapped: (MapCharger) -> Unit) {
    val byId = remember(chargers) { chargers.associateBy { it.site.id } }
    val pills = remember(chargers) { chargers.associateWith { it.pillKey(compact = false) } }
    val dots = remember(chargers) { chargers.associateWith { it.pillKey(compact = true) } }
    val source = rememberGeoJsonSource(
        GeoJsonData.Features(
            FeatureCollection(
                chargers.map { charger ->
                    pointFeature(charger.site.position) {
                        put(ID, charger.site.id)
                        put(PILL, pills.getValue(charger).toString())
                        put(DOT, dots.getValue(charger).toString())
                    }
                },
            ),
        ),
    )
    val onClick = { features: List<Feature<Geometry, JsonObject?>> ->
        features.firstNotNullOfOrNull { byId[it.string(ID)] }?.let(onChargerTapped)
        ClickResult.Consume
    }
    SymbolLayer(
        id = "charger-dots",
        source = source,
        maxZoom = PILL_ZOOM.toFloat(),
        iconImage = images.byProperty(DOT, dots.values.toSet()) { ChargerDot(speed = it.speed, availability = it.availability) },
        iconAllowOverlap = const(true),
        onClick = onClick,
    )
    SymbolLayer(
        id = "charger-pills",
        source = source,
        minZoom = PILL_ZOOM.toFloat(),
        iconImage = images.byProperty(PILL, pills.values.toSet()) {
            ChargerPill(speed = it.speed, label = it.label, availability = it.availability)
        },
        iconAllowOverlap = const(true),
        onClick = onClick,
    )
}

private fun MapCharger.pillKey(compact: Boolean) = PillKey(
    speed = ChargeSpeed.of(maxPowerKw),
    // Dots don't carry the name, so all sites of a kind share one bitmap.
    label = if (compact) null else OperatorShortName.of(site.operator),
    availability = availability,
    compact = compact,
)

@Composable
@MaplibreComposable
private fun RouteLayers(route: RouteOverlay, images: MarkerImages, onStopTapped: (Int) -> Unit) {
    val routeColor = MaterialTheme.colorScheme.primary
    val onRouteColor = MaterialTheme.colorScheme.onPrimary
    if (route.points.size >= 2) {
        val line = rememberGeoJsonSource(GeoJsonData.Features(LineString(route.points.map { it.toPosition() })))
        LineLayer(id = "route-line", source = line, color = const(routeColor), width = const(ROUTE_WIDTH))
    }

    val stops = rememberGeoJsonSource(
        GeoJsonData.Features(
            FeatureCollection(route.stops.map { stop -> pointFeature(stop.position) { put(ID, stop.index.toString()) } }),
        ),
    )
    SymbolLayer(
        id = "route-stops",
        source = stops,
        iconImage = images.byProperty(ID, route.stops.map { StopBadgeKey(it.index, routeColor, onRouteColor) }.toSet(), { it.index.toString() }) {
            ChargeBadge(color = it.color) {
                Text(text = "${it.index}", color = it.onColor, style = MaterialTheme.typography.labelLarge)
            }
        },
        iconAllowOverlap = const(true),
        onClick = { features ->
            features.firstNotNullOfOrNull { it.string(ID)?.toIntOrNull() }?.let(onStopTapped)
            ClickResult.Consume
        },
    )

    val destination = rememberGeoJsonSource(GeoJsonData.Features(Point(route.destination.toPosition())))
    val pinColor = MaterialTheme.colorScheme.error
    SymbolLayer(
        id = "route-destination",
        source = destination,
        iconImage = image(images.of(DestinationPinKey(pinColor)) { DestinationPin(pinColor) }),
        // The pin's tip sits on the destination.
        iconAnchor = const(SymbolAnchor.Bottom),
        iconAllowOverlap = const(true),
    )
}

private data class StopBadgeKey(val index: Int, val color: Color, val onColor: Color)

private data class DestinationPinKey(val color: Color)

@Composable
private fun DestinationPin(color: Color) {
    Icon(Icons.Filled.Place, contentDescription = null, tint = color, modifier = Modifier.size(40.dp))
}

private class LocatedNavigation(
    navigation: NavigationViewModel,
    override val navigationUiState: StateFlow<NavigationUiState>,
) : NavigationViewModel by navigation

/**
 * Ferrostar animates into following only from a free camera that already knew
 * where the driver is, and jumps otherwise. So it hears the position while
 * browsing too, which also makes it draw the location dot.
 */
@Composable
private fun rememberLocatedNavigation(navigation: NavigationViewModel, map: NavigationMapState, position: LatLon?): NavigationViewModel {
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(position)
    return remember(navigation, map) {
        val browsingAt = snapshotFlow { current.takeUnless { map.isTrackingUser } }
        val state = combine(navigation.navigationUiState, browsingAt) { state, at ->
            if (state.location == null && at != null) state.copy(location = at.toUserLocation()) else state
        }
        LocatedNavigation(navigation, state.stateIn(scope, SharingStarted.Eagerly, navigation.navigationUiState.value))
    }
}

private fun LatLon.toUserLocation() = UserLocation(
    coordinates = GeographicCoordinate(lat, lon),
    horizontalAccuracy = 0.0,
    courseOverGround = null,
    timestamp = Instant.now(),
    speed = null,
)

/** Circular disc with a white ring — the planned stops on the trip map and the "charge now" candidates. */
@Composable
fun ChargeBadge(color: Color, content: @Composable () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(36.dp)
            .background(color, CircleShape)
            .border(2.dp, Color.White, CircleShape),
    ) {
        content()
    }
}

internal fun pointFeature(position: LatLon, properties: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
    Feature(geometry = Point(position.toPosition()), properties = buildJsonObject(properties))

internal fun Feature<*, JsonObject?>.string(key: String): String? = properties?.get(key)?.jsonPrimitive?.content

/**
 * The image of each feature, looked up by its [property]: one bitmap per
 * distinct key, so markers that look alike share it.
 */
@Composable
internal fun <K : Any> MarkerImages.byProperty(
    property: String,
    keys: Set<K>,
    name: (K) -> String = { it.toString() },
    content: @Composable @UiComposable (K) -> Unit,
): Expression<ImageValue> {
    val fallback = remember(this) { image(of(TransparentKey) { Box(Modifier.size(1.dp)) }) }
    return remember(this, property, keys) {
        switch(
            input = feature[property].cast<StringValue>(),
            cases = keys.map { key -> case(name(key), image(of(key) { content(key) })) }.toTypedArray(),
            fallback = fallback,
        )
    }
}

private object TransparentKey

internal operator fun PaddingValues.plus(all: Dp): PaddingValues = PaddingValues(
    start = calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + all,
    top = calculateTopPadding() + all,
    end = calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + all,
    bottom = calculateBottomPadding() + all,
)

private const val ID = "id"
private const val PILL = "pill"
private const val DOT = "dot"

/** Frankfurt, shown before the first fix. */
private val FALLBACK_CENTER = LatLon(50.11, 8.68)
const val HOME_ZOOM = 10.0

/** The locate button: about 3.5 km to either side on a phone, close enough to read the pills. */
const val LOCATE_ZOOM = 13.0

/** Below this, no chargers load. */
const val MIN_CHARGER_ZOOM = 9.0

/** Below this the markers are dots; pills would pile up. */
const val PILL_ZOOM = 10.0
private val BOUNDS_PADDING = 40.dp
private val ROUTE_WIDTH = 5.dp

/** Status bar, search bar and one row of controls. */
private val TOP_CONTROLS_HEIGHT = 150.dp
