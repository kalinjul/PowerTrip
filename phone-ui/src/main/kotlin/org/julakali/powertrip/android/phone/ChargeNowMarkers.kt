package org.julakali.powertrip.android.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.unit.toSize
import kotlinx.serialization.json.put
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.camera.CameraMoveReason
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraState
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.util.ClickResult
import org.maplibre.compose.util.MaplibreComposable
import org.maplibre.spatialk.geojson.FeatureCollection
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position
import org.julakali.powertrip.android.phone.components.RankBadge
import org.julakali.powertrip.shared.domain.ChargeNowCandidate
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.cn_distance_power
import org.julakali.powertrip.shared.ui.ChargeNowSheetUiState
import kotlin.math.roundToInt

/** The top candidates as numbered discs, the selected one as a callout with its distance and power. */
@Composable
@MaplibreComposable
fun ChargeNowMarkers(
    chargeNow: ChargeNowSheetUiState.Open,
    images: MarkerImages,
    onCandidateTapped: (ChargeNowCandidate) -> Unit,
    onCandidateOpened: (ChargeNowCandidate) -> Unit,
) {
    val result = chargeNow.result ?: return
    val selected = chargeNow.selected
    val discs = result.candidates.mapIndexedNotNull { index, candidate ->
        if (candidate.site.id == selected?.site?.id) null else candidate to DiscKey(index + 1, operatorColor(candidate.site))
    }
    val discSource = rememberGeoJsonSource(
        GeoJsonData.Features(
            FeatureCollection(
                discs.map { (candidate, key) ->
                    pointFeature(candidate.site.position) {
                        put(SITE, candidate.site.id)
                        put(ICON, key.toString())
                    }
                },
            ),
        ),
    )
    SymbolLayer(
        id = "charge-now-discs",
        source = discSource,
        iconImage = images.byProperty(ICON, discs.map { it.second }.toSet()) {
            ChargeBadge(color = it.color) {
                Text(text = "${it.rank}", color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        },
        iconAllowOverlap = const(true),
        onClick = { features ->
            val id = features.firstNotNullOfOrNull { it.string(SITE) }
            discs.firstOrNull { it.first.site.id == id }?.first?.let(onCandidateTapped)
            ClickResult.Consume
        },
    )

    val rank = chargeNow.selectedRank
    if (selected != null && rank != null) {
        val callout = CalloutKey(
            rank = rank,
            color = operatorColor(selected.site),
            title = selected.site.operator ?: selected.site.name,
            meta = stringResource(Res.string.cn_distance_power, selected.distanceKm.oneDecimal(), selected.maxPowerKw.roundToInt()),
            surface = MaterialTheme.colorScheme.surface,
        )
        val calloutSource = rememberGeoJsonSource(GeoJsonData.Features(Point(selected.site.position.toPosition())))
        SymbolLayer(
            id = "charge-now-callout",
            source = calloutSource,
            iconImage = image(images.of(callout) { ChargeNowCallout(callout.rank, callout.color, callout.title, callout.meta) }),
            // The tail's tip sits on the site.
            iconAnchor = const(SymbolAnchor.Bottom),
            iconAllowOverlap = const(true),
            onClick = {
                onCandidateOpened(selected)
                ClickResult.Consume
            },
        )
    }
}

private data class DiscKey(val rank: Int, val color: Color)

/** [surface] is part of the key so a theme switch redraws the callout. */
private data class CalloutKey(val rank: Int, val color: Color, val title: String, val meta: String, val surface: Color)

@Composable
fun ChargeNowCallout(rank: Int, color: Color, title: String, meta: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surface, shape)
                .border(2.dp, color, shape)
                .padding(start = 7.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        ) {
            RankBadge(rank, color)
            Column(Modifier.widthIn(max = 200.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Box(Modifier.size(width = 14.dp, height = 8.dp).background(color, CalloutTail))
    }
}

/**
 * Fits the driver and the top candidates between [coveredTop] and [coveredBottom] until the
 * driver moves the map, brings a pick that is out of sight into view, and puts the camera
 * back on close — unless a new [route] took the map over meanwhile, which brings its own fit.
 */
@Composable
fun ChargeNowCamera(
    chargeNow: ChargeNowSheetUiState.Open?,
    position: LatLon?,
    route: RouteOverlay?,
    mapLoaded: Boolean,
    camera: CameraState,
    mapSize: () -> IntSize,
    coveredTop: Dp,
    coveredBottom: Dp,
) {
    val open = chargeNow != null
    var cameraBefore by rememberSaveable(stateSaver = CameraPositionSaver) { mutableStateOf<CameraPosition?>(null) }
    var routeBefore by remember { mutableStateOf(route) }
    val currentRoute by rememberUpdatedState(route)
    // Once the driver moves the map, the camera is theirs until the sheet closes.
    var driverMoved by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (open) {
            driverMoved = false
            if (cameraBefore == null) {
                cameraBefore = camera.position
                routeBefore = currentRoute
            }
        } else {
            val back = cameraBefore ?: return@LaunchedEffect
            cameraBefore = null
            if (currentRoute == routeBefore) camera.animateTo(back)
        }
    }
    LaunchedEffect(camera) {
        snapshotFlow { camera.isCameraMoving && camera.moveReason == CameraMoveReason.GESTURE }
            .collect { if (it) driverMoved = true }
    }

    val candidates = chargeNow?.result?.candidates.orEmpty()
    LaunchedEffect(mapLoaded, candidates.map { it.site.id }) {
        if (!mapLoaded || candidates.isEmpty() || driverMoved) return@LaunchedEffect
        val points = candidates.map { it.site.position } + listOfNotNull(position)
        camera.animateTo(points.toBounds(), padding = PaddingValues(top = coveredTop, bottom = coveredBottom) + FIT_PADDING)
    }

    // Only the driver's pick: the nearest one, selected on its own, is part of the fit.
    val picked = chargeNow?.selected?.takeIf { it.site.id == chargeNow.selectedSiteId }?.site?.position
    val density = LocalDensity.current
    LaunchedEffect(mapLoaded, picked) {
        val target = picked ?: return@LaunchedEffect
        if (!mapLoaded) return@LaunchedEffect
        val point = camera.projection?.screenLocationFromPosition(target.toPosition()) ?: return@LaunchedEffect
        val size = with(density) { mapSize().toSize().toDpSize() }
        // The callout rises above its site, so the site needs room below the top bar.
        val inSight = point.x in 0.dp..size.width && point.y in (coveredTop + CALLOUT_HEIGHT)..(size.height - coveredBottom)
        if (!inSight) camera.animateTo(camera.position.copy(target = target.toPosition()))
    }
}

private val CameraPositionSaver = listSaver<CameraPosition?, Double>(
    save = { it?.let { p -> listOf(p.target.longitude, p.target.latitude, p.zoom, p.bearing, p.tilt) }.orEmpty() },
    restore = {
        if (it.isEmpty()) null
        else CameraPosition(target = Position(longitude = it[0], latitude = it[1]), zoom = it[2], bearing = it[3], tilt = it[4])
    },
)

private val CalloutTail = GenericShape { size, _ ->
    moveTo(0f, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width / 2f, size.height)
    close()
}

private const val SITE = "site"
private const val ICON = "icon"

private val CALLOUT_HEIGHT = 64.dp

/** Room for the discs and the callout at the edges. */
private val FIT_PADDING = 56.dp
