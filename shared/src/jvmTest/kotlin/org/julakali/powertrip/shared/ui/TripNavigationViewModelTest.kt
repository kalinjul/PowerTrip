package org.julakali.powertrip.shared.ui

import org.julakali.powertrip.shared.domain.usecases.UpdateChargeFiltersInteractor
import org.julakali.powertrip.shared.domain.usecases.SwitchOffAcModeInteractor
import kotlinx.coroutines.flow.MutableStateFlow
import org.julakali.powertrip.shared.domain.EnergyState
import org.julakali.powertrip.shared.domain.SoCSource
import org.julakali.powertrip.shared.domain.SoCSourceKind
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import org.julakali.powertrip.shared.ChargeStopsFeature
import org.julakali.powertrip.shared.FakeVehicleCatalog
import org.julakali.powertrip.shared.domain.ChargeFilters
import org.julakali.powertrip.shared.domain.ChargeSite
import org.julakali.powertrip.shared.domain.ConnectorType
import org.julakali.powertrip.shared.domain.Fix
import org.julakali.powertrip.shared.domain.LocationSource
import org.julakali.powertrip.shared.domain.NetworkPreferences
import org.julakali.powertrip.shared.domain.TripPlanResult
import org.julakali.powertrip.shared.domain.TripPlanning
import org.julakali.powertrip.shared.domain.VehicleProfile
import org.julakali.powertrip.shared.domain.usecases.EndTripInteractor
import org.julakali.powertrip.shared.domain.usecases.ReplanCommittedTripInteractor
import org.julakali.powertrip.shared.domain.usecases.RestoreTripInteractor
import org.julakali.powertrip.shared.domain.usecases.UpdateManualSocInteractor
import org.julakali.powertrip.shared.settings.DataStorePreferencesRepository
import org.julakali.powertrip.shared.settings.InMemoryPreferencesDataStore
import org.julakali.powertrip.shared.testDispatchers
import org.julakali.powertrip.shared.testVehicleRepository
import org.julakali.powertrip.shared.domain.CommittedTrip
import org.julakali.powertrip.shared.domain.Destination
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.PlannedStop
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.TripPlan
import org.julakali.powertrip.shared.domain.TripRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class TripNavigationViewModelTest {

    private val main = TestMain()

    @BeforeTest
    fun setUpMainDispatcher() = main.setUp()

    @AfterTest
    fun tearDownMainDispatcher() = main.tearDown()

    private val hamburg = LatLon(53.55, 9.99)
    private val kassel = LatLon(51.31, 9.48)
    private val wuerzburg = LatLon(49.79, 9.95)
    private val muenchen = Destination("München", LatLon(48.137, 11.575))
    private val trips = TripRepository()

    private fun stop(id: String, position: LatLon, kmFromStart: Double) = PlannedStop(
        site = ChargeSite(id = id, name = id, operator = null, position = position, connectors = emptyList()),
        kmFromStart = kmFromStart,
        arrivalSocPercent = 15.0,
        departureSocPercent = 70.0,
        chargeKwh = 40.0,
        chargeMinutes = 20.0,
        etaMinutesFromStart = kmFromStart,
        maxPowerKw = 150.0,
    )

    private fun plan(vararg stops: PlannedStop) = TripPlan(
        route = Route(listOf(hamburg, muenchen.position), distanceKm = 776.0, durationMinutes = 470.0),
        destination = muenchen,
        stops = stops.toList(),
        driveMinutes = 470.0,
        chargeMinutes = 40.0,
        arrivalSocPercent = 30.0,
    )

    private suspend fun commit(plan: TripPlan) {
        trips.update { it.committed(CommittedTrip(plan, startSocPercent = 60.0, committedAtEpochMillis = 1L)) }
    }

    private val vehicles = testVehicleRepository()
    private val fixes = MutableSharedFlow<Fix>(extraBufferCapacity = 8)
    private var plannedFrom: LatLon? = null
    private var plannedSoc: Double? = null
    private var replanned: TripPlanResult = TripPlanResult.Planned(plan(stop("c", wuerzburg, 200.0)))

    private val planner = object : TripPlanning {
        override suspend fun plan(
            from: LatLon,
            destination: Destination,
            vehicle: VehicleProfile,
            startSocPercent: Double,
            arrivalSocPercent: Double,
            filters: ChargeFilters,
            networks: NetworkPreferences,
            allNetworks: Boolean,
        ): TripPlanResult {
            plannedFrom = from
            plannedSoc = startSocPercent
            return replanned
        }
    }

    private val carLevel = MutableStateFlow<EnergyState?>(null)
    private val preferences = DataStorePreferencesRepository(InMemoryPreferencesDataStore())

    private val feature = ChargeStopsFeature(
        locationSource = object : LocationSource {
            override val updates = fixes
            override suspend fun currentFix() = null
        },
        socSource = object : SoCSource {
            override val kind = SoCSourceKind.CAR_HARDWARE
            override val energy = carLevel
        },
        parentScope = CoroutineScope(Dispatchers.Unconfined),
    ).also { it.start() }

    private fun viewModel() = main.track(
        TripNavigationViewModel(
            trips,
            feature,
            ReplanCommittedTripInteractor(
                planner,
                vehicles,
                FakeVehicleCatalog(),
                DataStorePreferencesRepository(InMemoryPreferencesDataStore()),
                { null },
                trips,
                UpdateManualSocInteractor(vehicles),
                { 99L },
                testDispatchers,
            ),
            EndTripInteractor(trips),
            RestoreTripInteractor(trips),
            time = { 7L },
            vehicles = vehicles,
            switchOffAcMode = SwitchOffAcModeInteractor(preferences, UpdateChargeFiltersInteractor(preferences)),
        ),
    )

    private fun TripNavigationViewModel.standingAt(position: LatLon) = onDriveFix(Fix(position, null, 0.0, 0L))

    private suspend fun drivingTwoStops(): TripNavigationViewModel {
        vehicles.setVehicle(VehicleProfile("Testwagen", 77.0, 18.0, setOf(ConnectorType.CCS2)))
        vehicles.setManualSocPercent(60.0)
        commit(plan(stop("a", kassel, 300.0), stop("b", wuerzburg, 500.0)))
        return viewModel().also {
            it.start()
            it.uiState.await { state -> state.driving }
        }
    }

    @Test
    fun `starting the drive switches AC mode off`() = runBlocking<Unit> {
        preferences.setChargeFilters(ChargeFilters(slowMode = true))

        drivingTwoStops()

        withTimeout(5_000) { preferences.chargeFilters.first { !it.slowMode } }
    }

    @Test
    fun `stöbermodus stays on for the drive`() = runBlocking<Unit> {
        preferences.setNetworks(NetworkPreferences(onlyPreferred = false, preferredOperators = setOf("ionity")))

        drivingTwoStops()

        assertEquals(false, preferences.networks.first().onlyPreferred)
    }

    @Test
    fun `driving to a picked charger switches AC mode off`() = runBlocking<Unit> {
        preferences.setChargeFilters(ChargeFilters(slowMode = true))
        val viewModel = viewModel()

        viewModel.startTo(stop("picked", kassel, 0.0).site)

        withTimeout(5_000) { preferences.chargeFilters.first { !it.slowMode } }
    }

    @Test
    fun `standing at the next stop rests the drive there, with what the plan charges`() = runBlocking {
        val viewModel = drivingTwoStops()

        viewModel.standingAt(kassel)

        val reached = viewModel.uiState.await { it.atStop != null }.atStop!!
        assertEquals("a", reached.name)
        assertEquals(1, reached.stopIndex)
        assertEquals(70.0, reached.chargeToPercent)
        assertEquals(20.0, reached.chargeMinutes)
        assertEquals(7L, reached.arrivedAtEpochMillis)
    }

    @Test
    fun `rolling past a stop is not stopping there`() = runBlocking {
        val viewModel = drivingTwoStops()

        viewModel.onDriveFix(Fix(kassel, null, 30.0, 0L))
        viewModel.standingAt(hamburg)

        assertNull(viewModel.uiState.await { true }.atStop)
    }

    @Test
    fun `continuing plans the rest anew from the stop, with the level charged there`() = runBlocking {
        val viewModel = drivingTwoStops()
        viewModel.standingAt(kassel)
        viewModel.uiState.await { it.atStop != null }

        viewModel.continueDrive()

        val onward = viewModel.uiState.await { it.atStop == null && it.target?.arrivals?.first()?.name == "c" }
        assertEquals(listOf(wuerzburg, muenchen.position), onward.target?.waypoints)
        assertEquals(kassel, plannedFrom)
        assertEquals(70.0, plannedSoc)
        assertTrue(onward.driving)
    }

    @Test
    fun `driving off without a word continues just the same`() = runBlocking {
        val viewModel = drivingTwoStops()
        viewModel.standingAt(kassel)
        viewModel.uiState.await { it.atStop != null }

        viewModel.onDriveFix(Fix(LatLon(kassel.lat - 0.01, kassel.lon), null, 20.0, 0L))

        viewModel.uiState.await { it.atStop == null && it.target?.arrivals?.first()?.name == "c" }
        assertEquals(70.0, plannedSoc)
    }

    @Test
    fun `when the new plan does not come, the old plan's next stop is driven to`() = runBlocking {
        replanned = TripPlanResult.NoConnection
        val viewModel = drivingTwoStops()
        viewModel.standingAt(kassel)
        viewModel.uiState.await { it.atStop != null }

        viewModel.continueDrive()

        val onward = viewModel.uiState.await { it.atStop == null }
        assertEquals(listOf(wuerzburg, muenchen.position), onward.target?.waypoints)
        assertEquals(2, onward.target?.arrivals?.first()?.stopIndex)
    }

    @Test
    fun `a charger picked on the way is driven to first, and the trip goes on from there`() = runBlocking {
        val viewModel = drivingTwoStops()
        val picked = ChargeSite(id = "x", name = "Picked", operator = null, position = hamburg, connectors = emptyList())

        viewModel.startTo(picked)

        val detour = viewModel.uiState.await { it.target?.waypoints?.first() == hamburg }
        assertEquals("Picked", detour.target?.arrivals?.first()?.name)
        viewModel.standingAt(hamburg)
        assertNull(viewModel.uiState.await { it.atStop != null }.atStop?.chargeToPercent)

        viewModel.continueDrive()

        assertEquals("c", viewModel.uiState.await { it.atStop == null && it.target?.arrivals?.first()?.name == "c" }.target?.arrivals?.first()?.name)
    }

    private suspend fun TripNavigationViewModel.chargedAtPicked() {
        startTo(ChargeSite(id = "x", name = "Picked", operator = null, position = hamburg, connectors = emptyList()))
        uiState.await { it.target?.waypoints?.first() == hamburg }
        standingAt(hamburg)
        uiState.await { it.atStop != null }
        continueDrive()
        uiState.await { it.atStop == null && it.target?.arrivals?.first()?.name == "c" }
    }

    @Test
    fun `on from a picked charger with no level from the car, the trip is planned with 80 percent and says so`() = runBlocking {
        val viewModel = drivingTwoStops()

        viewModel.chargedAtPicked()

        assertEquals(80.0, plannedSoc)
        assertEquals(TripNavigationEvent.LevelAssumed(80.0), viewModel.event.await { it != null })
    }

    @Test
    fun `a level typed in at the picked charger is taken, not overwritten by an assumption`() = runBlocking {
        carLevel.value = EnergyState(20.0, SoCSourceKind.MANUAL, 0L)
        val viewModel = drivingTwoStops()
        viewModel.startTo(ChargeSite(id = "x", name = "Picked", operator = null, position = hamburg, connectors = emptyList()))
        viewModel.uiState.await { it.target?.waypoints?.first() == hamburg }
        viewModel.standingAt(hamburg)
        viewModel.uiState.await { it.atStop != null }

        carLevel.value = EnergyState(55.0, SoCSourceKind.MANUAL, 0L)
        viewModel.continueDrive()
        viewModel.uiState.await { it.atStop == null && it.target?.arrivals?.first()?.name == "c" }

        // The stored level, which typing one in sets.
        assertEquals(60.0, plannedSoc)
        assertNull(viewModel.event.value)
    }

    @Test
    fun `a re-plan that failed claims no assumed level`() = runBlocking {
        val viewModel = drivingTwoStops()
        replanned = TripPlanResult.NoConnection
        viewModel.startTo(ChargeSite(id = "x", name = "Picked", operator = null, position = hamburg, connectors = emptyList()))
        viewModel.uiState.await { it.target?.waypoints?.first() == hamburg }
        viewModel.standingAt(hamburg)
        viewModel.uiState.await { it.atStop != null }

        viewModel.continueDrive()
        // The planner has answered; what follows it has had its turn after another beat.
        withTimeout(5_000) { while (plannedSoc == null) delay(10) }
        delay(50)

        assertEquals(80.0, plannedSoc)
        assertNull(viewModel.event.value)
    }

    @Test
    fun `on from a picked charger the car's level needs no assumption`() = runBlocking {
        carLevel.value = EnergyState(64.0, SoCSourceKind.CAR_HARDWARE, 0L)
        val viewModel = drivingTwoStops()

        viewModel.chargedAtPicked()

        // The stored level, which a car that reports keeps current.
        assertEquals(60.0, plannedSoc)
        assertNull(viewModel.event.value)
    }

    @Test
    fun `a picked charger's arrival level comes from the level the car measures`() = runBlocking {
        vehicles.setVehicle(VehicleProfile("Testwagen", 77.0, 18.0, setOf(ConnectorType.CCS2)))
        carLevel.value = EnergyState(50.0, SoCSourceKind.CAR_HARDWARE, 0L)
        val viewModel = drivingTwoStops()

        viewModel.startTo(ChargeSite(id = "x", name = "Picked", operator = null, position = hamburg, connectors = emptyList()))
        viewModel.onDriveProgress(42.8)

        assertEquals(40.0, viewModel.uiState.await { it.target?.arrivals?.first()?.socPercent != null }.target?.arrivals?.first()?.socPercent)
    }

    @Test
    fun `a picked charger has no arrival level while the car measures none`() = runBlocking {
        vehicles.setVehicle(VehicleProfile("Testwagen", 77.0, 18.0, setOf(ConnectorType.CCS2)))
        vehicles.setManualSocPercent(50.0)
        val viewModel = drivingTwoStops()

        viewModel.startTo(ChargeSite(id = "x", name = "Picked", operator = null, position = hamburg, connectors = emptyList()))
        viewModel.onDriveProgress(42.8)

        assertNull(viewModel.uiState.await { it.target?.arrivals?.first()?.name == "Picked" }.target?.arrivals?.first()?.socPercent)
    }

    @Test
    fun `a picked charger without a trip is a drive of its own, over once left`() = runBlocking {
        val viewModel = viewModel()
        val picked = ChargeSite(id = "x", name = "Picked", operator = null, position = hamburg, connectors = emptyList())

        viewModel.startTo(picked)

        assertEquals(listOf(hamburg), viewModel.uiState.await { it.driving }.target?.waypoints)
        viewModel.standingAt(hamburg)
        viewModel.uiState.await { it.atStop != null }
        viewModel.continueDrive()

        assertFalse(viewModel.uiState.await { !it.driving }.driving)
    }

    @Test
    fun `without a committed trip there is nothing to navigate`() = runBlocking {
        assertNull(viewModel().uiState.await { true }.target)
    }

    @Test
    fun `every waypoint comes with when the driver gets there, with how much battery and how far along the route`() = runBlocking {
        commit(plan(stop("a", kassel, 300.0), stop("b", wuerzburg, 500.0)))

        val target = viewModel().uiState.await { it.target != null }.target!!

        assertEquals(
            listOf(
                NavigationArrival(stopIndex = 1, name = "a", place = null, minutesFromStart = 280.0, socPercent = 15.0, kmFromStart = 300.0),
                NavigationArrival(stopIndex = 2, name = "b", place = null, minutesFromStart = 480.0, socPercent = 15.0, kmFromStart = 500.0),
                NavigationArrival(stopIndex = null, name = "München", place = null, minutesFromStart = 510.0, socPercent = 30.0, kmFromStart = 776.0),
            ),
            target.arrivals,
        )
        assertEquals(1L, target.departedAtEpochMillis)
    }

    @Test
    fun `the committed trip is driven through its stops in order and ends at the destination`() = runBlocking {
        commit(plan(stop("a", kassel, 300.0), stop("b", wuerzburg, 500.0)))

        val target = viewModel().uiState.await { it.target != null }.target!!

        assertEquals(listOf(kassel, wuerzburg, muenchen.position), target.waypoints)
        assertEquals("München", target.destinationName)
    }

    @Test
    fun `a re-plan replaces the waypoints`() = runBlocking {
        commit(plan(stop("a", kassel, 300.0)))
        val viewModel = viewModel()
        viewModel.uiState.await { it.target?.waypoints?.size == 2 }

        trips.update { it.replanned(CommittedTrip(plan(stop("b", wuerzburg, 500.0)), startSocPercent = 40.0, committedAtEpochMillis = 2L)) }

        assertEquals(listOf(wuerzburg, muenchen.position), viewModel.uiState.await { it.target?.waypoints?.first() == wuerzburg }.target?.waypoints)
    }

    @Test
    fun `ending the trip ends the navigation`() = runBlocking {
        commit(plan())
        val viewModel = viewModel()
        viewModel.uiState.await { it.target != null }

        trips.update { it.ended() }

        assertNull(viewModel.uiState.await { it.target == null }.target)
    }

    @Test
    fun `a committed trip is not driven until the driver starts`() = runBlocking {
        commit(plan())
        val viewModel = viewModel()

        assertFalse(viewModel.uiState.await { it.target != null }.driving)

        viewModel.start()
        assertTrue(viewModel.uiState.await { it.driving }.driving)

        Unit
    }

    @Test
    fun `ending the drive ends the trip with it`() = runBlocking {
        val viewModel = drivingTwoStops()

        viewModel.end()

        assertNull(viewModel.uiState.await { !it.driving }.target)
        assertNull(trips.state.first { it.committed == null }.committed)
    }

    @Test
    fun `an ended trip comes back as it was, stops behind it included`() = runBlocking<Unit> {
        val viewModel = drivingTwoStops()
        viewModel.standingAt(kassel)
        viewModel.uiState.await { it.atStop != null }
        replanned = TripPlanResult.NoConnection
        viewModel.continueDrive()
        viewModel.uiState.await { it.atStop == null && it.target?.arrivals?.first()?.name == "b" }
        viewModel.end()
        viewModel.uiState.await { it.target == null }

        viewModel.undoEnd()

        val back = viewModel.uiState.await { it.driving }
        assertEquals("b", back.target!!.arrivals.first().name)
        assertNotNull(trips.state.value.committed)
    }

    @Test
    fun `dropping a picked charger leads back onto the trip, and undo back to the charger`() = runBlocking<Unit> {
        val viewModel = drivingTwoStops()
        val charger = ChargeSite(id = "x", name = "x", operator = null, position = LatLon(51.0, 9.0), connectors = emptyList())
        viewModel.startTo(charger)
        assertTrue(viewModel.uiState.await { it.target?.arrivals?.first()?.name == "x" }.chargerFirst)

        viewModel.dropCharger()

        val back = viewModel.uiState.await { !it.chargerFirst }
        assertTrue(back.driving)
        assertEquals("a", back.target!!.arrivals.first().name)
        assertNotNull(trips.state.value.committed)

        viewModel.undoEnd()
        assertEquals("x", viewModel.uiState.await { it.chargerFirst }.target!!.arrivals.first().name)
    }

    @Test
    fun `standing at the destination ends the trip and says so`() = runBlocking {
        commit(plan())
        val viewModel = viewModel()
        viewModel.start()
        viewModel.uiState.await { it.driving }

        viewModel.standingAt(muenchen.position)

        assertEquals(TripNavigationEvent.Arrived, viewModel.event.await { it != null })
        assertNull(trips.state.first { it.committed == null }.committed)
        assertFalse(viewModel.uiState.await { !it.driving }.driving)
    }

    @Test
    fun `navigating to the stop the trip heads for anyway just starts the trip`() = runBlocking {
        vehicles.setManualSocPercent(60.0)
        val first = stop("a", kassel, 300.0)
        commit(plan(first, stop("b", wuerzburg, 500.0)))
        val viewModel = viewModel()

        viewModel.startTo(first.site)

        val state = viewModel.uiState.await { it.driving }
        assertEquals(listOf(1, 2, null), state.target!!.arrivals.map { it.stopIndex })
        assertEquals(3, state.target.waypoints.size)
    }

    @Test
    fun `start without a trip drives nowhere`() = runBlocking {
        val viewModel = viewModel()

        viewModel.start()

        assertFalse(viewModel.uiState.await { true }.driving)
    }

    @Test
    fun `ending the trip ends the drive, and the next trip waits for its own start`() = runBlocking {
        commit(plan())
        val viewModel = viewModel()
        viewModel.start()
        viewModel.uiState.await { it.driving }

        trips.update { it.ended() }
        viewModel.uiState.await { it.target == null && !it.driving }
        commit(plan())

        assertFalse(viewModel.uiState.await { it.target != null }.driving)
    }

    private suspend fun <T> StateFlow<T>.await(matching: (T) -> Boolean): T =
        withTimeout(5_000) { first(matching) }
}
