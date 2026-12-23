package org.julakali.powertrip.shared.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.julakali.powertrip.shared.ChargeStopsFeature
import org.julakali.powertrip.shared.domain.BoundingBox
import org.julakali.powertrip.shared.domain.ChargeSite
import org.julakali.powertrip.shared.domain.ChargePointStatusRepository
import org.julakali.powertrip.shared.domain.ChargePointStatus
import org.julakali.powertrip.shared.domain.Connector
import org.julakali.powertrip.shared.domain.ConnectorType
import org.julakali.powertrip.shared.domain.Fix
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.LocationSource
import org.julakali.powertrip.shared.domain.MapFilter
import org.julakali.powertrip.shared.domain.SearchArea
import org.julakali.powertrip.shared.domain.SiteRepository
import org.julakali.powertrip.shared.domain.usecases.ChargeNowObserver
import org.julakali.powertrip.shared.domain.usecases.RefreshChargeNowInteractor
import org.julakali.powertrip.shared.domain.usecases.RouteToChargerInteractor
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.TripRepository
import org.julakali.powertrip.shared.domain.TripPlan
import org.julakali.powertrip.shared.domain.CommittedTrip
import org.julakali.powertrip.shared.domain.Destination
import org.julakali.powertrip.shared.core.FakeRouteSiteSource
import org.julakali.powertrip.shared.settings.DataStorePreferencesRepository
import org.julakali.powertrip.shared.settings.InMemoryPreferencesDataStore
import org.julakali.powertrip.shared.testDispatchers
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.julakali.powertrip.shared.domain.NetworkPreferences
import kotlin.test.assertTrue

class ChargeNowViewModelTest {

    private val main = TestMain()

    @BeforeTest
    fun setUpMainDispatcher() = main.setUp()

    @AfterTest
    fun tearDownMainDispatcher() = main.tearDown()

    private val here = LatLon(48.0, 11.0)
    private val preferences = DataStorePreferencesRepository(InMemoryPreferencesDataStore())
    private val fixes = MutableSharedFlow<Fix>(replay = 1)
    private val feature = ChargeStopsFeature(
        locationSource = object : LocationSource {
            override val updates: Flow<Fix> = fixes
            override suspend fun currentFix(): Fix? = fixes.replayCache.firstOrNull()
        },
        parentScope = CoroutineScope(Dispatchers.Unconfined),
    ).apply { start() }
    private fun site(id: String, northKm: Double) = ChargeSite(
        id = id,
        name = id,
        operator = "Ionity",
        position = LatLon(here.lat + northKm / 111.0, here.lon),
        connectors = listOf(Connector(ConnectorType.CCS2, 300.0, 4)),
    )
    private val nearby = site("near", 1.0)
    private val further = site("further", 3.0)
    private val store = MutableStateFlow<List<ChargeSite>>(emptyList())
    private var loading: CompletableDeferred<Unit>? = null
    private val repository = object : SiteRepository {
        override suspend fun covers(area: SearchArea, networkKeys: Set<String>): Boolean = true
        override suspend fun storedSites(ids: Set<String>): Map<String, ChargeSite> = emptyMap()
        override suspend fun load(area: SearchArea, networkKeys: Set<String>) {
            loading?.await()
            store.update { listOf(nearby, further) }
        }

        override fun storedSitesIn(box: BoundingBox, filter: MapFilter): Flow<List<ChargeSite>> = store

        override fun storedSitesIn(area: SearchArea): Flow<List<ChargeSite>> = store

        override suspend fun invalidate() = Unit
    }


    private val statusStore = MutableStateFlow<Map<String, List<ChargePointStatus>>>(emptyMap())
    private val refreshedIds = mutableListOf<String>()
    private val statusRepository = object : ChargePointStatusRepository {
        override val statuses: Flow<Map<String, List<ChargePointStatus>>> = statusStore
        override suspend fun refresh(ids: Collection<String>) { refreshedIds += ids }
    }

    private val trips = TripRepository()
    private val road = Route(points = listOf(here, further.position), distanceKm = 4.2, durationMinutes = 6.0)
    private var routes = FakeRouteSiteSource(road, emptyList())

    private fun viewModel() = main.track(
        ChargeNowViewModel(
            feature,
            ChargeNowObserver(repository, statusRepository, preferences, testDispatchers),
            RefreshChargeNowInteractor(repository, statusRepository, preferences),
            RouteToChargerInteractor(routes),
            trips,
        ),
    )

    private suspend fun ChargeNowViewModel.awaitOpen(condition: (ChargeNowSheetUiState.Open) -> Boolean) =
        withTimeout(5_000) { uiState.first { it is ChargeNowSheetUiState.Open && condition(it) } } as ChargeNowSheetUiState.Open

    private val ChargeNowSheetUiState.Open.result get() = (content as? ChargeNowUiState.Ready)?.result

    @Test
    fun `the sheet starts closed`() {
        assertEquals(ChargeNowSheetUiState.Closed, viewModel().uiState.value)
    }

    @Test
    fun `opening the sheet ranks what is nearby from the current fix`() = runBlocking<Unit> {
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()

        viewModel.onSheetOpened()

        val open = viewModel.awaitOpen { it.result?.isEmpty == false }
        assertEquals(listOf("near", "further"), open.result?.candidates?.map { it.site.id })
    }

    @Test
    fun `opened during a drive it lists what lies ahead on the trip`() = runBlocking<Unit> {
        val destination = Destination("München", LatLon(here.lat + 2.0, here.lon))
        val plan = TripPlan(
            route = Route(listOf(LatLon(here.lat - 0.1, here.lon), destination.position), distanceKm = 233.0, durationMinutes = 140.0),
            destination = destination,
            stops = emptyList(),
            driveMinutes = 140.0,
            chargeMinutes = 0.0,
            arrivalSocPercent = 30.0,
        )
        trips.update { it.committed(CommittedTrip(plan, startSocPercent = 60.0, committedAtEpochMillis = 1L)) }
        store.value = listOf(site("behind", -5.0), nearby, further)
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()

        viewModel.onSheetOpenedWhileDriving()

        val open = viewModel.awaitOpen { it.result?.isEmpty == false }
        assertTrue(open.alongRoute)
        assertEquals(listOf("near", "further"), open.result?.candidates?.map { it.site.id })
    }

    /** What the store holds of other networks is chance until the refill has asked for them. */
    @Test
    fun `during a drive other networks are only listed once the refill is through`() = runBlocking<Unit> {
        val destination = Destination("München", LatLon(here.lat + 2.0, here.lon))
        val plan = TripPlan(
            route = Route(listOf(LatLon(here.lat - 0.1, here.lon), destination.position), distanceKm = 233.0, durationMinutes = 140.0),
            destination = destination,
            stops = emptyList(),
            driveMinutes = 140.0,
            chargeMinutes = 0.0,
            arrivalSocPercent = 30.0,
        )
        trips.update { it.committed(CommittedTrip(plan, startSocPercent = 60.0, committedAtEpochMillis = 1L)) }
        preferences.setNetworks(NetworkPreferences(onlyPreferred = true, preferredOperators = setOf("ionity")))
        store.value = listOf(nearby)
        loading = CompletableDeferred()
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()

        viewModel.onSheetOpenedWhileDriving()

        assertNull(withTimeoutOrNull(300) { viewModel.awaitOpen { it.result != null } })
        loading?.complete(Unit)
        assertEquals(listOf("near", "further"), viewModel.awaitOpen { it.result != null }.result?.candidates?.map { it.site.id })
    }

    @Test
    fun `opened on the way to a charger alone it lists what is around`() = runBlocking<Unit> {
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()

        viewModel.onSheetOpenedWhileDriving()

        assertEquals(false, viewModel.awaitOpen { it.result?.isEmpty == false }.alongRoute)
    }

    @Test
    fun `the nearest candidate is selected until the driver picks another`() = runBlocking<Unit> {
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()
        viewModel.onSheetOpened()
        assertEquals("near", viewModel.awaitOpen { it.selected != null }.selected?.site?.id)

        viewModel.onCandidateSelected("further")

        assertEquals(2, viewModel.awaitOpen { it.selected?.site?.id == "further" }.selectedRank)
    }

    @Test
    fun `picking a station fetches the road to it from where the sheet was opened`() = runBlocking<Unit> {
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()
        viewModel.onSheetOpened()
        viewModel.awaitOpen { it.routeToSelected != null }

        viewModel.onCandidateSelected("further")

        assertEquals(road, viewModel.awaitOpen { it.selected?.site?.id == "further" && it.routeToSelected != null }.routeToSelected)
        assertEquals(here to further.position, routes.plainRoutes.last())
    }

    @Test
    fun `the nearest station gets its road without a tap`() = runBlocking<Unit> {
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()

        viewModel.onSheetOpened()

        val open = viewModel.awaitOpen { it.routeToSelected != null }
        assertEquals(road, open.routeToSelected)
        assertEquals(listOf(here to open.selected!!.site.position), routes.plainRoutes)
    }

    @Test
    fun `tapping the picked station again fetches nothing twice`() = runBlocking<Unit> {
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()
        viewModel.onSheetOpened()
        viewModel.awaitOpen { it.selected != null }

        viewModel.onCandidateSelected("further")
        viewModel.awaitOpen { it.selected?.site?.id == "further" && it.routeToSelected != null }
        viewModel.onCandidateSelected("further")

        assertEquals(1, routes.plainRoutes.count { it.second == further.position })
        assertEquals(road, viewModel.awaitOpen { it.selected?.site?.id == "further" }.routeToSelected)
    }

    @Test
    fun `a station no road leads to stays without one`() = runBlocking<Unit> {
        routes = FakeRouteSiteSource(null, emptyList())
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()
        viewModel.onSheetOpened()
        viewModel.awaitOpen { it.selected != null }

        viewModel.onCandidateSelected("further")

        assertEquals(null, viewModel.awaitOpen { it.selected?.site?.id == "further" }.routeToSelected)
        assertEquals(1, routes.plainRoutes.count { it.second == further.position })
    }

    @Test
    fun `reopening the sheet is back on the nearest and its road`() = runBlocking<Unit> {
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()
        viewModel.onSheetOpened()
        viewModel.awaitOpen { it.selected != null }
        viewModel.onCandidateSelected("further")
        viewModel.awaitOpen { it.selected?.site?.id == "further" && it.routeToSelected != null }

        viewModel.onSheetClosed()
        viewModel.onSheetOpened()

        val reopened = viewModel.awaitOpen { it.selectedSiteId == null && it.routeToSelected != null }
        assertEquals(here to reopened.selected!!.site.position, routes.plainRoutes.last())
        assertTrue(reopened.selected.site.id != "further")
    }

    @Test
    fun `closing the sheet closes it, and reopening starts on the nearest again`() = runBlocking<Unit> {
        fixes.emit(Fix(here, null, null, 0L))
        val viewModel = viewModel()
        viewModel.onSheetOpened()
        viewModel.onCandidateSelected("further")

        viewModel.onSheetClosed()
        withTimeout(5_000) { viewModel.uiState.first { it == ChargeNowSheetUiState.Closed } }

        viewModel.onSheetOpened()
        viewModel.awaitOpen { it.selected?.site?.id == "near" }
    }

    @Test
    fun `without a fix the open sheet has no position and nothing selected`() = runBlocking<Unit> {
        val viewModel = viewModel()

        viewModel.onSheetOpened()

        val open = viewModel.awaitOpen { true }
        assertEquals(ChargeNowUiState.NoPosition, open.content)
        assertEquals(null, open.selected)
    }
}
