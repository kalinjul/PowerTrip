package org.julakali.powertrip.shared.ui

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.julakali.powertrip.shared.domain.ChargeSite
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

    private fun viewModel() = main.track(TripNavigationViewModel(trips))

    @Test
    fun `without a committed trip there is nothing to navigate`() = runBlocking {
        assertNull(viewModel().uiState.await { true }.target)
    }

    @Test
    fun `every waypoint comes with when the driver gets there and with how much battery`() = runBlocking {
        commit(plan(stop("a", kassel, 300.0), stop("b", wuerzburg, 500.0)))

        val target = viewModel().uiState.await { it.target != null }.target!!

        assertEquals(
            listOf(
                NavigationArrival(stopIndex = 1, name = "a", place = null, minutesFromStart = 280.0, socPercent = 15.0),
                NavigationArrival(stopIndex = 2, name = "b", place = null, minutesFromStart = 480.0, socPercent = 15.0),
                NavigationArrival(stopIndex = null, name = "München", place = null, minutesFromStart = 510.0, socPercent = 30.0),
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

        viewModel.stop()
        val stopped = viewModel.uiState.await { !it.driving }
        assertNotNull(stopped.target, "stopping the drive leaves the trip under way")
        Unit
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
