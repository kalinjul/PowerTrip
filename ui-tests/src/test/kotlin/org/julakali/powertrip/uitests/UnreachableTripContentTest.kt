package org.julakali.powertrip.uitests

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.julakali.powertrip.android.phone.SocEditing
import org.julakali.powertrip.android.phone.UnreachableTripContent
import org.julakali.powertrip.shared.domain.Destination
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.UnreachableTrip
import org.julakali.powertrip.shared.ui.TripUiState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.plan_failed_no_charger
import org.julakali.powertrip.shared.resources.plan_failed_no_charger_at_start
import org.julakali.powertrip.shared.resources.plan_failed_no_charger_own_networks
import org.julakali.powertrip.shared.resources.plan_with_all_networks
import org.julakali.powertrip.shared.resources.plan_failed_no_connection
import org.julakali.powertrip.shared.resources.plan_failed_no_route
import org.julakali.powertrip.shared.resources.garage_percent
import org.julakali.powertrip.shared.resources.trip_send_maps

/** No plan came out: the sheet says why and keeps both levels a tap away. */
@RunWith(RobolectricTestRunner::class)
class UnreachableTripContentTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var editStart = false
    private var editArrival = false
    private var editPlace = false
    private var allNetworks = false

    private fun content(
        why: UnreachableTrip = UnreachableTrip.NoCharger(afterKm = 0.0),
        start: Destination? = null,
    ) = compose.setThemedContent {
        UnreachableTripContent(
            trip = TripUiState.Unreachable(Fixtures.plan.destination, why = why, startSocPercent = 5.0, start = start),
            onEditStart = { editPlace = true },
            onPlanWithAllNetworks = { allNetworks = true },
            socEditing = SocEditing(
                socInput = null,
                arrivalSocInput = null,
                askedForReplan = false,
                onEditStartSoc = { editStart = true },
                onSocInputChange = {},
                onSocConfirm = {},
                onSocDismiss = {},
                onEditArrivalSoc = { editArrival = true },
                onArrivalSocInputChange = {},
                onArrivalSocConfirm = {},
                onArrivalSocDismiss = {},
            ),
        )
    }

    @Test
    fun `the start level, the reason and the destination show, and nothing to send`() {
        content()

        compose.onNodeWithText(compose.string(Res.string.garage_percent, 5)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.plan_failed_no_charger_at_start)).assertIsDisplayed()
        compose.onNodeWithText(Fixtures.plan.destination.name).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.trip_send_maps)).assertDoesNotExist()
    }

    @Test
    fun `a different start is a tap away`() {
        content(start = Destination("Hotel Adlon", LatLon(52.516, 13.380)))

        compose.onNodeWithText("Hotel Adlon").performClick()
        assertTrue(editPlace)
        assertFalse(editStart)
    }

    @Test
    fun `stuck further along, the reason says where`() {
        content(UnreachableTrip.NoCharger(afterKm = 120.0))

        compose.onNodeWithText(compose.string(Res.string.plan_failed_no_charger, 120)).assertIsDisplayed()
    }

    @Test
    fun `a gap in the driver's networks says so and plans with all of them on a tap`() {
        content(UnreachableTrip.NoCharger(afterKm = 120.0, ownNetworksOnly = true))

        compose.onNodeWithText(compose.string(Res.string.plan_failed_no_charger_own_networks, 120)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.plan_with_all_networks)).performClick()
        assertTrue(allNetworks)
    }

    @Test
    fun `a gap no network closes offers no other networks`() {
        content(UnreachableTrip.NoCharger(afterKm = 120.0))

        compose.onNodeWithText(compose.string(Res.string.plan_with_all_networks)).assertDoesNotExist()
    }

    @Test
    fun `without a route the reason says so`() {
        content(UnreachableTrip.NoRoute)

        compose.onNodeWithText(compose.string(Res.string.plan_failed_no_route)).assertIsDisplayed()
    }

    @Test
    fun `without the server the reason says so`() {
        content(UnreachableTrip.NoConnection)

        compose.onNodeWithText(compose.string(Res.string.plan_failed_no_connection)).assertIsDisplayed()
    }

    @Test
    fun `start and destination open their level editors`() {
        content()

        compose.onNodeWithText(compose.string(Res.string.garage_percent, 5)).performClick()
        compose.onNodeWithText(Fixtures.plan.destination.name).performClick()

        assertTrue(editStart)
        assertTrue(editArrival)
    }
}
