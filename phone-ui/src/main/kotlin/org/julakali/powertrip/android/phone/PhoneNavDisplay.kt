package org.julakali.powertrip.android.phone

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import org.julakali.powertrip.android.phone.components.AppTopBar
import org.julakali.powertrip.android.phone.theme.PowerTripMotion
import org.julakali.powertrip.shared.domain.PlannedStop
import org.julakali.powertrip.shared.domain.VehiclePreset
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.active_route_show_on_map
import org.julakali.powertrip.shared.resources.active_route_title
import org.julakali.powertrip.shared.resources.cardata_title
import org.julakali.powertrip.shared.resources.drawer_legal
import org.julakali.powertrip.shared.resources.drawer_licenses
import org.julakali.powertrip.shared.resources.garage_add_title
import org.julakali.powertrip.shared.resources.garage_title
import org.julakali.powertrip.shared.resources.phone_networks_title
import org.julakali.powertrip.shared.resources.vehicle_title

/**
 * Everything the navigator can open: full-screen pages. The empty [Home] slot
 * lets the map and drawer show through.
 */
@Composable
fun PhoneNavDisplay(
    navigator: PhoneNavigator,
    librariesRes: Int,
    preferredNetworkCount: Int,
    onCarAdded: (VehiclePreset) -> Unit,
    onOpenStop: (PlannedStop) -> Unit,
    onSendToMaps: (String) -> Unit,
    onTripEnded: () -> Unit,
    /** The committed destination's name, the active route page's title. */
    activeRouteTitle: String?,
    /** The active route page's map button: the page closes, and the home map shows the route. */
    onShowActiveRouteOnMap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NavDisplay(
        backStack = navigator.backStack,
        onBack = navigator::back,
        // Each destination gets its own ViewModelStore, cleared when it leaves
        // the back stack. The map screen around it — drawer, search, trip sheet
        // — is outside, so its ViewModels stay activity-scoped.
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        transitionSpec = {
            // The page underneath stays opaque; below it the map and drawer would show through.
            slideInHorizontally(PowerTripMotion.page()) { it } togetherWith ExitTransition.KeepUntilTransitionsFinished
        },
        popTransitionSpec = { pageSlideOut() },
        // Navigation 3 scales and fades on a back gesture by default; the page should just slide, as on a tap.
        predictivePopTransitionSpec = { _ -> pageSlideOut() },
        entryProvider = entryProvider {
            entry<Home> { }

            entry<Garage> {
                Page(title = stringResource(Res.string.garage_title), onBack = navigator::back) { pagePadding ->
                    GarageRoute(
                        onOpenVehicle = { navigator.open(VehicleEdit) },
                        onOpenAdd = { navigator.open(AddCar) },
                        modifier = Modifier.fillMaxSize().padding(pagePadding),
                    )
                }
            }

            entry<AddCar> {
                Page(title = stringResource(Res.string.garage_add_title), onBack = navigator::back) { pagePadding ->
                    AddCarRoute(
                        onAdded = { preset ->
                            navigator.back()
                            onCarAdded(preset)
                        },
                        // Back from its values lands in the garage, not the search.
                        onCustomCreated = {
                            navigator.back()
                            navigator.open(VehicleEdit)
                        },
                        modifier = Modifier.fillMaxSize().padding(pagePadding),
                    )
                }
            }

            entry<VehicleEdit> {
                Page(title = stringResource(Res.string.vehicle_title), onBack = navigator::back) { pagePadding ->
                    VehicleEditRoute(onRemoved = navigator::back, modifier = Modifier.fillMaxSize().padding(pagePadding))
                }
            }

            entry<Networks> {
                Page(
                    title = stringResource(Res.string.phone_networks_title),
                    subtitle = networksSummary(preferredNetworkCount),
                    onBack = navigator::back,
                ) { pagePadding ->
                    NetworksRoute(modifier = Modifier.fillMaxSize().padding(pagePadding))
                }
            }

            entry<CarData> {
                Page(title = stringResource(Res.string.cardata_title), onBack = navigator::back) { pagePadding ->
                    CarDataRoute(modifier = Modifier.fillMaxSize().padding(pagePadding))
                }
            }

            entry<ActiveRoute> {
                Page(
                    title = activeRouteTitle ?: stringResource(Res.string.active_route_title),
                    onBack = navigator::back,
                    actions = {
                        IconButton(onClick = {
                            onShowActiveRouteOnMap()
                            navigator.back()
                        }) {
                            Icon(Icons.Outlined.Map, contentDescription = stringResource(Res.string.active_route_show_on_map))
                        }
                    },
                ) { pagePadding ->
                    ActiveRouteRoute(
                        onOpenStop = onOpenStop,
                        onSendToMaps = onSendToMaps,
                        onEnded = {
                            navigator.back()
                            onTripEnded()
                        },
                        onOpenGarage = { navigator.open(Garage) },
                        onStartNavigation = { navigator.openFromRoot(Navigation) },
                        modifier = Modifier.fillMaxSize().padding(pagePadding),
                    )
                }
            }

            entry<Navigation> {
                NavigationRoute(
                    onOpenStop = onOpenStop,
                    onSendToMaps = onSendToMaps,
                    onEnded = {
                        navigator.back()
                        onTripEnded()
                    },
                    onOpenGarage = { navigator.open(Garage) },
                    onClose = navigator::back,
                )
            }

            entry<Legal> {
                Page(title = stringResource(Res.string.drawer_legal), onBack = navigator::back) { pagePadding ->
                    LegalScreen(modifier = Modifier.fillMaxSize().padding(pagePadding))
                }
            }

            entry<Licenses> {
                Page(title = stringResource(Res.string.drawer_licenses), onBack = navigator::back) { pagePadding ->
                    LicensesRoute(librariesRes = librariesRes, modifier = Modifier.fillMaxSize().padding(pagePadding))
                }
            }
        },
        modifier = modifier,
    )
}

/**
 * One page of the back stack: a full-screen, opaque Scaffold with its own top
 * bar, so a back gesture moves the whole page.
 */
@Composable
private fun Page(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = { AppTopBar(title = title, onBack = onBack, subtitle = subtitle, actions = actions) },
        content = content,
    )
}

/** The page slides off to the right, uncovering the one under it. */
private fun pageSlideOut(): ContentTransform =
    EnterTransition.None togetherWith slideOutHorizontally(PowerTripMotion.page()) { it }
