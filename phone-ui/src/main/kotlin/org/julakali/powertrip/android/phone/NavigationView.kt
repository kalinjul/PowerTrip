package org.julakali.powertrip.android.phone

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.stadiamaps.ferrostar.composeui.config.NavigationViewComponentBuilder
import com.stadiamaps.ferrostar.composeui.config.VisualNavigationViewConfig
import com.stadiamaps.ferrostar.composeui.models.CameraControlState
import com.stadiamaps.ferrostar.composeui.runtime.paddingForGridView
import com.stadiamaps.ferrostar.composeui.theme.NavigationUITheme
import com.stadiamaps.ferrostar.composeui.views.overlays.LandscapeNavigationOverlayView
import com.stadiamaps.ferrostar.composeui.views.overlays.PortraitNavigationOverlayView
import com.stadiamaps.ferrostar.core.NavigationUiState
import com.stadiamaps.ferrostar.core.NavigationViewModel
import com.stadiamaps.ferrostar.maplibreui.NavigationMapPuckStyle
import com.stadiamaps.ferrostar.maplibreui.NavigationMapView
import com.stadiamaps.ferrostar.maplibreui.routeline.RouteOverlayBuilder
import com.stadiamaps.ferrostar.maplibreui.runtime.NavigationCameraOptions
import com.stadiamaps.ferrostar.maplibreui.runtime.NavigationMapState
import com.stadiamaps.ferrostar.maplibreui.runtime.navigationCameraOptions
import org.maplibre.compose.map.MapOptions
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.MaplibreComposable

/**
 * Ferrostar's map with its turn card and progress bar, without its camera and
 * mute buttons: its one camera button swaps between "recenter" and "overview"
 * and takes mute with it, ours ([DriveControls]) each keep their place.
 */
@Composable
internal fun NavigationView(
    modifier: Modifier,
    baseStyle: BaseStyle,
    navigationMapState: NavigationMapState,
    viewModel: NavigationViewModel,
    locationPuckStyle: NavigationMapPuckStyle,
    theme: NavigationUITheme,
    views: NavigationViewComponentBuilder,
    /** What the cards cover while guiding; the whole route is fitted into the rest. */
    mapViewInsets: MutableState<PaddingValues>,
    routeOverlayBuilder: RouteOverlayBuilder,
    mapOptions: MapOptions,
    /** `null` leaves the map's credit to the system bars. */
    ornamentPadding: PaddingValues?,
    onTapExit: () -> Unit,
    mapContent: @Composable @MaplibreComposable (NavigationUiState) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val layoutDirection = LocalLayoutDirection.current
    val uiState by viewModel.navigationUiState.collectAsState()
    val guiding = uiState.isNavigating()

    var progressViewHeight by remember { mutableStateOf(0.dp) }
    val gridPadding = paddingForGridView()
    val systemBars = WindowInsets.systemBars.asPaddingValues()
    val ornaments = ornamentPadding ?: systemBars

    // The map's credit stays clear of the bar at the bottom.
    val coveredBelow = if (guiding && !landscape) progressViewHeight else 0.dp
    val options = remember(mapOptions, ornaments, gridPadding, coveredBelow, layoutDirection) {
        mapOptions.copy(
            ornamentOptions = mapOptions.ornamentOptions.copy(
                padding = PaddingValues(
                    start = ornaments.calculateStartPadding(layoutDirection),
                    end = ornaments.calculateEndPadding(layoutDirection) + gridPadding.calculateEndPadding(layoutDirection) + 16.dp,
                    top = ornaments.calculateTopPadding() + 8.dp,
                    bottom = ornaments.calculateBottomPadding() + gridPadding.calculateBottomPadding() + coveredBelow + 8.dp,
                ),
            ),
        )
    }
    val cameraOptions = navigationCameraOptions().let { base ->
        if (guiding) base.aboveBottomInset(mapViewInsets.value.calculateBottomPadding(), configuration.screenHeightDp.dp, layoutDirection) else base
    }

    Box(modifier) {
        NavigationMapView(
            baseStyle = baseStyle,
            navigationMapState = navigationMapState,
            uiState = uiState,
            mapOptions = options,
            navigationCameraOptions = cameraOptions,
            routeOverlayBuilder = routeOverlayBuilder,
            locationPuckStyle = locationPuckStyle,
            content = mapContent,
        )
        if (guiding) {
            val overlay = Modifier.padding(systemBars).padding(gridPadding)
            if (landscape) {
                LandscapeNavigationOverlayView(
                    modifier = overlay,
                    viewModel = viewModel,
                    cameraControlState = CameraControlState.Hidden,
                    theme = theme,
                    config = NO_BUTTONS,
                    views = views,
                    mapViewInsets = mapViewInsets,
                    contentPadding = systemBars,
                    onTapExit = onTapExit,
                )
            } else {
                PortraitNavigationOverlayView(
                    modifier = overlay,
                    viewModel = viewModel,
                    cameraControlState = CameraControlState.Hidden,
                    theme = theme,
                    config = NO_BUTTONS,
                    views = views,
                    mapViewInsets = mapViewInsets,
                    contentPadding = systemBars,
                    onProgressViewHeightChange = { progressViewHeight = it },
                    onTapExit = onTapExit,
                )
            }
        }
    }
}

private val NO_BUTTONS = VisualNavigationViewConfig()

/** Keeps the driver's position above what covers the bottom of the map. */
private fun NavigationCameraOptions.aboveBottomInset(bottomInset: Dp, screenHeight: Dp, direction: LayoutDirection): NavigationCameraOptions {
    val top = navigationPadding.calculateTopPadding()
    val bottom = navigationPadding.calculateBottomPadding()
    val targetY = (screenHeight + top - bottom) / 2
    val lowestVisibleY = screenHeight - bottomInset - 24.dp
    // The target sits in the middle of the padded viewport, so it moves by half of what the padding grows.
    val extra = maxOf(0.dp, (targetY - lowestVisibleY) * 2)
    return copy(
        navigationPadding = PaddingValues(
            start = navigationPadding.calculateStartPadding(direction),
            top = top,
            end = navigationPadding.calculateEndPadding(direction),
            bottom = bottom + extra,
        ),
    )
}
