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
import org.julakali.powertrip.android.phone.DriveBar
import org.julakali.powertrip.android.phone.NavigationSessionState
import org.julakali.powertrip.android.phone.TripEnd
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.ui.NavigationArrival
import org.julakali.powertrip.shared.ui.StopReached

@Composable
private fun Screen(state: NavigationSessionState) {
    PreviewScaffold {
        Box(Modifier.width(400.dp).height(640.dp)) {
            DrivingOverlay(state, onRetry = {}, onShowStops = {}, canRecenter = true, canShowRoute = true, muted = false)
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

@Composable
private fun Bar(next: NavigationArrival, kmToNext: Double) {
    PreviewScaffold { DriveBar(next, arrivalTime = "10:47", onShowStops = {}, onEnd = {}, modifier = Modifier.width(400.dp), kmToNext = kmToNext) }
}

@PreviewTest
@Preview(name = "navigation-next-stop-light", locale = "de", showBackground = true)
@Preview(name = "navigation-next-stop-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationNextStopPreview() = Bar(NavigationArrival(stopIndex = 1, name = "EnBW", place = "Barsbüttel", minutesFromStart = 4.0, socPercent = 39.0, kmFromStart = 12.0), kmToNext = 3.4)

@PreviewTest
@Preview(name = "navigation-trip-end-light", locale = "de", showBackground = true)
@Preview(name = "navigation-trip-end-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationTripEndPreview() {
    PreviewScaffold {
        DriveBar(
            NavigationArrival(stopIndex = 2, name = "EnBW", place = "Bad Segeberg", minutesFromStart = 4.0, socPercent = 21.0, kmFromStart = 60.0),
            arrivalTime = "18:39",
            onShowStops = {},
            onEnd = {},
            modifier = Modifier.width(400.dp),
            tripEnd = TripEnd("Kopenhagen", arrivalTime = "23:20", kmLeft = 344),
            kmToNext = 47.0,
        )
    }
}

@PreviewTest
@Preview(name = "navigation-last-leg-light", locale = "de", showBackground = true)
@Preview(name = "navigation-last-leg-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationLastLegPreview() =
    Bar(NavigationArrival(stopIndex = null, name = "Heikendorf, Schleswig-Holstein, Deutschland", place = null, minutesFromStart = 94.0, socPercent = 41.0, kmFromStart = 90.0), kmToNext = 128.0)

@PreviewTest
@Preview(name = "navigation-stop-reached-light", locale = "de", showBackground = true)
@Preview(name = "navigation-stop-reached-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationStopReachedPreview() {
    PreviewScaffold {
        Box(Modifier.width(400.dp).height(640.dp)) {
            DrivingOverlay(
                NavigationSessionState.Idle,
                onRetry = {},
                onShowStops = {},
                atStop = StopReached("EnBW", "Barsbüttel", 54.0, 4.0, 0L, 1, LatLon(53.57, 10.19), 1L),
                chargingUntil = "14:52",
            )
        }
    }
}

@PreviewTest
@Preview(name = "navigation-charger-first-light", locale = "de", showBackground = true)
@Preview(name = "navigation-charger-first-dark", locale = "de", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NavigationChargerFirstPreview() {
    PreviewScaffold {
        DriveBar(
            NavigationArrival(stopIndex = null, name = "EnBW", place = "Glinde", minutesFromStart = null, socPercent = 48.0, kmFromStart = null),
            arrivalTime = "10:52",
            onShowStops = {},
            onEnd = {},
            modifier = Modifier.width(400.dp),
            tripEnd = TripEnd("Kiel", arrivalTime = null, kmLeft = null, afterPickedCharger = true),
            kmToNext = 3.4,
        )
    }
}
