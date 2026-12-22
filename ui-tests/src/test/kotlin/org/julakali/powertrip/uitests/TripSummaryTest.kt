package org.julakali.powertrip.uitests

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.julakali.powertrip.android.phone.TripSummary
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.trip_replan
import org.julakali.powertrip.shared.resources.trip_summary_charging

@RunWith(RobolectricTestRunner::class)
class TripSummaryTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun summary(onReplan: () -> Unit = {}) = compose.setThemedContent { TripSummary(Fixtures.plan, onReplan) }

    @Test
    fun `the stop count and the charging total are shown`() {
        summary()
        val charging = compose.string(Res.string.trip_summary_charging, "1h 15m")
        compose.onNodeWithText("3 Stopps · $charging").assertIsDisplayed()
    }

    @Test
    fun `replan reopens the search`() {
        var replanned = false
        summary(onReplan = { replanned = true })
        compose.onNodeWithText(compose.string(Res.string.trip_replan)).performClick()
        assertTrue(replanned)
    }
}
