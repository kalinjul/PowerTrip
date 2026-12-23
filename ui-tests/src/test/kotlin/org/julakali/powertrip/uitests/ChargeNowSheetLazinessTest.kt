package org.julakali.powertrip.uitests

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.dp
import org.julakali.powertrip.android.phone.ChargeNowSheetContent
import org.julakali.powertrip.android.phone.ChargeNowSheetScaffold
import org.julakali.powertrip.shared.domain.ChargeNowCandidate
import org.julakali.powertrip.shared.domain.ChargeNowResult
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.ui.ChargeNowSheetUiState
import org.julakali.powertrip.shared.ui.ChargeNowUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.cn_navigate
import org.julakali.powertrip.shared.resources.cn_subtitle_route
import org.julakali.powertrip.shared.resources.cn_more_route
import org.julakali.powertrip.shared.resources.cn_widened_route
import org.julakali.powertrip.shared.domain.RelaxedFilter
import org.julakali.powertrip.shared.resources.fmt_available_of
import org.julakali.powertrip.shared.domain.SiteAvailability
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class ChargeNowSheetLazinessTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun candidate(i: Int) = ChargeNowCandidate(
        site = Fixtures.site("s$i", "Ionity", LatLon(48.0 + i * 0.001, 11.0), "Ort $i"),
        distanceKm = i * 0.1,
        maxPowerKw = 300.0,
    )

    private fun result() = ChargeNowResult(
        candidates = (1..3).map(::candidate),
        relaxed = emptyList(),
        more = (4..308).map(::candidate),
    )

    private fun composedCards() = compose.onAllNodesWithContentDescription(
        compose.string(Res.string.cn_navigate, ""),
        substring = true,
    ).fetchSemanticsNodes().size

    @Test
    fun `a card says how many points are free, and the list says it follows the route`() {
        val result = ChargeNowResult(
            candidates = listOf(candidate(1).copy(availability = SiteAvailability.Live(free = 2, total = 4))),
            relaxed = emptyList(),
            more = listOf(candidate(2).copy(availability = SiteAvailability.Live(free = 0, total = 4))),
        )
        compose.setThemedContent {
            Box(Modifier.height(600.dp)) {
                ChargeNowSheetContent(ChargeNowUiState.Ready(result), selectedSiteId = null, onNavigate = {}, onOpen = {}, onClose = {}, alongRoute = true)
            }
        }
        compose.onNodeWithText(compose.string(Res.string.fmt_available_of, 2, 4)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.fmt_available_of, 0, 4)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.cn_subtitle_route)).assertIsDisplayed()
    }

    @Test
    fun `on a route with other networks let in, the list says why and stays one list`() {
        val result = ChargeNowResult(candidates = listOf(candidate(1)), relaxed = listOf(RelaxedFilter.NETWORKS), more = listOf(candidate(2)))
        compose.setThemedContent {
            Box(Modifier.height(600.dp)) {
                ChargeNowSheetContent(ChargeNowUiState.Ready(result), selectedSiteId = null, onNavigate = {}, onOpen = {}, onClose = {}, alongRoute = true)
            }
        }
        compose.onNodeWithText(compose.string(Res.string.cn_subtitle_route)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.cn_widened_route)).assertIsDisplayed()
        compose.onNodeWithText(compose.string(Res.string.cn_more_route)).assertDoesNotExist()
        assertTrue(composedCards() == 2)
    }

    @Test
    fun `inside the sheet over the map too`() {
        compose.setThemedContent {
            ChargeNowSheetScaffold(
                uiState = ChargeNowSheetUiState.Open(ChargeNowUiState.Ready(result())),
                onClose = {},
                onNavigate = {},
                onOpen = {},
                suspended = false,
            ) {}
        }
        compose.waitForIdle()
        val composed = composedCards()
        assertTrue("composed $composed cards in the sheet", composed < 30)
    }

    /** 305 "more" rows: a sheet half a screen tall must compose a screenful, not all of them. */
    @Test
    fun `a long tail composes only what fits`() {
        val result = ChargeNowResult(
            candidates = (1..3).map(::candidate),
            relaxed = emptyList(),
            more = (4..308).map(::candidate),
        )
        compose.setThemedContent {
            Box(Modifier.height(600.dp)) {
                ChargeNowSheetContent(
                    uiState = ChargeNowUiState.Ready(result),
                    selectedSiteId = null,
                    onNavigate = {},
                    onOpen = {},
                    onClose = {},
                )
            }
        }
        compose.waitForIdle()

        val composed = compose.onAllNodesWithContentDescription(
            compose.string(Res.string.cn_navigate, ""),
            substring = true,
        ).fetchSemanticsNodes().size
        assertTrue("composed $composed cards for a 600dp sheet", composed < 30)
    }
}
