package org.julakali.powertrip.android.phone

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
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
import org.jetbrains.compose.resources.stringResource
import org.julakali.powertrip.android.phone.theme.tabular
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.active_route_end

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

/** Ferrostar's round buttons take the floating button's colours; these make them the home map's buttons. */
@Composable
internal fun NavigationButtonColors(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    MaterialTheme(
        colorScheme = colors.copy(primaryContainer = colors.surface, onPrimaryContainer = colors.onSurface),
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        content = content,
    )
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

/** Ferrostar's bar of arrival time and distance knows nothing of the charging stops, so only ending the drive is left of it. */
internal fun navigationComponents() = NavigationViewComponentBuilder.Default(PowerTripNavigationTheme)
    .withProgressView { modifier, _, onTapExit -> if (onTapExit != null) EndDrive(onTapExit, modifier) }

@Composable
fun EndDrive(onEnd: () -> Unit, modifier: Modifier = Modifier) {
    Box(contentAlignment = Alignment.Center, modifier = modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        HomePill(
            text = stringResource(Res.string.active_route_end),
            icon = rememberVectorPainter(Icons.Filled.Close),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.error,
            onClick = onEnd,
        )
    }
}
