package org.julakali.powertrip.android.car

import android.app.Application
import androidx.car.app.CarContext
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.CarColor
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.testing.ScreenController
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.sync.Mutex
import org.julakali.powertrip.android.car.CarTestGraph.Companion.click
import org.julakali.powertrip.android.car.CarTestGraph.Companion.distanceOf
import org.julakali.powertrip.android.car.CarTestGraph.Companion.munich
import org.julakali.powertrip.android.car.CarTestGraph.Companion.plan
import org.julakali.powertrip.android.car.CarTestGraph.Companion.settle
import org.julakali.powertrip.shared.ChargeStopFormatter
import org.julakali.powertrip.shared.domain.EnergyState
import org.julakali.powertrip.shared.domain.SoCSourceKind
import org.julakali.powertrip.shared.domain.TripPlanResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.car_route_charge
import org.julakali.powertrip.shared.resources.car_route_direct
import org.julakali.powertrip.shared.resources.car_route_no_charger
import org.julakali.powertrip.shared.resources.car_route_no_route
import org.julakali.powertrip.shared.resources.car_route_no_vehicle
import org.julakali.powertrip.shared.resources.car_route_send_all
import org.julakali.powertrip.shared.resources.car_route_stop_missing
import org.julakali.powertrip.shared.resources.car_route_no_charger_own_networks
import org.julakali.powertrip.shared.resources.plan_all_networks_action
import org.julakali.powertrip.shared.resources.car_route_send_all_hint
import org.julakali.powertrip.shared.resources.car_soc_percent
import org.julakali.powertrip.shared.Texts
import org.jetbrains.compose.resources.StringResource

/**
 * The route screen on the production graph with the planner, the location
 * and the settings faked. Every dispatcher is unconfined, so a plan is on
 * the screen once the main looper has drained.
 */
@RunWith(RobolectricTestRunner::class)
// The real Application starts the production Koin graph; this test brings its own.
@Config(application = Application::class)
class CarRouteScreenTest {

    private var graph: CarTestGraph? = null

    private fun graph(energy: EnergyState? = null): CarTestGraph = CarTestGraph(energy = energy).also { graph = it }

    @After
    fun stopGraph() {
        graph?.close()
    }

    private fun string(resource: StringResource, vararg args: Any) = Texts.string(resource, *args)

    private fun message(template: Template): String = (template as MessageTemplate).message.toString()

    /** The screen's template once the plan the fake returns has landed. */
    private fun CarTestGraph.templateFor(result: TripPlanResult): Template {
        planner.result = result
        val screen = CarRouteScreen(carContext, session, munich, permissions = permissions)
        settle()
        return screen.onGetTemplate()
    }

    @Test
    fun `without a vehicle the screen says so`() {
        val graph = graph()
        assertEquals(string(Res.string.car_route_no_vehicle), message(graph.templateFor(TripPlanResult.NoRoute)))
    }

    @Test
    fun `no route is a message`() {
        val graph = graph()
        graph.withVehicle()

        assertEquals(string(Res.string.car_route_no_route), message(graph.templateFor(TripPlanResult.NoRoute)))
    }

    @Test
    fun `no charger in reach names the distance`() {
        val graph = graph()
        graph.withVehicle()

        val template = graph.templateFor(TripPlanResult.NoChargerInReach(afterKm = 312.4))

        assertEquals(string(Res.string.car_route_no_charger, ChargeStopFormatter.distanceLabel(312.4)), message(template))
    }

    @Test
    fun `a gap in the driver's networks says so and plans with all of them on a tap`() {
        val graph = graph()
        graph.withVehicle()

        val template = graph.templateFor(TripPlanResult.NoChargerInReach(afterKm = 312.4, ownNetworksOnly = true)) as MessageTemplate

        assertEquals(string(Res.string.car_route_no_charger_own_networks, ChargeStopFormatter.distanceLabel(312.4)), message(template))
        val allNetworks = template.actions.single { it.title.toString() == string(Res.string.plan_all_networks_action) }
        click(allNetworks)
        assertEquals(listOf(false, true), graph.planner.allNetworks)
    }

    @Test
    fun `a plan without stops is the direct message`() {
        val graph = graph()
        graph.withVehicle()

        assertEquals(string(Res.string.car_route_direct), message(graph.templateFor(TripPlanResult.Planned(plan(stops = 0)))))
    }

    @Test
    fun `every stop is a numbered brand-coloured marker, the whole-route send takes the last slot`() {
        val graph = graph()
        graph.withVehicle()
        val limit = graph.carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST)
        val plan = plan(stops = limit + 3)

        val template = graph.templateFor(TripPlanResult.Planned(plan)) as PlaceListMapTemplate

        val rows = template.itemList!!.items.map { it as Row }
        assertEquals(limit, rows.size)
        assertEquals(string(Res.string.car_route_send_all), rows.last().title.toString())
        assertEquals(string(Res.string.car_route_send_all_hint), rows.last().texts.single().toString())
        assertNull(rows.last().metadata?.place)
        val stops = rows.dropLast(1)
        stops.forEach { assertNotNull(distanceOf(it.texts.single())) }
        val markers = stops.map { it.metadata!!.place!!.marker!! }
        assertEquals((1 until limit).map(Int::toString), markers.map { it.label.toString() })
        assertEquals(CarColor.PRIMARY, markers.first().color)
        assertEquals(2, template.actionStrip!!.actions.size)
        assertTrue(template.isCurrentLocationEnabled)
        assertEquals(munich.position.lat, template.anchor!!.location!!.latitude, 1e-9)
        assertTrue(template.isLoading.not())
    }

    @Test
    fun `a stop row is the operator over the leg to it and the level it charges to`() {
        val graph = graph()
        graph.withVehicle()

        val template = graph.templateFor(TripPlanResult.Planned(plan(stops = 3))) as PlaceListMapTemplate

        val rows = template.itemList!!.items.map { it as Row }
        // The fixture puts the stops 100 km apart along the route.
        assertEquals(listOf(100.0, 100.0, 100.0), rows.take(3).map { distanceOf(it.texts.single()) })
        assertEquals("Operator 1", rows.first().title.toString())
        assertTrue(rows.first().texts.single().toString().endsWith(", ${string(Res.string.car_route_charge, 80)}"))
    }

    @Test
    fun `starting navigation commits the plan, hands the first stop to the host and returns to the grid`() {
        val graph = graph()
        graph.withVehicle()
        val plan = plan(stops = 2)
        graph.planner.result = TripPlanResult.Planned(plan)
        // The grid is the root; the route sits on top of it, as after a destination search.
        graph.screens.push(CarHomeScreen(graph.carContext, graph.feature, graph.session, graph.permissions))
        val screen = CarRouteScreen(graph.carContext, graph.session, munich, permissions = graph.permissions)
        graph.screens.push(screen)
        // The test manager pops only screens that have a lifecycle, as the host's does.
        ScreenController(screen).moveToState(Lifecycle.State.STARTED)
        settle()
        val template = screen.onGetTemplate() as PlaceListMapTemplate
        assertNull(graph.trips.state.value.committed)

        click(template.actionStrip!!.actions.first())

        assertEquals(plan, graph.trips.state.value.committed!!.plan)
        val intent = graph.carContext.startCarAppIntents.single()
        assertEquals(CarContext.ACTION_NAVIGATE, intent.action)
        assertTrue(intent.data.toString().contains("Lader%201"))
        assertTrue(graph.screens.screensRemoved.contains(screen))
    }

    @Test
    fun `tapping a stop opens its detail`() {
        val graph = graph()
        graph.withVehicle()
        val template = graph.templateFor(TripPlanResult.Planned(plan(stops = 1))) as PlaceListMapTemplate

        click(template.itemList!!.items.first() as Row)

        assertTrue(graph.screens.screensPushed.last() is CarSiteDetailScreen)
    }

    @Test
    fun `navigating to a single stop from its detail commits the plan and returns to the grid`() {
        val graph = graph()
        graph.withVehicle()
        val plan = plan(stops = 2)
        graph.planner.result = TripPlanResult.Planned(plan)
        graph.screens.push(CarHomeScreen(graph.carContext, graph.feature, graph.session, graph.permissions))
        val screen = CarRouteScreen(graph.carContext, graph.session, munich, permissions = graph.permissions)
        graph.screens.push(screen)
        // The test manager pops only screens that have a lifecycle, as the host's does.
        ScreenController(screen).moveToState(Lifecycle.State.STARTED)
        settle()
        click((screen.onGetTemplate() as PlaceListMapTemplate).itemList!!.items[1] as Row)
        val detail = graph.screens.screensPushed.last()
        ScreenController(detail).moveToState(Lifecycle.State.STARTED)

        click((detail.onGetTemplate() as PaneTemplate).pane.actions.first())

        assertEquals(plan, graph.trips.state.value.committed!!.plan)
        assertTrue(graph.carContext.startCarAppIntents.single().data.toString().contains("Lader%202"))
        assertTrue(graph.screens.screensRemoved.contains(screen))
    }

    @Test
    fun `neu planen without a car reading asks for the level, and the pick re-plans with it`() {
        val graph = graph()
        graph.withVehicle()
        graph.planner.result = TripPlanResult.Planned(plan(stops = 1))
        graph.withCommittedTrip(plan(stops = 1))
        val screen = CarRouteScreen(graph.carContext, graph.session, munich, activeRoute = true, permissions = graph.permissions)
        settle()
        val replan = (screen.onGetTemplate() as PlaceListMapTemplate).actionStrip!!.actions.last()

        click(replan)

        val picker = graph.screens.screensPushed.last()
        assertTrue(picker is CarSoCScreen)
        assertTrue(graph.planner.startLevels.isEmpty())

        val step = (picker.onGetTemplate() as androidx.car.app.model.ListTemplate).singleList!!.items.map { it as Row }
            .first { it.title.toString() == string(Res.string.car_soc_percent, 90) }
        click(step)

        assertEquals(listOf(90.0), graph.planner.startLevels)
    }

    @Test
    fun `a missing stop is named in the first row, and tapping it re-plans`() {
        val graph = graph(energy = EnergyState(42.0, SoCSourceKind.CAR_HARDWARE, 0L))
        graph.withVehicle()
        graph.planner.result = TripPlanResult.Planned(plan(stops = 1))
        val stale = plan(stops = 2).let { plan -> plan.copy(stops = plan.stops.map { it.copy(siteMissing = true) }) }
        graph.withCommittedTrip(stale)
        val screen = CarRouteScreen(graph.carContext, graph.session, munich, activeRoute = true, permissions = graph.permissions)
        settle()

        val rows = (screen.onGetTemplate() as PlaceListMapTemplate).itemList!!.items.map { it as Row }
        assertEquals(string(Res.string.car_route_stop_missing), rows.first().title.toString())
        assertEquals(4, rows.size)

        click(rows.first())
        settle()

        assertEquals(listOf(42.0), graph.planner.startLevels)
        assertEquals(false, graph.trips.state.value.committed!!.plan.needsReplan)
    }

    @Test
    fun `neu planen with the car's reading re-plans right away`() {
        val graph = graph(energy = EnergyState(42.0, SoCSourceKind.CAR_HARDWARE, 0L))
        graph.withVehicle()
        graph.planner.result = TripPlanResult.Planned(plan(stops = 1))
        graph.withCommittedTrip(plan(stops = 1))
        val screen = CarRouteScreen(graph.carContext, graph.session, munich, activeRoute = true, permissions = graph.permissions)
        settle()
        val replan = (screen.onGetTemplate() as PlaceListMapTemplate).actionStrip!!.actions.last()

        click(replan)

        assertEquals(listOf(42.0), graph.planner.startLevels)
        assertTrue(graph.screens.screensPushed.none { it is CarSoCScreen })
    }

    @Test
    fun `while planning the map is loading`() {
        val graph = graph()
        graph.withVehicle()
        graph.planner.result = TripPlanResult.NoRoute
        graph.planner.gate = Mutex(locked = true)
        val screen = CarRouteScreen(graph.carContext, graph.session, munich, permissions = graph.permissions)
        settle()

        assertTrue((screen.onGetTemplate() as PlaceListMapTemplate).isLoading)
        assertNotNull((screen.onGetTemplate() as PlaceListMapTemplate).headerAction)

        graph.planner.gate!!.unlock()
        settle()
        assertEquals(string(Res.string.car_route_no_route), message(screen.onGetTemplate()))
    }
}
