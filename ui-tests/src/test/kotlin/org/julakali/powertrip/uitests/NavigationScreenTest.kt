package org.julakali.powertrip.uitests

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.julakali.powertrip.android.phone.NavigationScreen
import org.julakali.powertrip.android.phone.NavigationSessionState
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.common_back
import org.julakali.powertrip.shared.resources.nav_dismiss
import org.julakali.powertrip.shared.resources.nav_finding_route
import org.julakali.powertrip.shared.resources.nav_no_position
import org.julakali.powertrip.shared.resources.nav_no_route
import org.julakali.powertrip.shared.resources.nav_reroute_failed
import org.julakali.powertrip.shared.resources.nav_retry
import org.julakali.powertrip.shared.resources.nav_stops
import org.julakali.powertrip.shared.ui.NavigationTarget
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NavigationScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var retries = 0

    private fun screen(state: NavigationSessionState = NavigationSessionState.Navigating()) {
        compose.setThemedContent {
            NavigationScreen(
                target = NavigationTarget(listOf(LatLon(48.137, 11.575)), "München"),
                sessionState = state,
                onRetry = { retries++ },
                map = {},
                stops = { Text("the stops") },
            )
        }
    }

    private fun stopsHandle() = compose.onNodeWithContentDescription(compose.string(Res.string.nav_stops))

    @Test
    fun `navigation opens on the map, the stops out of sight`() {
        screen()
        stopsHandle().assertIsDisplayed()
        compose.onNodeWithText("the stops").assertIsNotDisplayed()
    }

    @Test
    fun `the tab at the edge brings the stops in, under the destination's name`() {
        screen()
        stopsHandle().performClick()
        compose.onNodeWithText("the stops").assertIsDisplayed()
        compose.onNodeWithText("München").assertIsDisplayed()
    }

    @Test
    fun `back on the stops returns to the map`() {
        screen()
        stopsHandle().performClick()
        compose.onNodeWithContentDescription(compose.string(Res.string.common_back)).performClick()
        stopsHandle().assertIsDisplayed()
        compose.onNodeWithText("the stops").assertIsNotDisplayed()
    }

    @Test
    fun `the system's back on the stops returns to the map too`() {
        screen()
        stopsHandle().performClick()
        compose.onNodeWithText("the stops").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        stopsHandle().assertIsDisplayed()
        compose.onNodeWithText("the stops").assertIsNotDisplayed()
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
