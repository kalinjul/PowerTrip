package org.julakali.powertrip.android.phone

import org.julakali.powertrip.shared.resources.nav_charger_dropped
import androidx.activity.compose.LocalActivity
import org.julakali.powertrip.shared.resources.nav_arrived
import org.julakali.powertrip.shared.resources.nav_level_assumed
import kotlin.math.roundToInt
import org.julakali.powertrip.shared.resources.active_route_undo
import org.julakali.powertrip.shared.ui.TripNavigationEvent
import androidx.compose.material3.SnackbarDuration
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.julakali.powertrip.shared.domain.ChargeFilters
import org.julakali.powertrip.shared.domain.ChargeMode
import org.julakali.powertrip.shared.domain.ChargeStop
import org.julakali.powertrip.shared.domain.TripPlan
import org.julakali.powertrip.shared.ui.DrawerUiState
import org.julakali.powertrip.shared.ui.DrawerViewModel
import org.julakali.powertrip.shared.ui.HomeViewModel
import org.julakali.powertrip.shared.ui.SearchViewModel
import org.julakali.powertrip.shared.ui.PhoneAppViewModel
import org.julakali.powertrip.shared.ui.TripEvent
import org.julakali.powertrip.shared.ui.TripUiState
import org.julakali.powertrip.shared.ui.ActiveRouteViewModel
import org.julakali.powertrip.shared.ui.ChargeNowSheetUiState
import org.julakali.powertrip.shared.ui.ChargeNowViewModel
import org.julakali.powertrip.shared.domain.ChargeNowCandidate
import org.julakali.powertrip.shared.ui.TripNavigationViewModel
import org.julakali.powertrip.shared.ui.TripViewModel
import org.koin.androidx.compose.koinViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalTime
import org.julakali.powertrip.shared.Texts
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.active_route_ended
import org.julakali.powertrip.shared.resources.garage_added
import org.julakali.powertrip.shared.resources.plan_failed_no_connection
import org.julakali.powertrip.shared.resources.plan_vehicle_missing
import org.julakali.powertrip.shared.resources.plan_vehicle_missing_action
import org.julakali.powertrip.shared.resources.trip_stop_times
import org.jetbrains.compose.resources.getString
import org.julakali.powertrip.android.phone.components.garageActionVisuals

/**
 * The phone app: wires the map screen and the navigator's destinations
 * together. [librariesRes] is the AboutLibraries JSON, generated in the
 * app module that owns all dependencies.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneApp(librariesRes: Int) {
    val phoneAppViewModel: PhoneAppViewModel = koinViewModel()
    val drawerViewModel: DrawerViewModel = koinViewModel()
    val homeViewModel: HomeViewModel = koinViewModel()
    val tripViewModel: TripViewModel = koinViewModel()
    val searchViewModel: SearchViewModel = koinViewModel()
    val activeRouteViewModel: ActiveRouteViewModel = koinViewModel()
    val chargeNowViewModel: ChargeNowViewModel = koinViewModel()
    val tripNavigationViewModel: TripNavigationViewModel = koinViewModel()

    val phoneAppUi by phoneAppViewModel.uiState.collectAsStateWithLifecycle()
    val drawerUi by drawerViewModel.uiState.collectAsStateWithLifecycle()
    val tripUi by tripViewModel.uiState.collectAsStateWithLifecycle()
    val searchUi by searchViewModel.uiState.collectAsStateWithLifecycle()
    val committedUi by activeRouteViewModel.uiState.collectAsStateWithLifecycle()
    val chargeNowUi by chargeNowViewModel.uiState.collectAsStateWithLifecycle()
    val navigationUi by tripNavigationViewModel.uiState.collectAsStateWithLifecycle()
    val chargeNowOpen = chargeNowUi as? ChargeNowSheetUiState.Open
    val sheet = tripUi as? TripUiState.Sheet
    val planned = sheet as? TripUiState.Planned
    // Kept past "Navigieren beenden", so the page keeps its name while it slides out.
    var activeRouteTitle by remember { mutableStateOf<String?>(null) }
    committedUi.trip?.plan?.destination?.name?.let { activeRouteTitle = it }
    // A planned trip takes the map; the committed one comes back once that is cleared.
    val activeRouteOnMap = committedUi.trip?.takeIf { committedUi.shownOnMap && sheet == null }

    val context = LocalContext.current
    val activity = LocalActivity.current
    val stepAside: () -> Unit = remember(activity) { { activity?.moveTaskToBack(true) } }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val sheetState = rememberStandardBottomSheetState(
        initialValue = SheetValue.PartiallyExpanded,
        skipHiddenState = true,
    )
    val clock = LocalNow.current
    val navigator = rememberPhoneNavigator()
    var floatingControlsHeight by remember { mutableStateOf(0.dp) }


    fun collapseTripSheet() {
        scope.launch { sheetState.partialExpand() }
    }

    fun offerUndo(message: String) {
        scope.launch {
            val result = snackbar.showSnackbar(message, actionLabel = Texts.string(Res.string.active_route_undo), duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) tripNavigationViewModel.undoEnd()
        }
    }

    // Ends the drive and its trip in one; a mis-tap on the map's ✕ is one "Undo" away.
    fun endTrip() {
        tripNavigationViewModel.end()
        offerUndo(Texts.string(Res.string.active_route_ended))
    }

    // On the way to a picked charger the ✕ gives up the charger first; the trip behind it stays.
    fun endDriving() {
        if (navigationUi.chargerFirst && navigationUi.atStop == null) {
            tripNavigationViewModel.dropCharger()
            offerUndo(Texts.string(Res.string.nav_charger_dropped))
        } else {
            endTrip()
        }
    }

    val navigationEvent by tripNavigationViewModel.event.collectAsStateWithLifecycle()
    LaunchedEffect(navigationEvent) {
        when (val event = navigationEvent) {
            null -> return@LaunchedEffect
            TripNavigationEvent.Arrived -> snackbar.show(scope, Texts.string(Res.string.nav_arrived))
            is TripNavigationEvent.LevelAssumed -> snackbar.show(scope, Texts.string(Res.string.nav_level_assumed, event.socPercent.roundToInt()))
        }
        tripNavigationViewModel.onEventHandled()
    }

    LocationHandshakeEffects(phoneAppViewModel, onSettled = homeViewModel::onLocateRequested)

    // A trip takes the map; its sheet replaces the candidates.
    LaunchedEffect(sheet != null) {
        if (sheet != null) chargeNowViewModel.onSheetClosed()
    }
    // A page covers the map: "charge now" doesn't wait underneath. Read in the effect,
    // so a push doesn't recompose the app.
    LaunchedEffect(navigator) {
        snapshotFlow { navigator.atRoot }.collect { atRoot -> if (!atRoot) chargeNowViewModel.onSheetClosed() }
    }

    fun openCandidate(candidate: ChargeNowCandidate) {
        chargeNowViewModel.onCandidateSelected(candidate.site.id)
        homeViewModel.onSiteSelected(candidate.site)
    }

    TripEventEffect(
        viewModel = tripViewModel,
        snackbar = snackbar,
        scope = scope,
        onSheetReady = {
            searchViewModel.onClosed()
            scope.launch { sheetState.partialExpand() }
        },
        onOpenGarage = { navigator.openFromRoot(Garage) },
        onCommitted = { navigator.openFromRoot(ActiveRoute) },
        onStarted = {
            navigator.openFromRoot(Home)
            tripNavigationViewModel.start()
        },
    )

    PhoneAppDrawer(
        drawerState = drawerState,
        uiState = drawerUi,
        // The drawer stays open underneath the page.
        onOpen = { target -> navigator.openFromRoot(target.destination) },
        onFilters = drawerViewModel::onFiltersChanged,
        onModeSelected = drawerViewModel::onModeSelected,
    ) {
        TripSheetScaffold(
            trip = sheet,
            sheetState = sheetState,
            snackbar = snackbar,
            // Same destination, today's settings; the charge level is asked for unless the car reports it.
            onReplan = tripViewModel::onReplanRequested,
            onOpenStop = { stop -> homeViewModel.onSiteSelected(stop.site) },
            onStartNavigation = tripViewModel::start,
            floatingControlsHeight = floatingControlsHeight,
            onEditStart = searchViewModel::onStartSearchOpened,
            suspended = searchUi.expanded,
            viewModel = tripViewModel,
        ) { peek ->
            ChargeNowSheetScaffold(
                uiState = chargeNowUi,
                onClose = chargeNowViewModel::onSheetClosed,
                // The pick is driven to first; a trip under way goes on from there.
                onNavigate = { candidate ->
                    chargeNowViewModel.onSheetClosed()
                    tripNavigationViewModel.startTo(candidate.site)
                },
                onOpen = ::openCandidate,
                suspended = searchUi.expanded,
            ) {
                // Just the map, built once and kept. Pages are a separate layer
                // above the drawer (below).
                HomeRoute(
                    hasPermission = phoneAppUi.hasLocationPermission,
                    planningInProgress = tripUi is TripUiState.Planning,
                    // A drive draws its own route.
                    trip = planned?.plan ?: activeRouteOnMap?.plan?.takeUnless { navigationUi.driving },
                    activeRouteOnMap = activeRouteOnMap != null,
                    destination = sheet?.destination ?: activeRouteOnMap?.plan?.destination,
                    // The fit runs the moment the trip appears; the sheet is still rising then.
                    mapBottomInset = when {
                        chargeNowOpen != null -> chargeNowPeekHeight()
                        sheet != null -> tripPeekHeight()
                        activeRouteOnMap != null -> floatingControlsHeight
                        else -> 0.dp
                    },
                    onRequestPermission = phoneAppViewModel::onLocationPermissionRequested,
                    onLocate = phoneAppViewModel::onLocateRequested,
                    onSettings = { scope.launch { drawerState.open() } },
                    onChargeNow = { if (navigationUi.driving) chargeNowViewModel.onSheetOpenedWhileDriving() else chargeNowViewModel.onSheetOpened() },
                    activeRouteEnabled = committedUi.trip != null,
                    onActiveRoute = { navigator.openFromRoot(ActiveRoute) },
                    onStopTapped = { index ->
                        (planned?.plan ?: activeRouteOnMap?.plan)?.stops?.getOrNull(index - 1)?.let { homeViewModel.onSiteSelected(it.site) }
                    },
                    // A stop opened from the active route, on its page or the map, belongs to the committed plan.
                    tripLineFor = { selected ->
                        val committed = activeRouteOnMap ?: committedUi.trip?.takeIf { navigator.onCommittedTripPage }
                        if (committed != null) {
                            committed.plan.stopLine(context, selected, committed.departureTime())
                        } else {
                            planned?.plan?.stopLine(context, selected, clock())
                        }
                    },
                    // No vehicle? Planning reports it as an event.
                    onPick = tripViewModel::plan,
                    onPickStart = tripViewModel::onStartPicked,
                    // Only takes the committed route off the map; the trip stays under way.
                    onClearTrip = if (activeRouteOnMap != null) activeRouteViewModel::onMapHidden else tripViewModel::clear,
                    // Navigating to one of the plan's stops starts the trip; any other charger is driven to first.
                    onNavigateTo = { stop ->
                        val ofPlan = !navigator.onCommittedTripPage &&
                            planned?.plan?.stops?.any { it.site.id == stop.site.id } == true
                        chargeNowViewModel.onSheetClosed()
                        if (ofPlan) {
                            tripViewModel.start()
                        } else {
                            navigator.openFromRoot(Home)
                            tripNavigationViewModel.startTo(stop.site)
                        }
                    },
                    onFloatingControlsHeight = { floatingControlsHeight = it },
                    chargeNow = chargeNowOpen,
                    onCandidateTapped = { candidate -> chargeNowViewModel.onCandidateSelected(candidate.site.id) },
                    onCandidateOpened = ::openCandidate,
                    drivingTo = navigationUi.target?.takeIf { navigationUi.driving },
                    atStop = navigationUi.atStop,
                    chargerFirst = navigationUi.chargerFirst,
                    onDriveFix = tripNavigationViewModel::onDriveFix,
                    onDriveProgress = tripNavigationViewModel::onDriveProgress,
                    onContinueDriving = tripNavigationViewModel::continueDrive,
                    onEndDriving = ::endDriving,
                    onShowStops = { navigator.openFromRoot(ActiveRoute) },
                    // No scaffold padding: the map draws under the status bar.
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                )
            }
        }
    }

    PhoneNavDisplay(
        navigator = navigator,
        librariesRes = librariesRes,
        preferredNetworkCount = drawerUi.preferredNetworkCount,
        onCarAdded = { preset -> snackbar.show(scope, Texts.string(Res.string.garage_added, preset.name)) },
        onOpenStop = { stop -> homeViewModel.onSiteSelected(stop.site) },
        onTripEnded = ::endTrip,
        activeRouteTitle = activeRouteTitle,
        onShowActiveRouteOnMap = activeRouteViewModel::onShowOnMap,
        atStop = navigationUi.atStop,
        onContinueDriving = tripNavigationViewModel::continueDrive,
        onStartNavigation = if (navigationUi.driving) {
            null
        } else {
            {
                navigator.openFromRoot(Home)
                tripNavigationViewModel.start()
            }
        },
        modifier = Modifier.fillMaxSize(),
    )

    // What back takes away on the map screen, outermost first. No step for the
    // drawer: ModalNavigationDrawer closes itself on back, and a step here would
    // take that — and its predictive-back animation — away from it.
    navigator.ScreenStep(
        when {
            drawerState.isOpen -> null
            searchUi.expanded -> searchViewModel::onClosed
            chargeNowOpen != null -> chargeNowViewModel::onSheetClosed
            // Back would close the app and the drive with it; it only steps out of the way.
            navigationUi.driving -> stepAside
            planned != null && sheetState.currentValue == SheetValue.Expanded -> ::collapseTripSheet
            sheet != null -> tripViewModel::clear
            activeRouteOnMap != null -> activeRouteViewModel::onMapHidden
            else -> null
        },
    )
    navigator.RootBackHandler()
}

/** The settings drawer, from the right edge. */
@Composable
private fun PhoneAppDrawer(
    drawerState: DrawerState,
    uiState: DrawerUiState,
    onOpen: (DrawerTarget) -> Unit,
    onFilters: (ChargeFilters) -> Unit,
    onModeSelected: (ChargeMode) -> Unit,
    content: @Composable () -> Unit,
) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        // Open only via the burger: the edge swipe fights the map's pan gesture.
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            // The overload with the state is the one that handles back itself.
            ModalDrawerSheet(drawerState, drawerContainerColor = MaterialTheme.colorScheme.surface) {
                DrawerContent(uiState = uiState, onOpen = onOpen, onFilters = onFilters, onModeSelected = onModeSelected)
            }
        },
        content = content,
    )
}

/** Turns each outcome of planning and saving into a snackbar or a screen change, once. */
@Composable
private fun TripEventEffect(
    viewModel: TripViewModel,
    snackbar: SnackbarHostState,
    // Outlives the effect: consuming the event restarts it, which would cancel the message.
    scope: CoroutineScope,
    onSheetReady: () -> Unit,
    onOpenGarage: () -> Unit,
    onCommitted: () -> Unit,
    onStarted: () -> Unit,
) {
    val event by viewModel.event.collectAsStateWithLifecycle()

    LaunchedEffect(event) {
        when (val current = event) {
            null -> return@LaunchedEffect
            TripEvent.SheetReady -> onSheetReady()
            TripEvent.VehicleMissing -> scope.launch {
                val result = snackbar.showSnackbar(
                    garageActionVisuals(getString(Res.string.plan_vehicle_missing), getString(Res.string.plan_vehicle_missing_action)),
                )
                if (result == SnackbarResult.ActionPerformed) onOpenGarage()
            }
            TripEvent.NoConnection -> snackbar.show(scope, getString(Res.string.plan_failed_no_connection))
            TripEvent.TripCommitted -> onCommitted()
            TripEvent.TripStarted -> onStarted()
        }
        viewModel.onEventHandled()
    }
}

/** Arrival and departure, when [selected] is one of this trip's stops. */
private fun TripPlan.stopLine(context: Context, selected: ChargeStop, now: LocalTime): String? =
    stops.firstOrNull { it.site.id == selected.site.id }?.let { stop ->
        Texts.string(Res.string.trip_stop_times,
            etaText(context, stop.arrivalMinutesFromStart, now),
            etaText(context, stop.arrivalMinutesFromStart + stop.chargeMinutes, now),
        )
    }

/** Shows [message] in a scope that outlives the effect that triggered it. */
private fun SnackbarHostState.show(scope: CoroutineScope, message: String) {
    scope.launch { showSnackbar(message) }
}
