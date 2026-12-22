package org.julakali.powertrip.uitests

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import org.julakali.powertrip.android.phone.DrivingOverlay
import org.julakali.powertrip.android.phone.EndDrive
import org.julakali.powertrip.android.phone.NavigationSessionState

@Composable
private fun Screen(state: NavigationSessionState) {
    PreviewScaffold {
        Box(Modifier.width(400.dp).height(640.dp)) {
            DrivingOverlay(state, onRetry = {}, onShowStops = {})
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
@Preview(name = "navigation-reroute-failed-light", locale = "de", showBackground = true)
@Preview(name = "navigation-reroute-failed-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationRerouteFailedPreview() = Screen(NavigationSessionState.Navigating(routeOutdated = true))

@PreviewTest
@Preview(name = "navigation-rerouting-light", locale = "de", showBackground = true)
@Preview(name = "navigation-rerouting-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationReroutingPreview() = Screen(NavigationSessionState.Navigating(routeOutdated = true, rerouting = true))

@PreviewTest
@Preview(name = "navigation-end-light", locale = "de", showBackground = true)
@Preview(name = "navigation-end-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationEndPreview() = PreviewScaffold { EndDrive(onEnd = {}, modifier = Modifier.width(400.dp)) }
