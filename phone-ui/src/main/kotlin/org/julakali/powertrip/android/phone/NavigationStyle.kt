package org.julakali.powertrip.android.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.runtime.Immutable
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.text.style.TextOverflow
import com.stadiamaps.ferrostar.composeui.config.withInstructionsView
import com.stadiamaps.ferrostar.composeui.views.components.InstructionsView
import com.stadiamaps.ferrostar.ui.formatters.DistanceMeasurementSystem
import com.stadiamaps.ferrostar.ui.formatters.LocalizedDistanceFormatter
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
import org.julakali.powertrip.shared.resources.trip_summary_distance
import org.julakali.powertrip.shared.resources.plan_result_distance
import org.julakali.powertrip.shared.resources.garage_range_unit
import androidx.compose.foundation.layout.widthIn
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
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
    driveBar: @Composable (metersLeft: Double?, secondsLeft: Double?, onEnd: () -> Unit, modifier: Modifier) -> Unit,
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
    .withProgressView { modifier, state, onTapExit -> if (onTapExit != null) driveBar(state.progress?.distanceRemaining, state.progress?.durationRemaining, onTapExit, modifier) }

/** The clock [minutes] after the trip's plan was made. */
@Composable
internal fun NavigationTarget.clockAfter(minutes: Double): String =
    etaText(LocalContext.current, minutes, Instant.ofEpochMilli(departedAtEpochMillis).atZone(ZoneId.systemDefault()).toLocalTime())

/** When charging is through, counted from when the driver got there. */
@Composable
internal fun StopReached.chargingUntil(): String? = chargeMinutes?.let {
    etaText(LocalContext.current, it, Instant.ofEpochMilli(arrivedAtEpochMillis).atZone(ZoneId.systemDefault()).toLocalTime())
}

/** Where the trip ends, past the next stop. */
@Immutable
data class TripEnd(
    val name: String,
    /** On the clock; `null` when no plan knows, as behind a picked charger. */
    val arrivalTime: String?,
    val kmLeft: Int?,
    /** The trip waits behind a charger the driver picked on the way. */
    val afterPickedCharger: Boolean = false,
)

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
    /** `null` when [next] is where the drive ends. */
    tripEnd: TripEnd? = null,
    /** Along the road to [next]; `null` until guidance knows. */
    kmToNext: Double? = null,
) {
    val showStops = stringResource(Res.string.nav_stops)
    ElevatedCard(
        onClick = onShowStops,
        shape = MaterialTheme.shapes.extraLarge,
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 6.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
            .semantics { onClick(label = showStops, action = null) },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(IntrinsicSize.Min).padding(start = 20.dp),
        ) {
            if (next != null) {
                val distance = kmToNext?.let { if (it < 10) it.oneDecimal() else it.roundToInt().toString() }
                val spoken = distance?.let { stringResource(Res.string.plan_result_distance, it) }
                // Holds its place while guidance works out the km, so the bar doesn't shrink and jump back.
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(end = 12.dp).widthIn(min = 40.dp).clearAndSetSemantics { spoken?.let { contentDescription = it } },
                ) {
                    Text(distance ?: "–", style = MaterialTheme.typography.titleLarge.tabular, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                    Text(stringResource(Res.string.garage_range_unit), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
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
                if (tripEnd != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp))
                    TripEndLine(tripEnd)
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

@Composable
private fun TripEndLine(end: TripEnd) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Outlined.Flag, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Text(
            if (end.afterPickedCharger) stringResource(Res.string.nav_then_to, end.name) else end.name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        end.arrivalTime?.let { Text(it, style = MaterialTheme.typography.labelLarge.tabular, maxLines = 1) }
        end.kmLeft?.let {
            Text("·", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(Res.string.trip_summary_distance, it), style = MaterialTheme.typography.bodyMedium.tabular, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

