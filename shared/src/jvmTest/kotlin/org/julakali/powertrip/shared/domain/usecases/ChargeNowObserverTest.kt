package org.julakali.powertrip.shared.domain.usecases

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.flow.onEach

import org.julakali.powertrip.shared.testDispatchers
import org.julakali.powertrip.shared.domain.BoundingBox
import org.julakali.powertrip.shared.domain.CHARGE_NOW_RADIUS_KM
import org.julakali.powertrip.shared.domain.CHARGE_NOW_SLICE
import org.julakali.powertrip.shared.domain.ChargeFilters
import org.julakali.powertrip.shared.domain.ChargeNowResult
import org.julakali.powertrip.shared.domain.ChargeSite
import org.julakali.powertrip.shared.domain.ChargePointStatusRepository
import org.julakali.powertrip.shared.domain.ChargePointStatus
import org.julakali.powertrip.shared.domain.ChargePointState
import org.julakali.powertrip.shared.domain.Connector
import org.julakali.powertrip.shared.domain.ConnectorType
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.MapFilter
import org.julakali.powertrip.shared.domain.NetworkPreferences
import org.julakali.powertrip.shared.domain.RelaxedFilter
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.RouteChargers
import org.julakali.powertrip.shared.domain.PolylineArea
import org.julakali.powertrip.shared.domain.SiteAvailability
import org.julakali.powertrip.shared.domain.SearchArea
import org.julakali.powertrip.shared.domain.SiteRepository
import org.julakali.powertrip.shared.settings.InMemoryPreferencesDataStore
import org.julakali.powertrip.shared.settings.DataStorePreferencesRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

@OptIn(kotlin.ExperimentalStdlibApi::class)
class ObserveChargeNowTest {

    private val here = LatLon(48.0, 11.0)
    private val preferences = DataStorePreferencesRepository(InMemoryPreferencesDataStore())
    private val store = MutableStateFlow<List<ChargeSite>>(emptyList())
    private var fetched: List<ChargeSite> = emptyList()
    private val fetches = mutableListOf<Pair<SearchArea, Set<String>>>()
    private var storeCollectedOn: CoroutineDispatcher? = null

    private val repository = object : SiteRepository {
        override suspend fun covers(area: SearchArea, networkKeys: Set<String>): Boolean = true
        override suspend fun storedSites(ids: Set<String>): Map<String, ChargeSite> = emptyMap()
        override fun storedSitesIn(area: SearchArea): Flow<List<ChargeSite>> = flowOf(emptyList())
        override suspend fun invalidate() {}
        override suspend fun load(area: SearchArea, networkKeys: Set<String>) {
            fetches += area to networkKeys
            store.update { it + fetched }
        }

        override fun storedSitesIn(box: BoundingBox, filter: MapFilter): Flow<List<ChargeSite>> =
            store.onEach { storeCollectedOn = coroutineContext[kotlinx.coroutines.CoroutineDispatcher.Key] }
                .map { sites -> sites.filter(filter.networks::allowsSite) }
    }


    private val statusStore = MutableStateFlow<Map<String, List<ChargePointStatus>>>(emptyMap())
    private val refreshedIds = mutableListOf<String>()
    private val statusRepository = object : ChargePointStatusRepository {
        override val statuses: Flow<Map<String, List<ChargePointStatus>>> = statusStore
        override suspend fun refresh(ids: Collection<String>) { refreshedIds += ids }
    }

    private val observe = ChargeNowObserver(repository, statusRepository, preferences, testDispatchers)
    private val refresh = RefreshChargeNowInteractor(repository, statusRepository, preferences)

    /** [northKm] north of [here]. */
    private fun site(id: String, powerKw: Double, northKm: Double, liveStatusId: String? = null) = ChargeSite(
        id = id,
        name = id,
        operator = "Ionity",
        position = LatLon(here.lat + northKm / 111.19, here.lon),
        connectors = listOf(Connector(ConnectorType.CCS2, powerKw, 4)),
        liveStatusId = liveStatusId,
    )

    /** A full site is listed with its numbers, after the best ones; a broken one not at all. */
    @Test
    fun `a full site is shown but never among the best, a broken one is hidden`() = runBlocking {
        store.value = listOf(
            site("full", 300.0, 1.0, liveStatusId = "live-full"),
            site("broken", 300.0, 1.5, liveStatusId = "live-broken"),
            site("unknown", 300.0, 2.0, liveStatusId = "live-unknown"),
            site("free", 300.0, 2.5, liveStatusId = "live-free"),
            site("silent", 300.0, 3.0),
        )
        statusStore.value = mapOf(
            "live-full" to listOf(ChargePointStatus(ChargePointState.OCCUPIED), ChargePointStatus(ChargePointState.RESERVED)),
            "live-broken" to listOf(ChargePointStatus(ChargePointState.OUT_OF_ORDER)),
            "live-unknown" to emptyList(),
            "live-free" to listOf(ChargePointStatus(ChargePointState.OCCUPIED), ChargePointStatus(ChargePointState.AVAILABLE)),
        )

        observe(ChargeNowObserver.Params(here))

        val result = await { it != null }!!
        assertEquals(listOf("unknown", "free", "silent"), result.candidates.map { it.site.id })
        assertEquals(listOf("full"), result.more.map { it.site.id })
        assertEquals(SiteAvailability.Live(free = 0, total = 2), result.more.single().availability)
        assertEquals(SiteAvailability.Live(free = 1, total = 2), result.candidates[1].availability)
        assertNull(result.candidates[0].availability)
    }

    private val route = Route(points = listOf(here, LatLon(here.lat + 200.0 / 111.19, here.lon)), distanceKm = 200.0, durationMinutes = 120.0)

    private fun eastOf(site: ChargeSite, km: Double) = site.copy(position = LatLon(site.position.lat, site.position.lon + km / 74.4))

    @Test
    fun `during a drive only what lies ahead on the route counts, in the order it comes`() = runBlocking {
        val driver = LatLon(here.lat + 20.0 / 111.19, here.lon)
        store.value = listOf(
            site("second", 300.0, 60.0),
            site("behind", 300.0, 10.0),
            eastOf(site("beside", 300.0, 30.0), km = 8.0),
            site("first", 300.0, 25.0),
            site("too-far", 300.0, 150.0),
        )

        observe(ChargeNowObserver.Params(driver, along = route))

        val result = await { it != null }!!
        assertEquals(listOf("first", "second"), (result.candidates + result.more).map { it.site.id })
        assertEquals(5.0, result.candidates.first().distanceKm, 0.1)
    }

    private val onlyIonity = NetworkPreferences(onlyPreferred = true, preferredOperators = setOf("ionity"))

    private fun ChargeSite.of(network: String) = copy(networkKey = network)

    /** On the 200 km route with no stop the reach is 30 km. */
    @Test
    fun `during a drive the driver's networks come first however many others are nearer, the others only fill up`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = (1..CHARGE_NOW_SLICE + 5).map { site("shell$it", 300.0, it * 0.1).of("shell") } +
            listOf(site("near", 300.0, 20.0).of("ionity"), site("far", 300.0, 60.0).of("ionity"))

        observe(ChargeNowObserver.Params(here, along = route))

        val result = await { it != null }!!
        assertEquals(listOf("near", "shell1", "shell2"), result.candidates.map { it.site.id })
        assertEquals(listOf("far"), result.more.map { it.site.id })
        assertEquals(30.0, result.reachKm!!, 0.1)
        assertTrue(result.moreOwnNetworks)
    }

    @Test
    fun `three of the driver's networks within reach leave the others out, full ones count`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = listOf(site("shell", 300.0, 1.0).of("shell")) + (1..3).map { site("ionity$it", 300.0, it * 5.0, liveStatusId = "live$it").of("ionity") }
        statusStore.value = mapOf("live1" to listOf(ChargePointStatus(ChargePointState.OCCUPIED)))

        observe(ChargeNowObserver.Params(here, along = route))

        val result = await { it != null }!!
        assertEquals(listOf("ionity1", "ionity2", "ionity3"), result.candidates.map { it.site.id })
        assertTrue(result.relaxed.isEmpty())
    }

    @Test
    fun `more than three of the driver's networks within reach are all listed, the ones past it follow later`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = (1..4).map { site("ionity$it", 300.0, it * 5.0).of("ionity") } + site("far", 300.0, 90.0).of("ionity")

        observe(ChargeNowObserver.Params(here, along = route))

        val result = await { it != null }!!
        assertEquals(listOf("ionity1", "ionity2", "ionity3", "ionity4"), result.candidates.map { it.site.id })
        assertEquals(listOf("far"), result.more.map { it.site.id })
    }

    @Test
    fun `with none of the driver's networks within reach, the others there come first and the driver's after`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = listOf(
            site("far", 300.0, 60.0).of("ionity"),
            site("shell", 300.0, 12.0).of("shell"),
            site("aral", 300.0, 5.0).of("aral"),
            site("shell-past-reach", 300.0, 45.0).of("shell"),
        )

        observe(ChargeNowObserver.Params(here, along = route))

        val result = await { it != null }!!
        assertEquals(listOf(RelaxedFilter.NETWORKS), result.relaxed)
        assertEquals(listOf("aral", "shell", "far"), (result.candidates + result.more).map { it.site.id })
    }

    @Test
    fun `one of the driver's networks within reach that is full does not keep the others out, and is listed where it lies`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = listOf(site("full", 300.0, 10.0, liveStatusId = "live-full").of("ionity"), site("shell", 300.0, 12.0).of("shell"))
        statusStore.value = mapOf("live-full" to listOf(ChargePointStatus(ChargePointState.OCCUPIED)))

        observe(ChargeNowObserver.Params(here, along = route))

        val result = await { it != null }!!
        assertEquals(listOf("full", "shell"), result.candidates.map { it.site.id })
        assertEquals(listOf(RelaxedFilter.NETWORKS), result.relaxed)
    }

    @Test
    fun `during a drive a full charger keeps its place among the next ones`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = listOf(site("full", 300.0, 10.0, liveStatusId = "live-full").of("ionity"), site("free", 300.0, 20.0).of("ionity"))
        statusStore.value = mapOf("live-full" to listOf(ChargePointStatus(ChargePointState.OCCUPIED)))

        observe(ChargeNowObserver.Params(here, along = route))

        val result = await { it != null }!!
        assertEquals(listOf("full", "free"), result.candidates.map { it.site.id })
        assertEquals(SiteAvailability.Live(free = 0, total = 1), result.candidates.first().availability)
    }

    /** 30 km before the route's end, half of what is left is 15 km: less than the section's share. */
    @Test
    fun `the reach ends halfway to the next stop`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        val driver = LatLon(here.lat + 170.0 / 111.19, here.lon)
        store.value = listOf(site("past-halfway", 300.0, 190.0).of("ionity"), site("shell", 300.0, 182.0).of("shell"))

        observe(ChargeNowObserver.Params(driver, along = route))

        val result = await { it != null }!!
        assertEquals(listOf("shell", "past-halfway"), result.candidates.map { it.site.id })
    }

    /** A stop 100 km ahead makes the section 100 km and the reach 15, not the 30 of the whole route. */
    @Test
    fun `the section ends at the next charging stop`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = listOf(site("ionity", 300.0, 20.0).of("ionity"), site("shell", 300.0, 12.0).of("shell"))

        observe(ChargeNowObserver.Params(here, along = route, stops = listOf(site("stop", 300.0, 100.0))))

        assertEquals(listOf("shell", "ionity"), await { it != null }!!.candidates.map { it.site.id })
    }

    @Test
    fun `the trip's own stops are not offered again`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        val stop = site("stop", 300.0, 12.0).of("ionity")
        store.value = listOf(stop, site("other", 300.0, 14.0).of("ionity"))

        observe(ChargeNowObserver.Params(here, along = route, stops = listOf(stop)))

        val result = await { it != null }!!
        assertEquals(listOf("other"), (result.candidates + result.more).map { it.site.id })
    }

    @Test
    fun `the trip plan's chargers are ranked without asking for the driver's networks again`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        val planned = RouteChargers(listOf(site("near", 300.0, 20.0, liveStatusId = "live-near").of("ionity"), site("far", 300.0, 60.0).of("ionity")), setOf("ionity"))

        observe(ChargeNowObserver.Params(here, along = route, chargers = planned))
        refresh(RefreshChargeNowInteractor.Params(here, along = route, chargers = planned)).getOrThrow()

        val result = await { it != null }!!
        assertEquals(listOf("near", "far"), result.candidates.map { it.site.id })
        assertTrue(fetches.none { it.second.isNotEmpty() })
        assertEquals("live-near", refreshedIds.first())
    }

    @Test
    fun `with the trip plan's chargers all out of reach, every network within reach is fetched`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        val planned = RouteChargers(listOf(site("far", 300.0, 60.0).of("ionity")), setOf("ionity"))
        fetched = listOf(site("shell", 300.0, 12.0).of("shell"))

        observe(ChargeNowObserver.Params(here, along = route, chargers = planned))
        refresh(RefreshChargeNowInteractor.Params(here, along = route, chargers = planned)).getOrThrow()

        assertEquals(listOf(emptySet<String>()), fetches.map { it.second })
        assertEquals(30.0, (fetches.single().first as PolylineArea).lengthKm, 0.5)
        val result = await { it?.candidates?.size == 2 }!!
        assertEquals(listOf("shell", "far"), result.candidates.map { it.site.id })
        assertEquals(listOf(RelaxedFilter.NETWORKS), result.relaxed)
    }

    @Test
    fun `chargers planned with all networks serve the driver's ones without asking again`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        val planned = RouteChargers(listOf(site("ionity", 300.0, 20.0).of("ionity"), site("shell", 300.0, 12.0).of("shell")), emptySet())

        observe(ChargeNowObserver.Params(here, along = route, chargers = planned))
        refresh(RefreshChargeNowInteractor.Params(here, along = route, chargers = planned)).getOrThrow()

        assertTrue(fetches.none { it.second.isNotEmpty() })
        assertEquals("ionity", await { it != null }!!.candidates.first().site.id)
    }

    @Test
    fun `chargers planned with other networks than the driver's current ones are not trusted`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        val planned = RouteChargers(listOf(site("tesla", 300.0, 20.0).of("tesla")), setOf("tesla"))

        refresh(RefreshChargeNowInteractor.Params(here, along = route, chargers = planned)).getOrThrow()

        assertEquals(setOf("ionity"), fetches.first().second)
    }

    @Test
    fun `with fewer than three of any network within reach, the driver's next ones past it fill up`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = listOf(site("shell", 300.0, 12.0).of("shell"), site("ionity", 300.0, 50.0).of("ionity"), site("ionity2", 300.0, 70.0).of("ionity"), site("ionity3", 300.0, 90.0).of("ionity"))

        observe(ChargeNowObserver.Params(here, along = route))

        val result = await { it != null }!!
        assertEquals(listOf("shell", "ionity", "ionity2"), result.candidates.map { it.site.id })
        assertEquals(listOf("ionity3"), result.more.map { it.site.id })
    }

    @Test
    fun `during a drive the refill fetches every network within reach when fewer than three of the driver's are there`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = listOf(site("near", 300.0, 5.0).of("ionity"), site("near2", 300.0, 8.0).of("ionity"))

        refresh(RefreshChargeNowInteractor.Params(here, along = route)).getOrThrow()

        assertEquals(listOf(setOf("ionity"), emptySet()), fetches.map { it.second })
    }

    @Test
    fun `during a drive the refill fetches every network within reach when the driver's have nothing there`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = listOf(site("far", 300.0, 60.0).of("ionity"))
        fetched = listOf(site("shell", 300.0, 12.0, liveStatusId = "live-shell").of("shell"))

        refresh(RefreshChargeNowInteractor.Params(here, along = route)).getOrThrow()

        assertEquals(listOf(setOf("ionity"), emptySet()), fetches.map { it.second })
        val reach = fetches.last().first as PolylineArea
        assertEquals(30.0, reach.lengthKm, 0.5)
        assertEquals(listOf("live-shell"), refreshedIds)
    }

    @Test
    fun `during a drive the refill leaves other networks alone while three of the driver's are within reach`() = runBlocking {
        preferences.setNetworks(onlyIonity)
        store.value = (1..3).map { site("near$it", 300.0, it * 5.0).of("ionity") }

        refresh(RefreshChargeNowInteractor.Params(here, along = route)).getOrThrow()

        assertEquals(listOf(setOf("ionity")), fetches.map { it.second })
    }

    @Test
    fun `during a drive the refill asks for the live state of what lies ahead`() = runBlocking {
        store.value = listOf(site("ahead", 300.0, 30.0, liveStatusId = "live-ahead"), site("behind", 300.0, -5.0, liveStatusId = "live-behind"))

        refresh(RefreshChargeNowInteractor.Params(here, along = route)).getOrThrow()

        assertEquals(listOf("live-ahead"), refreshedIds)
        assertTrue(fetches.single().first is PolylineArea)
    }

    @Test
    fun `the refill asks for the live state of the slice`() = runBlocking {
        store.value = listOf(site("a", 300.0, 1.0, liveStatusId = "live-a"), site("b", 300.0, 2.0))

        refresh(RefreshChargeNowInteractor.Params(here)).getOrThrow()

        assertEquals(listOf("live-a"), refreshedIds)
    }

    private suspend fun await(matching: (ChargeNowResult?) -> Boolean): ChargeNowResult? =
        withTimeout(5_000) { observe.flow.first(matching) }

    @Test
    fun `without a position there is no result`() = runBlocking {
        observe(ChargeNowObserver.Params(position = null))

        assertNull(await { true })
    }

    /** Merging the store's rows is the expensive part; the sheet is animating on main meanwhile. */
    @Test
    fun `the store is read and merged on the computation dispatcher`() = runBlocking {
        store.value = listOf(site("near", 300.0, 1.0))

        observe(ChargeNowObserver.Params(here))
        await { it != null }

        assertEquals(testDispatchers.computation, storeCollectedOn)
    }

    @Test
    fun `the stored sites are ranked nearest first`() = runBlocking {
        store.value = listOf(site("far", 300.0, 5.0), site("near", 300.0, 1.0))

        observe(ChargeNowObserver.Params(here))

        assertEquals(listOf("near", "far"), await { it != null }?.candidates?.map { it.site.id })
    }

    /** A sheet shows a handful; the ranking never looks past the nearest slice of the store. */
    @Test
    fun `the ranking takes the nearest slice of the store, not the region`() = runBlocking {
        store.value = (1..CHARGE_NOW_SLICE + 5).map { site("s$it", 300.0, it * 0.1) }

        observe(ChargeNowObserver.Params(here))

        val result = await { it != null }!!
        val all = result.candidates + result.more
        assertEquals(CHARGE_NOW_SLICE, all.size)
        assertEquals((1..CHARGE_NOW_SLICE).map { "s$it" }, all.map { it.site.id })
    }

    @Test
    fun `sites outside the fetch radius are left out`() = runBlocking {
        store.value = listOf(site("near", 300.0, 1.0), site("elsewhere", 300.0, 500.0))

        observe(ChargeNowObserver.Params(here))

        val result = await { it != null }
        assertEquals(listOf("near"), (result!!.candidates + result.more).map { it.site.id })
    }

    /** The sheet follows a filter change while it is open. */
    @Test
    fun `a filter change re-ranks without a refill`() = runBlocking {
        store.value = listOf(site("hpc", 300.0, 1.0), site("mid", 100.0, 2.0), site("mid2", 100.0, 3.0))
        observe(ChargeNowObserver.Params(here))
        // Only one site reaches the default minimum power; the weaker two stay out, the power never gives way.
        assertEquals(listOf("hpc"), await { it != null }?.candidates?.map { it.site.id })

        preferences.setChargeFilters(ChargeFilters(minPowerKw = 50.0))

        assertEquals(3, await { it?.candidates?.size == 3 }?.candidates?.size)
        assertTrue(fetches.isEmpty())
    }

    @Test
    fun `a refill reaches the ranking through the store`() = runBlocking {
        fetched = listOf(site("new", 300.0, 1.0))
        observe(ChargeNowObserver.Params(here))
        assertTrue(await { it != null }!!.isEmpty)

        refresh(RefreshChargeNowInteractor.Params(here)).getOrThrow()

        assertEquals(listOf("new"), await { it?.isEmpty == false }?.candidates?.map { it.site.id })
    }

    @Test
    fun `in ac mode the refill asks for every network`() = runBlocking {
        preferences.setNetworks(NetworkPreferences(onlyPreferred = true, preferredOperators = setOf("ionity")))
        preferences.setChargeFilters(ChargeFilters(slowMode = true))

        refresh(RefreshChargeNowInteractor.Params(here)).getOrThrow()

        assertEquals(emptySet(), fetches.single().second)
    }

    @Test
    fun `the refill asks the fixed radius for the selected networks`() = runBlocking {
        preferences.setNetworks(NetworkPreferences(onlyPreferred = true, preferredOperators = setOf("ionity")))

        refresh(RefreshChargeNowInteractor.Params(here)).getOrThrow()

        val (area, networks) = fetches.single()
        assertEquals(CHARGE_NOW_RADIUS_KM, area.radiusKm)
        assertEquals(setOf("ionity"), networks)
    }
}
