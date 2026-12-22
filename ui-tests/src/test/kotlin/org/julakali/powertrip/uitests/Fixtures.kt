package org.julakali.powertrip.uitests

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import org.julakali.powertrip.android.phone.LocalMapRendering
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.julakali.powertrip.android.phone.LocalNow
import org.julakali.powertrip.android.phone.theme.PowerTripTheme
import org.julakali.powertrip.shared.domain.Address
import org.julakali.powertrip.shared.domain.ChargeSite
import org.julakali.powertrip.shared.domain.ChargeStop
import org.julakali.powertrip.shared.domain.Connector
import org.julakali.powertrip.shared.domain.ConnectorType
import org.julakali.powertrip.shared.domain.Destination
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.PlannedStop
import org.julakali.powertrip.shared.domain.Reachability
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.TripPlan
import org.julakali.powertrip.shared.ui.SearchRow
import java.time.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.julakali.powertrip.shared.Texts
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher

/** Hamburg → München with three stops; the numbers are round so the rows read predictably. */
object Fixtures {
    val hamburg = LatLon(53.5511, 9.9937)
    val muenchen = LatLon(48.1351, 11.5820)

    /** The clock every trip row reads in tests. */
    val now: LocalTime = LocalTime.of(14, 30)

    val destination = Destination("München", muenchen, "Marienplatz 1, 80331 München")

    fun site(id: String, operator: String, position: LatLon, town: String) = ChargeSite(
        id = id,
        name = "$operator $town",
        operator = operator,
        position = position,
        connectors = listOf(Connector(ConnectorType.CCS2, 300.0, 4)),
        address = Address(street = "Autobahnstraße 1", postalCode = "12345", town = town),
        sources = setOf("ocm"),
    )

    val stopHannover = PlannedStop(
        site = site("ocm:1", "Ionity", LatLon(52.3759, 9.7320), "Hannover"),
        kmFromStart = 150.0,
        arrivalSocPercent = 10.0,
        departureSocPercent = 80.0,
        chargeKwh = 50.0,
        chargeMinutes = 30.0,
        etaMinutesFromStart = 120.0,
        maxPowerKw = 300.0,
    )
    val stopKassel = PlannedStop(
        site = site("ocm:2", "EnBW", LatLon(51.3127, 9.4797), "Kassel"),
        kmFromStart = 320.0,
        arrivalSocPercent = 15.0,
        departureSocPercent = 80.0,
        chargeKwh = 45.0,
        chargeMinutes = 25.0,
        etaMinutesFromStart = 270.0,
        maxPowerKw = 150.0,
    )
    val stopNuernberg = PlannedStop(
        site = site("ocm:3", "Aral pulse", LatLon(49.4521, 11.0767), "Nürnberg"),
        kmFromStart = 620.0,
        arrivalSocPercent = 12.0,
        departureSocPercent = 60.0,
        chargeKwh = 35.0,
        chargeMinutes = 20.0,
        etaMinutesFromStart = 480.0,
        maxPowerKw = 350.0,
    )

    val plan = TripPlan(
        route = Route(
            points = listOf(hamburg, stopHannover.site.position, stopKassel.site.position, stopNuernberg.site.position, muenchen),
            distanceKm = 790.0,
            durationMinutes = 465.0,
        ),
        destination = destination,
        stops = listOf(stopHannover, stopKassel, stopNuernberg),
        driveMinutes = 465.0,
        chargeMinutes = 75.0,
        arrivalSocPercent = 20.0,
    )

    val chargeStop = ChargeStop(
        site = stopHannover.site,
        distanceKm = 3.2,
        reachability = Reachability.REACHABLE,
        socOnArrivalPercent = 45.0,
    )

    fun searchRow(title: String, detail: String? = null, distanceKm: Double? = null, recent: Boolean = true) =
        SearchRow(Destination(title, muenchen, detail), title, detail, distanceKm, recent)
}

typealias ComposeRule = AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

/** Every test renders inside the theme with the clock pinned. */
fun ComposeRule.setThemedContent(content: @Composable () -> Unit) {
    setContent {
        // MapLibre's native renderer does not load under Robolectric.
        CompositionLocalProvider(LocalNow provides { Fixtures.now }, LocalMapRendering provides false) {
            PowerTripTheme(content = content)
        }
    }
}

@Suppress("UnusedReceiverParameter") // keeps the call sites reading compose.string(…)
fun ComposeRule.string(resource: StringResource, vararg args: Any): String = Texts.string(resource, *args)

/** Nodes whose text is [resource] with any value in each of its [placeholders] — for times and counts a test can't predict. */
fun ComposeRule.textsMatching(resource: StringResource, placeholders: Int): List<SemanticsNode> {
    val marks = List(placeholders) { "\u0000$it\u0000" }
    val pattern = Regex(
        Texts.string(resource, *marks.toTypedArray()).split(Regex("\u0000\\d+\u0000")).joinToString(".+") { Regex.escape(it) },
    )
    return onAllNodes(SemanticsMatcher("text matches $pattern") { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { pattern.matches(it.text) }
    }).fetchSemanticsNodes()
}
