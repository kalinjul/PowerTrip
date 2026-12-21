package org.julakali.powertrip.uitests

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import org.julakali.powertrip.android.phone.ActiveRouteScreen
import org.julakali.powertrip.android.phone.MAP_PAGE
import org.julakali.powertrip.android.phone.NavigationScreen
import org.julakali.powertrip.android.phone.NavigationSessionState
import org.julakali.powertrip.android.phone.STOPS_PAGE
import org.julakali.powertrip.shared.domain.CommittedTrip
import org.julakali.powertrip.shared.domain.SectionSelection
import org.julakali.powertrip.shared.ui.NavigationTarget

@Composable
private fun Screen(state: NavigationSessionState, page: Int = MAP_PAGE) {
    PreviewScaffold {
        Box(Modifier.width(400.dp).height(640.dp)) {
            NavigationScreen(
                target = NavigationTarget(SamplePlan.stops.map { it.site.position } + SamplePlan.destination.position, SamplePlan.destination.name),
                sessionState = state,
                onRetry = {},
                map = {},
                stops = { modifier ->
                    ActiveRouteScreen(
                        trip = CommittedTrip(SamplePlan, startSocPercent = 80.0, committedAtEpochMillis = FixedCommitMillis),
                        selection = SectionSelection(),
                        planning = false,
                        onToggleSelecting = {},
                        onPickPoint = {},
                        onSectionSent = {},
                        onOpenStop = {},
                        onSendToMaps = {},
                        onReplan = {},
                        onEnd = {},
                        modifier = modifier,
                    )
                },
                pagerState = rememberPagerState(initialPage = page) { 2 },
            )
        }
    }
}

@PreviewTest
@Preview(name = "navigation-map-light", locale = "de", showBackground = true)
@Preview(name = "navigation-map-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationMapPreview() = Screen(NavigationSessionState.Navigating())

@PreviewTest
@Preview(name = "navigation-finding-route-light", locale = "de", showBackground = true)
@Preview(name = "navigation-finding-route-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationFindingRoutePreview() = Screen(NavigationSessionState.FindingRoute)

@PreviewTest
@Preview(name = "navigation-no-route-light", locale = "de", showBackground = true)
@Preview(name = "navigation-no-route-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationNoRoutePreview() = Screen(NavigationSessionState.NoRoute)

@PreviewTest
@Preview(name = "navigation-stops-light", locale = "de", showBackground = true)
@Preview(name = "navigation-stops-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationStopsPreview() = Screen(NavigationSessionState.Navigating(), page = STOPS_PAGE)

@PreviewTest
@Preview(name = "navigation-reroute-failed-light", locale = "de", showBackground = true)
@Preview(name = "navigation-reroute-failed-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationRerouteFailedPreview() = Screen(NavigationSessionState.Navigating(routeOutdated = true))

@PreviewTest
@Preview(name = "navigation-rerouting-light", locale = "de", showBackground = true)
@Preview(name = "navigation-rerouting-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationReroutingPreview() = Screen(NavigationSessionState.Navigating(routeOutdated = true, rerouting = true))
