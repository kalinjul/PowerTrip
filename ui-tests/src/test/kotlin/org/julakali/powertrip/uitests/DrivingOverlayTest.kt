package org.julakali.powertrip.uitests

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.julakali.powertrip.android.phone.DrivingOverlay
import org.julakali.powertrip.android.phone.EndDrive
import org.julakali.powertrip.android.phone.NavigationSessionState
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.active_route_end
import org.julakali.powertrip.shared.resources.nav_dismiss
import org.julakali.powertrip.shared.resources.nav_finding_route
import org.julakali.powertrip.shared.resources.nav_no_position
import org.julakali.powertrip.shared.resources.nav_no_route
import org.julakali.powertrip.shared.resources.nav_reroute_failed
import org.julakali.powertrip.shared.resources.nav_retry
import org.julakali.powertrip.shared.resources.nav_stops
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

    private fun stopsHandle() = compose.onNodeWithContentDescription(compose.string(Res.string.nav_stops))

    @Test
    fun `the tab at the edge asks for the stops`() {
        screen()
        stopsHandle().performClick()
        assertEquals(1, shownStops)
    }

    @Test
    fun `the pill under the map ends the drive`() {
        var ended = 0
        compose.setThemedContent { EndDrive(onEnd = { ended++ }) }
        compose.onNodeWithText(compose.string(Res.string.active_route_end)).performClick()
        assertEquals(1, ended)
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
