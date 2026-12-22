package org.julakali.powertrip.android.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.text.style.TextOverflow
import com.stadiamaps.ferrostar.composeui.config.withInstructionsView
import com.stadiamaps.ferrostar.composeui.views.components.InstructionsView
import com.stadiamaps.ferrostar.ui.formatters.DistanceMeasurementSystem
import com.stadiamaps.ferrostar.ui.formatters.LocalizedDistanceFormatter
import org.julakali.powertrip.android.phone.components.RankBadge
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.time.ZoneId
import org.julakali.powertrip.shared.ui.NavigationArrival
import org.julakali.powertrip.shared.ui.NavigationTarget
import org.julakali.powertrip.shared.ui.StopReached
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.stadiamaps.ferrostar.composeui.config.NavigationViewComponentBuilder
import com.stadiamaps.ferrostar.composeui.config.withProgressView
import com.stadiamaps.ferrostar.composeui.theme.DefaultNavigationUITheme
import com.stadiamaps.ferrostar.composeui.theme.InstructionRowTheme
import com.stadiamaps.ferrostar.composeui.theme.NavigationUITheme
import com.stadiamaps.ferrostar.composeui.theme.RoadNameViewTheme
import com.stadiamaps.ferrostar.maplibreui.NavigationMapPuckStyle
import com.stadiamaps.ferrostar.maplibreui.routeline.BorderedPolyline
import com.stadiamaps.ferrostar.maplibreui.routeline.RouteOverlayBuilder
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.julakali.powertrip.android.phone.theme.tabular
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.active_route_end
import org.julakali.powertrip.shared.resources.nav_then_to
import org.julakali.powertrip.shared.resources.nav_stops
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription

/** Ferrostar's cards in the app's colours: card surfaces, the brand purple for what marks the way. */
internal object PowerTripNavigationTheme : NavigationUITheme by DefaultNavigationUITheme {

    override val instructionRowTheme: InstructionRowTheme
        @Composable get() = object : InstructionRowTheme {
            override val distanceTextStyle: TextStyle
                @Composable get() = MaterialTheme.typography.titleLarge.copy(color = MaterialTheme.colorScheme.onSurface).tabular
            override val instructionTextStyle: TextStyle
                @Composable get() = MaterialTheme.typography.titleMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
            override val iconTintColor: Color
                @Composable get() = MaterialTheme.colorScheme.primary
            override val backgroundColor: Color
                @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh
        }

    override val roadNameViewTheme: RoadNameViewTheme
        @Composable get() = object : RoadNameViewTheme {
            override val textStyle: TextStyle
                @Composable get() = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onPrimary)
            override val backgroundColor: Color
                @Composable get() = MaterialTheme.colorScheme.primary
            override val borderColor: Color
                @Composable get() = MaterialTheme.colorScheme.surface
        }

    override val buttonSize: DpSize
        @Composable get() = DpSize(48.dp, 48.dp)
}

@Composable
internal fun navigationPuckStyle() = NavigationMapPuckStyle(
    dotFillColorCurrentLocation = MaterialTheme.colorScheme.primary,
    dotFillColorOldLocation = MaterialTheme.colorScheme.primary,
    accuracyStrokeColor = Color.Transparent,
    accuracyFillColor = Color.Transparent,
    dotStrokeWidth = 2.5.dp,
    showBearing = false,
)

@Composable
internal fun navigationRouteLine(): RouteOverlayBuilder {
    val color = MaterialTheme.colorScheme.primary
    return RouteOverlayBuilder(
        navigationPath = { state -> state.routeGeometry?.let { BorderedPolyline(points = it, color = color) } },
    )
}

/**
 * Ferrostar's cards with two of ours' ways: distances in kilometres like the rest of the app,
 * and [driveBar] where its arrival bar was, whose times know nothing of the charging stops.
 */
internal fun navigationComponents(
    driveBar: @Composable (onEnd: () -> Unit, modifier: Modifier) -> Unit,
) = NavigationViewComponentBuilder.Default(PowerTripNavigationTheme)
    .withInstructionsView { modifier, state ->
        state.visualInstruction?.let { instructions ->
            InstructionsView(
                instructions = instructions,
                distanceToNextManeuver = state.progress?.distanceToNextManeuver,
                modifier = modifier,
                distanceFormatter = remember { LocalizedDistanceFormatter(distanceMeasurementSystemOverride = DistanceMeasurementSystem.SI) },
                theme = PowerTripNavigationTheme.instructionRowTheme,
                remainingSteps = state.remainingSteps,
            )
        }
    }
    .withProgressView { modifier, _, onTapExit -> if (onTapExit != null) driveBar(onTapExit, modifier) }

/** The clock [minutes] after the trip's plan was made. */
@Composable
internal fun NavigationTarget.clockAfter(minutes: Double): String =
    etaText(LocalContext.current, minutes, Instant.ofEpochMilli(departedAtEpochMillis).atZone(ZoneId.systemDefault()).toLocalTime())

/** When charging is through, counted from when the driver got there. */
@Composable
internal fun StopReached.chargingUntil(): String? = chargeMinutes?.let {
    etaText(LocalContext.current, it, Instant.ofEpochMilli(arrivedAtEpochMillis).atZone(ZoneId.systemDefault()).toLocalTime())
}

/** The next thing the driver reaches, as planned: which stop, when, and with how much battery. */
@Composable
fun DriveBar(
    next: NavigationArrival?,
    /** [next]'s planned arrival on the clock. */
    arrivalTime: String?,
    onShowStops: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
    /** What the ✕ takes away: the trip, or only a charger picked on the way. */
    endLabel: StringResource = Res.string.active_route_end,
    /** Where the trip under a picked charger leads; its card peeks out from behind. */
    tripBehindTo: String? = null,
) {
    Column(
        // The trip's card tucks under the bar.
        verticalArrangement = Arrangement.spacedBy(-TRIP_BEHIND_TUCK),
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
    ) {
    if (tripBehindTo != null) {
        Surface(
            onClick = onShowStops,
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 3.dp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp + TRIP_BEHIND_TUCK),
            ) {
                Icon(Icons.Filled.Place, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                Text(
                    stringResource(Res.string.nav_then_to, tripBehindTo),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    val showStops = stringResource(Res.string.nav_stops)
    Surface(
        onClick = onShowStops,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().semantics { onClick(label = showStops, action = null) },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(IntrinsicSize.Min).padding(start = 20.dp),
        ) {
            if (next != null) {
                val index = next.stopIndex
                if (index != null) {
                    RankBadge(index, MaterialTheme.colorScheme.primary, textColor = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Icon(Icons.Filled.Place, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                if (next != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(next.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        next.place?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        arrivalTime?.let { Text(it, style = MaterialTheme.typography.labelLarge.tabular, maxLines = 1) }
                        next.socPercent?.let {
                            BatteryIcon(it)
                            LevelText(it)
                        }
                    }
                }
            }
            // The whole end of the bar ends the drive, so a near miss doesn't open the stops instead.
            val endInteractions = remember { MutableInteractionSource() }
            val endDescription = stringResource(endLabel)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxHeight()
                    .clickable(interactionSource = endInteractions, indication = null, role = Role.Button, onClick = onEnd)
                    .semantics { contentDescription = endDescription }
                    .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            ) {
                FilledIconButton(
                    onClick = onEnd,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    interactionSource = endInteractions,
                    modifier = Modifier.size(48.dp).clearAndSetSemantics {},
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null)
                }
            }
        }
    }
    }
}

private val TRIP_BEHIND_TUCK = 24.dp
