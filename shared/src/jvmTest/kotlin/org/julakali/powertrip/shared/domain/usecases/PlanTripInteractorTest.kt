package org.julakali.powertrip.shared.domain.usecases

import org.julakali.powertrip.shared.FakeVehicleCatalog
import org.julakali.powertrip.shared.testPresets
import org.julakali.powertrip.shared.testDispatchers
import org.julakali.powertrip.shared.domain.Address
import org.julakali.powertrip.shared.domain.ChargeFilters
import org.julakali.powertrip.shared.domain.ConnectorType
import org.julakali.powertrip.shared.domain.Destination
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.NetworkPreferences
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.TripPlan
import org.julakali.powertrip.shared.domain.TripPlanResult
import org.julakali.powertrip.shared.domain.TripPlanning
import org.julakali.powertrip.shared.domain.TripRepository
import org.julakali.powertrip.shared.domain.UnreachableTrip
import org.julakali.powertrip.shared.domain.DEFAULT_ASSUMED_SOC_PERCENT
import org.julakali.powertrip.shared.domain.CommittedTrip
import org.julakali.powertrip.shared.domain.VehicleProfile
import org.julakali.powertrip.shared.settings.InMemoryPreferencesDataStore
import org.julakali.powertrip.shared.testVehicleRepository
import org.julakali.powertrip.shared.settings.DataStoreDestinationHistory
import org.julakali.powertrip.shared.settings.DataStorePreferencesRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class PlanTripTest {

    private val from = LatLon(49.45, 11.08)
    private val munich = Destination("München", LatLon(48.14, 11.58))
    private val vehicle = VehicleProfile("Testwagen", 77.0, 18.0, setOf(ConnectorType.CCS2))
    private val vehicles = testVehicleRepository()
    private val preferences = DataStorePreferencesRepository(InMemoryPreferencesDataStore())
    private val history = DataStoreDestinationHistory(InMemoryPreferencesDataStore())
    private val trips = TripRepository()

    private data class Call(
        val from: LatLon,
        val startSocPercent: Double,
        val arrivalSocPercent: Double,
        val allNetworks: Boolean = false,
        val networkKeys: Set<String> = emptySet(),
    )

    private val calls = mutableListOf<Call>()
    private var plannedWith: VehicleProfile? = null
    private var startAddress: Address? = null
    private var outcome: (Destination) -> TripPlanResult = { destination -> TripPlanResult.Planned(plan(destination)) }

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
            calls += Call(from, startSocPercent, arrivalSocPercent, allNetworks, networks.selectedKeys())
            plannedWith = vehicle
            return when (val result = outcome(destination)) {
                is TripPlanResult.Planned -> TripPlanResult.Planned(result.plan.copy(allNetworks = allNetworks))
                else -> result
            }
        }
    }

    private val planTrip = PlanTripInteractor(planner, vehicles, FakeVehicleCatalog(), preferences, { startAddress }, history, trips, testDispatchers)
    private val replanWithArrivalSoc =
        ReplanWithArrivalSocInteractor(UpdateArrivalSocInteractor(vehicles), trips, planTrip)
    private val commitTrip = CommitTripInteractor(trips) { 7L }
    private val replanCommitted =
        ReplanCommittedTripInteractor(planner, vehicles, FakeVehicleCatalog(), preferences, { startAddress }, trips, UpdateManualSocInteractor(vehicles), { 9L }, testDispatchers)

    private fun plan(destination: Destination) = TripPlan(
        route = Route(listOf(from, destination.position), distanceKm = 170.0, durationMinutes = 100.0),
        destination = destination,
        stops = emptyList(),
        driveMinutes = 100.0,
        chargeMinutes = 0.0,
        arrivalSocPercent = 40.0,
    )

    @Test
    fun `the trip follows stöbermodus as it is at each plan`() = runBlocking<Unit> {
        vehicles.setVehicle(vehicle)
        preferences.setNetworks(NetworkPreferences(onlyPreferred = false, preferredOperators = setOf("ionity")))
        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()
        commitTrip(CommitTripInteractor.Params(trips.state.value.planned!!, 60.0)).getOrThrow()

        preferences.setNetworks(NetworkPreferences(onlyPreferred = true, preferredOperators = setOf("ionity")))
        replanCommitted(ReplanCommittedTripInteractor.Params(from)).getOrThrow()

        assertEquals(listOf(emptySet(), setOf("ionity")), calls.map { it.networkKeys })
    }

    @Test
    fun `all networks stay asked for while the same destination is planned again`() = runBlocking<Unit> {
        vehicles.setVehicle(vehicle)
        planTrip(PlanTripInteractor.Params(from, munich, allNetworks = true)).getOrThrow()

        planTrip(PlanTripInteractor.Params(from, munich, startSocPercent = 40.0)).getOrThrow()

        assertEquals(listOf(true, true), calls.map { it.allNetworks })
    }

    @Test
    fun `a new destination is planned with the driver's networks again`() = runBlocking<Unit> {
        vehicles.setVehicle(vehicle)
        planTrip(PlanTripInteractor.Params(from, munich, allNetworks = true)).getOrThrow()

        planTrip(PlanTripInteractor.Params(from, Destination("Augsburg", LatLon(48.37, 10.90)))).getOrThrow()

        assertEquals(listOf(true, false), calls.map { it.allNetworks })
    }

    @Test
    fun `a committed trip planned with all networks is re-planned with all networks`() = runBlocking<Unit> {
        vehicles.setVehicle(vehicle)
        planTrip(PlanTripInteractor.Params(from, munich, allNetworks = true)).getOrThrow()
        commitTrip(CommitTripInteractor.Params(trips.state.value.planned!!, 60.0)).getOrThrow()

        replanCommitted(ReplanCommittedTripInteractor.Params(from)).getOrThrow()

        assertEquals(listOf(true, true), calls.map { it.allNetworks })
    }

    @Test
    fun `the plan carries the start's street and town`() = runBlocking<Unit> {
        vehicles.setVehicle(vehicle)
        startAddress = Address(street = "Feldstraße 66", postalCode = "20359", town = "Hamburg")

        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()

        assertEquals("Feldstraße 66, Hamburg", trips.state.value.planned?.startAddress)
    }

    @Test
    fun `a start without an address still plans`() = runBlocking<Unit> {
        vehicles.setVehicle(vehicle)

        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()

        assertNull(trips.state.value.planned!!.startAddress)
    }

    @Test
    fun `a re-planned committed trip carries its new start address`() = runBlocking<Unit> {
        vehicles.setVehicle(vehicle)
        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()
        commitTrip(CommitTripInteractor.Params(trips.state.value.planned!!, 60.0)).getOrThrow()
        startAddress = Address(street = "Autohof 2", town = "Kassel")

        replanCommitted(ReplanCommittedTripInteractor.Params(from)).getOrThrow()

        assertEquals("Autohof 2, Kassel", trips.state.value.committed?.plan?.startAddress)
    }

    @Test
    fun `a car from the catalog is planned with the catalog's curve`() = runBlocking<Unit> {
        val preset = testPresets.first()
        vehicles.setVehicle(preset.toProfile())

        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()

        assertEquals(preset.roadLoad, plannedWith?.roadLoad)
    }

    @Test
    fun `a hand-typed car is planned without a curve`() = runBlocking<Unit> {
        vehicles.setVehicle(vehicle)

        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()

        assertNull(plannedWith?.roadLoad)
    }

    @Test
    fun `without a vehicle nothing is planned`() = runBlocking {
        assertSame(TripPlanResult.NoVehicle, planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow())
        assertNull(trips.state.value.planned)
    }

    @Test
    fun `planning after the last car left closes whatever the sheet showed`() = runBlocking {
        vehicles.setVehicle(vehicle)
        outcome = { TripPlanResult.NoChargerInReach(afterKm = 0.0) }
        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()
        vehicles.setVehicle(null)

        assertSame(TripPlanResult.NoVehicle, planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow())

        assertNull(trips.state.value.planned)
        assertNull(trips.state.value.unreachable)
    }

    @Test
    fun `a plan becomes the planned trip and its destination the app-wide one`() = runBlocking {
        vehicles.setVehicle(vehicle)

        val result = planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()

        assertEquals((result as TripPlanResult.Planned).plan, trips.state.value.planned)
        assertEquals(munich, trips.state.value.destination)
        assertEquals(listOf(munich), history.recentDestinations.first())
    }

    @Test
    fun `no route drops the planned trip and keeps the new destination as unreachable`() = runBlocking {
        vehicles.setVehicle(vehicle)
        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()
        outcome = { TripPlanResult.NoRoute }
        val hamburg = Destination("Hamburg", LatLon(53.55, 9.99))

        planTrip(PlanTripInteractor.Params(from, hamburg)).getOrThrow()

        assertNull(trips.state.value.planned)
        assertEquals(hamburg, trips.state.value.destination)
        assertEquals(UnreachableTrip.NoRoute, trips.state.value.unreachable)
    }

    @Test
    fun `no charger in reach drops the planned trip and keeps its destination as unreachable`() = runBlocking {
        vehicles.setVehicle(vehicle)
        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()
        outcome = { TripPlanResult.NoChargerInReach(afterKm = 0.0) }

        planTrip(PlanTripInteractor.Params(from, munich, startSocPercent = 5.0)).getOrThrow()

        assertNull(trips.state.value.planned)
        assertEquals(munich, trips.state.value.destination)
        assertEquals(UnreachableTrip.NoCharger(afterKm = 0.0), trips.state.value.unreachable)
    }

    @Test
    fun `no connection keeps the destination as unreachable for that reason`() = runBlocking {
        vehicles.setVehicle(vehicle)
        outcome = { TripPlanResult.NoConnection }

        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()

        assertEquals(UnreachableTrip.NoConnection, trips.state.value.unreachable)
    }

    @Test
    fun `an unreachable trip re-plans with a new arrival charge and is planned again`() = runBlocking {
        vehicles.setVehicle(vehicle)
        outcome = { TripPlanResult.NoChargerInReach(afterKm = 0.0) }
        planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow()
        outcome = { destination -> TripPlanResult.Planned(plan(destination)) }

        val result = replanWithArrivalSoc(ReplanWithArrivalSocInteractor.Params(10.0, from)).getOrThrow()

        assertIs<TripPlanResult.Planned>(result)
        assertEquals(munich, trips.state.value.planned?.destination)
        assertNull(trips.state.value.unreachable)
    }

    @Test
    fun `the start charge is the given one - else the stored one - else the assumption`() = runBlocking {
        vehicles.setVehicle(vehicle)

        planTrip(PlanTripInteractor.Params(from, munich))
        vehicles.setManualSocPercent(55.0)
        planTrip(PlanTripInteractor.Params(from, munich))
        planTrip(PlanTripInteractor.Params(from, munich, startSocPercent = 30.0))

        assertEquals(listOf(DEFAULT_ASSUMED_SOC_PERCENT, 55.0, 30.0), calls.map { it.startSocPercent })
        assertEquals(55.0, vehicles.manualSocPercent.first(), "an explicit start charge is not persisted")
    }

    @Test
    fun `a new arrival charge re-plans the stored trip from where the driver is now`() = runBlocking {
        vehicles.setVehicle(vehicle)
        planTrip(PlanTripInteractor.Params(from, munich))
        val now = LatLon(49.0, 11.3)

        val result = replanWithArrivalSoc(ReplanWithArrivalSocInteractor.Params(25.0, now)).getOrThrow()

        assertIs<TripPlanResult.Planned>(result)
        assertEquals(Call(now, DEFAULT_ASSUMED_SOC_PERCENT, 25.0), calls.last())
        assertEquals(25.0, vehicles.arrivalSocPercent.first())
    }

    @Test
    fun `without a trip a new arrival charge is only stored`() = runBlocking {
        val result = replanWithArrivalSoc(ReplanWithArrivalSocInteractor.Params(25.0, from)).getOrThrow()

        assertNull(result)
        assertEquals(25.0, vehicles.arrivalSocPercent.first())
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `committing replaces the committed trip and clears the planned one`() = runBlocking {
        vehicles.setVehicle(vehicle)
        val planned = (planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow() as TripPlanResult.Planned).plan

        val trip = commitTrip(CommitTripInteractor.Params(planned, 60.0)).getOrThrow()

        assertEquals(CommittedTrip(planned, 60.0, 7L), trip)
        assertEquals(trip, trips.state.value.committed)
        assertNull(trips.state.value.planned)
    }

    @Test
    fun `re-planning the committed trip commits the new plan and leaves the planned one alone`() = runBlocking {
        vehicles.setVehicle(vehicle)
        val first = (planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow() as TripPlanResult.Planned).plan
        commitTrip(CommitTripInteractor.Params(first, 60.0)).getOrThrow()
        val kiel = Destination("Kiel", LatLon(54.32, 10.14))
        planTrip(PlanTripInteractor.Params(from, kiel)).getOrThrow()
        val now = LatLon(49.0, 11.3)

        val result = replanCommitted(ReplanCommittedTripInteractor.Params(now, socPercent = 45.0)).getOrThrow()

        assertIs<TripPlanResult.Planned>(result)
        assertEquals(Call(now, 45.0, vehicles.arrivalSocPercent.first()), calls.last())
        assertEquals(munich, trips.state.value.committed?.plan?.destination)
        assertEquals(45.0, trips.state.value.committed?.startSocPercent)
        assertEquals(45.0, vehicles.manualSocPercent.first())
        assertEquals(kiel, trips.state.value.planned?.destination)
    }

    @Test
    fun `a re-plan level that is not to be stored leaves the manual level alone`() = runBlocking {
        vehicles.setVehicle(vehicle)
        vehicles.setManualSocPercent(30.0)
        val first = (planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow() as TripPlanResult.Planned).plan
        commitTrip(CommitTripInteractor.Params(first, 60.0)).getOrThrow()

        val params = ReplanCommittedTripInteractor.Params(from, socPercent = 72.0, storeSoc = false)
        assertIs<TripPlanResult.Planned>(replanCommitted(params).getOrThrow())

        assertEquals(72.0, calls.last().startSocPercent)
        assertEquals(72.0, trips.state.value.committed?.startSocPercent)
        assertEquals(30.0, vehicles.manualSocPercent.first())
    }

    @Test
    fun `a failed re-plan keeps the committed trip`() = runBlocking {
        vehicles.setVehicle(vehicle)
        val first = (planTrip(PlanTripInteractor.Params(from, munich)).getOrThrow() as TripPlanResult.Planned).plan
        val committed = commitTrip(CommitTripInteractor.Params(first, 60.0)).getOrThrow()
        outcome = { TripPlanResult.NoRoute }

        val result = replanCommitted(ReplanCommittedTripInteractor.Params(from)).getOrThrow()

        assertSame(TripPlanResult.NoRoute, result)
        assertEquals(committed, trips.state.value.committed)
    }

    @Test
    fun `without a committed trip nothing is re-planned`() = runBlocking {
        vehicles.setVehicle(vehicle)

        assertNull(replanCommitted(ReplanCommittedTripInteractor.Params(from)).getOrThrow())
        assertEquals(emptyList(), calls)
    }
}
