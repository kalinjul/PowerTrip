package org.julakali.powertrip.uitests

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.geometry.Offset
import org.julakali.powertrip.android.phone.DrivingOverlay
import org.julakali.powertrip.android.phone.DriveBar
import org.julakali.powertrip.android.phone.NavigationSessionState
import org.julakali.powertrip.android.phone.TripEnd
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.home_pill_charge_now
import org.julakali.powertrip.shared.resources.nav_charge_until
import org.julakali.powertrip.shared.resources.nav_continue
import org.julakali.powertrip.shared.resources.nav_drop_charger
import org.julakali.powertrip.shared.resources.nav_stop_reached
import org.julakali.powertrip.shared.resources.nav_then_to
import org.julakali.powertrip.shared.ui.StopReached
import org.julakali.powertrip.shared.ui.NavigationArrival
import org.julakali.powertrip.shared.resources.active_route_end
import org.julakali.powertrip.shared.resources.nav_dismiss
import org.julakali.powertrip.shared.resources.nav_finding_route
import org.julakali.powertrip.shared.resources.nav_no_position
import org.julakali.powertrip.shared.resources.nav_no_route
import org.julakali.powertrip.shared.resources.nav_reroute_failed
import org.julakali.powertrip.shared.resources.nav_retry
import org.julakali.powertrip.shared.resources.map_my_location
import org.julakali.powertrip.shared.resources.nav_mute
import org.julakali.powertrip.shared.resources.nav_show_route
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DrivingOverlayTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var retries = 0

    private var shownStops = 0

    private fun screen(state: NavigationSessionState = NavigationSessionState.Navigating()) {
        compose.setThemedContent {
            Box(Modifier.fillMaxSize()) {
                DrivingOverlay(state, onRetry = { retries++ }, onShowStops = { shownStops++ })
            }
        }
    }

    @Test
    fun `a tap on the stop's card asks for the stops`() {
        compose.setThemedContent {
            Box(Modifier.fillMaxSize()) {
                DrivingOverlay(NavigationSessionState.Idle, onRetry = {}, onShowStops = { shownStops++ }, atStop = reached, chargingUntil = "14:52")
            }
        }
        compose.onNodeWithText("EnBW").performClick()
        assertEquals(1, shownStops)
    }

    @Test
    fun `a camera button that would change nothing is dimmed, not gone`() {
        var following by mutableStateOf(true)
        var recentered = 0
        compose.setThemedContent {
            Box(Modifier.fillMaxSize()) {
                DrivingOverlay(
                    NavigationSessionState.Navigating(),
                    onRetry = {},
                    onShowStops = {},
                    canRecenter = !following,
                    onRecenter = { recentered++ },
                    canShowRoute = true,
                    muted = false,
                )
            }
        }
        val recenter = compose.string(Res.string.map_my_location)
        compose.onNodeWithContentDescription(recenter).assertIsNotEnabled()
        compose.onNodeWithContentDescription(compose.string(Res.string.nav_show_route)).assertIsEnabled()
        compose.onNodeWithContentDescription(compose.string(Res.string.nav_mute)).assertIsEnabled()

        following = false
        compose.onNodeWithContentDescription(recenter).assertIsEnabled().performClick()
        assertEquals(1, recentered)
    }

    private val nextStop = NavigationArrival(stopIndex = 1, name = "EnBW", place = "Barsbüttel", minutesFromStart = 4.0, socPercent = 39.4, kmFromStart = 12.0)

    @Test
    fun `the bar under the map says which stop comes next, when, with how much battery and how far it is`() {
        compose.setThemedContent { DriveBar(nextStop, arrivalTime = "10:47", onShowStops = {}, onEnd = {}, kmToNext = 47.3) }
        compose.onNodeWithContentDescription("47 km").assertIsDisplayed()
        compose.onNodeWithText("EnBW").assertIsDisplayed()
        compose.onNodeWithText("Barsbüttel").assertIsDisplayed()
        compose.onNodeWithText("10:47").assertIsDisplayed()
        compose.onNodeWithText("39%").assertIsDisplayed()
    }

    @Test
    fun `the stop's name stays put while guidance still works out the km`() {
        var kmToNext by mutableStateOf<Double?>(47.3)
        compose.setThemedContent { DriveBar(nextStop, arrivalTime = "10:47", onShowStops = {}, onEnd = {}, kmToNext = kmToNext) }
        val withKm = compose.onNodeWithText("EnBW", useUnmergedTree = true).getUnclippedBoundsInRoot()
        kmToNext = null
        assertEquals(withKm, compose.onNodeWithText("EnBW", useUnmergedTree = true).getUnclippedBoundsInRoot())
    }

    @Test
    fun `the bar says where the trip ends, when, and how far that still is`() {
        compose.setThemedContent {
            DriveBar(nextStop, arrivalTime = "10:47", onShowStops = {}, onEnd = {}, tripEnd = TripEnd("Kiel", arrivalTime = "12:31", kmLeft = 87))
        }
        compose.onNodeWithText("Kiel").assertIsDisplayed()
        compose.onNodeWithText("12:31").assertIsDisplayed()
        compose.onNodeWithText("87 km").assertIsDisplayed()
    }

    @Test
    fun `the bar's button ends the drive and the bar itself opens the stops`() {
        var ended = 0
        var opened = 0
        compose.setThemedContent { DriveBar(nextStop, arrivalTime = "10:47", onShowStops = { opened++ }, onEnd = { ended++ }) }
        compose.onNodeWithContentDescription(compose.string(Res.string.active_route_end)).performClick()
        assertEquals(1 to 0, ended to opened)
        compose.onNodeWithText("EnBW").performClick()
        assertEquals(1 to 1, ended to opened)
    }

    @Test
    fun `a tap just above the bar's button still ends the drive`() {
        var ended = 0
        var opened = 0
        compose.setThemedContent { DriveBar(nextStop, arrivalTime = "10:47", onShowStops = { opened++ }, onEnd = { ended++ }) }
        val button = compose.onNodeWithContentDescription(compose.string(Res.string.active_route_end)).fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithText("EnBW").fetchSemanticsNode().boundsInRoot
        compose.onRoot().performTouchInput { click(Offset(button.center.x, bar.top + 2f)) }
        compose.onRoot().performTouchInput { click(Offset(bar.right - 2f, bar.center.y)) }
        assertEquals(2 to 0, ended to opened)
    }

    private val reached = StopReached(
        name = "EnBW",
        place = "Barsbüttel",
        chargeToPercent = 54.2,
        chargeMinutes = 4.0,
        arrivedAtEpochMillis = 0L,
        stopIndex = 1,
        position = LatLon(53.57, 10.19),
        planCommittedAt = 1L,
    )

    @Test
    fun `a picked charger's bar says how far the charger is, and shows the trip waiting behind it`() {
        compose.setThemedContent {
            DriveBar(
                NavigationArrival(null, "EnBW", "Glinde", null, null, null),
                arrivalTime = null,
                onShowStops = {},
                onEnd = {},
                endLabel = Res.string.nav_drop_charger,
                tripEnd = TripEnd("Kiel", arrivalTime = null, kmLeft = null, afterPickedCharger = true),
                kmToNext = 3.0,
            )
        }
        compose.onNodeWithText(compose.string(Res.string.nav_then_to, "Kiel")).assertIsDisplayed()
        compose.onNodeWithContentDescription("3 km").assertIsDisplayed()
        compose.onNodeWithContentDescription(compose.string(Res.string.nav_drop_charger)).assertIsDisplayed()
    }

    @Test
    fun `resting at a stop says what to charge and until when, and goes on at a tap`() {
        var continued = 0
        compose.setThemedContent {
            Box(Modifier.fillMaxSize()) {
                DrivingOverlay(NavigationSessionState.Idle, onRetry = {}, onShowStops = {}, atStop = reached, chargingUntil = "14:52", onContinue = { continued++ })
            }
        }
        compose.onNodeWithText(compose.string(Res.string.nav_stop_reached)).assertIsDisplayed()
        compose.onNodeWithText("EnBW").assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.nav_charge_until, 54, "14:52")).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.nav_continue)).performClick()
        assertEquals(1, continued)
    }

    @Test
    fun `a charger picked on the way has no plan to quote, only the way on`() {
        compose.setThemedContent {
            Box(Modifier.fillMaxSize()) {
                DrivingOverlay(
                    NavigationSessionState.Idle,
                    onRetry = {},
                    onShowStops = {},
                    atStop = reached.copy(chargeToPercent = null, chargeMinutes = null, stopIndex = null),
                )
            }
        }
        compose.onNodeWithText(compose.string(Res.string.nav_stop_reached)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.nav_continue)).assertIsDisplayed()
    }

    @Test
    fun `charge now is one tap away while guidance runs`() {
        var asked = 0
        compose.setThemedContent {
            Box(Modifier.fillMaxSize()) {
                DrivingOverlay(NavigationSessionState.Navigating(), onRetry = {}, onShowStops = {}, onChargeNow = { asked++ })
            }
        }
        compose.onNodeWithContentDescription(compose.string(Res.string.home_pill_charge_now)).performClick()
        assertEquals(1, asked)
    }

    @Test
    fun `while the route is on its way the map says so`() {
        screen(NavigationSessionState.FindingRoute)
        compose.onNodeWithText(compose.string(Res.string.nav_finding_route)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.nav_retry)).assertDoesNotExist()
    }

    @Test
    fun `no route offers another try`() {
        screen(NavigationSessionState.NoRoute)
        compose.onNodeWithText(compose.string(Res.string.nav_no_route)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.nav_retry)).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `without a position the driver is told why nothing starts`() {
        screen(NavigationSessionState.NoPosition)
        compose.onNodeWithText(compose.string(Res.string.nav_no_position)).assertIsDisplayed()
    }

    @Test
    fun `waiting for a position needs no button, it goes on by itself`() {
        screen(NavigationSessionState.NoPosition)
        compose.onNodeWithText(compose.string(Res.string.nav_retry)).assertDoesNotExist()
    }

    @Test
    fun `a re-plan whose route didn't come says the old one is still followed`() {
        screen(NavigationSessionState.Navigating(routeOutdated = true))
        compose.onNodeWithText(compose.string(Res.string.nav_reroute_failed)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.nav_retry)).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `the outdated-route bar can be sent away`() {
        screen(NavigationSessionState.Navigating(routeOutdated = true))
        compose.onNodeWithContentDescription(compose.string(Res.string.nav_dismiss)).performClick()
        compose.onNodeWithText(compose.string(Res.string.nav_reroute_failed)).assertDoesNotExist()
    }

    @Test
    fun `while another try for the new route runs there is nothing to tap twice`() {
        screen(NavigationSessionState.Navigating(routeOutdated = true, rerouting = true))
        compose.onNodeWithText(compose.string(Res.string.nav_reroute_failed)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.nav_retry)).assertDoesNotExist()
    }

    @Test
    fun `once navigating nothing covers the map`() {
        screen(NavigationSessionState.Navigating())
        compose.onNodeWithText(compose.string(Res.string.nav_finding_route)).assertDoesNotExist()
        compose.onNodeWithText(compose.string(Res.string.nav_retry)).assertDoesNotExist()
    }
}
