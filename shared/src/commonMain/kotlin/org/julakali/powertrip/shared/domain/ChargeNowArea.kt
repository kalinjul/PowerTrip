package org.julakali.powertrip.shared.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** How far around the driver "charge now" refills and ranks. */
const val CHARGE_NOW_RADIUS_KM = 15.0

/** How many of the nearest stored sites the ranking looks at; the sheet shows a handful, the car fewer. */
const val CHARGE_NOW_SLICE = 30

internal fun chargeNowArea(position: LatLon): SearchArea = SectorArea.circle(position, CHARGE_NOW_RADIUS_KM)

/**
 * The stored sites "charge now" ranks from, nearest first and capped. AC mode: the slow posts
 * from any network, as on the map. Otherwise two slices: the nearest that pass the filters, and
 * the nearest strong enough from any network, which the ranker relaxes into. One slice of
 * everything would be a city block of 50 kW posts, with nothing to pick.
 */
internal fun SiteRepository.chargeNowSlice(position: LatLon, filters: ChargeFilters, networks: NetworkPreferences): Flow<List<ChargeSite>> {
    val area = chargeNowArea(position)
    val anyNetwork = MapFilter(NetworkPreferences(), minPowerKw = filters.minPowerKw, slowMode = filters.slowMode)
    val slices = if (filters.slowMode) {
        storedSitesNearest(position, area.boundingBox, anyNetwork, CHARGE_NOW_SLICE)
    } else {
        val wanted = MapFilter(networks, minPowerKw = filters.minPowerKw, slowMode = false)
        combine(
            storedSitesNearest(position, area.boundingBox, wanted, CHARGE_NOW_SLICE),
            storedSitesNearest(position, area.boundingBox, anyNetwork, CHARGE_NOW_SLICE),
        ) { matching, any -> (matching + any).distinctBy { it.id } }
    }
    return slices.map { sites -> sites.filter { it.position in area } }
}

/** How far ahead on the route "charge now" looks during a drive. */
const val CHARGE_NOW_AHEAD_KM = 100.0

/** A stop this near counts as reached: the section that matters is the one after it. */
private const val STOP_REACHED_KM = 1.0

/**
 * How far ahead a charger of the driver's networks may lie before other networks get a look in:
 * a share of the section between two stops, but never past the middle of what is left of it.
 * Close to the stop the middle gives way to the last 5 km, or all that is left of them.
 */
internal fun chargeNowReachKm(sectionKm: Double, remainingKm: Double): Double =
    minOf((sectionKm * 0.15).coerceIn(10.0, 40.0), maxOf(remainingKm / 2, minOf(5.0, remainingKm)))

/**
 * The stretch of [route] ahead of [driver], and how far along it a place lies.
 * [stops] are the trip's charging stops; the route's end is the last one.
 */
internal class RouteAhead(route: Route, private val driver: LatLon, stops: List<ChargeSite> = emptyList()) {

    private val stopIds = stops.mapTo(HashSet()) { it.id }

    /** The trip goes there anyway. */
    fun isStop(site: ChargeSite): Boolean = site.id in stopIds


    private val points: List<LatLon>
    private val kmAt: List<Double>
    private val fromKm: Double

    /** See [chargeNowReachKm]. */
    val reachKm: Double

    init {
        val all = route.points
        val from = all.indices.drop(1).minByOrNull { driver.distanceKmToSegment(all[it - 1], all[it]) }?.minus(1) ?: 0
        var walked = 0.0
        var to = from + 1
        while (to < all.lastIndex && walked < CHARGE_NOW_AHEAD_KM) {
            walked += all[to].distanceKmTo(all[to + 1])
            to++
        }
        points = all.subList(from, minOf(to, all.lastIndex) + 1)
        kmAt = points.runningFold(0.0 to points.first()) { (km, last), point -> km + last.distanceKmTo(point) to point }.drop(1).map { it.first }
        fromKm = kmAlong(driver)?.first ?: 0.0

        val whole = Measured(all)
        val here = whole.kmOf(driver)
        val stopsKm = stops.map { whole.kmOf(it.position) }.sorted()
        val sectionStart = stopsKm.lastOrNull { it <= here + STOP_REACHED_KM } ?: 0.0
        val sectionEnd = stopsKm.firstOrNull { it > here + STOP_REACHED_KM } ?: whole.lengthKm
        reachKm = chargeNowReachKm(sectionKm = sectionEnd - sectionStart, remainingKm = sectionEnd - here)
    }

    /** A polyline with the road kilometre of each of its points. */
    private class Measured(private val points: List<LatLon>) {
        private val kmAt = points.runningFold(0.0 to points.first()) { (km, last), point -> km + last.distanceKmTo(point) to point }.drop(1).map { it.first }
        val lengthKm: Double get() = kmAt.lastOrNull() ?: 0.0

        fun kmOf(place: LatLon): Double {
            if (points.size < 2) return 0.0
            val segment = (1..points.lastIndex).minBy { place.distanceKmToSegment(points[it - 1], points[it]) }
            return kmAt[segment - 1] + (kmAt[segment] - kmAt[segment - 1]) * place.projectionOnSegment(points[segment - 1], points[segment])
        }
    }

    /** `null` when fewer than two points are left of the route. */
    val area: PolylineArea? = if (points.size >= 2) PolylineArea(points, STOP_BUFFER_KM) else null

    /** The part of [area] within [reachKm]. */
    val reachArea: PolylineArea?
        get() {
            if (points.size < 2) return null
            val endKm = fromKm + reachKm
            val last = kmAt.indexOfFirst { it >= endKm }.takeIf { it >= 1 } ?: return area
            val fraction = (endKm - kmAt[last - 1]) / (kmAt[last] - kmAt[last - 1])
            val end = LatLon(
                lat = points[last - 1].lat + (points[last].lat - points[last - 1].lat) * fraction,
                lon = points[last - 1].lon + (points[last].lon - points[last - 1].lon) * fraction,
            )
            val between = points.subList(0, last).filterIndexed { i, _ -> kmAt[i] > fromKm }
            return PolylineArea(listOf(driver) + between + end, STOP_BUFFER_KM)
        }

    /** Kilometres of road from the driver to [place]; `null` when it lies behind or off the route. */
    fun kmTo(place: LatLon): Double? {
        val (km, offRouteKm) = kmAlong(place) ?: return null
        return (km - fromKm).takeIf { it > 0.0 && it <= CHARGE_NOW_AHEAD_KM && offRouteKm <= STOP_BUFFER_KM }
    }

    private fun kmAlong(place: LatLon): Pair<Double, Double>? {
        if (points.size < 2) return null
        val segment = (1..points.lastIndex).minBy { place.distanceKmToSegment(points[it - 1], points[it]) }
        val start = points[segment - 1]
        val end = points[segment]
        val km = kmAt[segment - 1] + (kmAt[segment] - kmAt[segment - 1]) * place.projectionOnSegment(start, end)
        return km to place.distanceKmToSegment(start, end)
    }
}

/**
 * The sites "charge now" ranks from during a drive: the next ones of the driver's networks along
 * the route, and the stored ones of any network within [RouteAhead.reachKm], each capped.
 * The trip's own stops are not among them.
 * [planned] are the trip plan's chargers; without them the store has to do for the driver's networks too.
 */
internal fun SiteRepository.chargeNowSlice(
    ahead: RouteAhead,
    filters: ChargeFilters,
    networks: NetworkPreferences,
    planned: RouteChargers? = null,
): Flow<List<ChargeSite>> {
    val box = ahead.area?.boundingBox ?: return flowOf(emptyList())
    fun List<ChargeSite>.nextAhead(withinKm: Double = CHARGE_NOW_AHEAD_KM) =
        filterNot(ahead::isStop).mapNotNull { site -> ahead.kmTo(site.position)?.takeIf { it <= withinKm }?.let { site to it } }
            .sortedBy { it.second }.take(CHARGE_NOW_SLICE).map { it.first }

    val anyNetwork = MapFilter(NetworkPreferences(), minPowerKw = filters.minPowerKw, slowMode = filters.slowMode)
    if (filters.slowMode) return storedSitesIn(box, anyNetwork).map { it.nextAhead() }
    val wanted = planned?.sitesFor(networks)?.let(::flowOf)
        ?: storedSitesIn(box, MapFilter(networks, minPowerKw = filters.minPowerKw, slowMode = false))
    if (!networks.isActive) return wanted.map { it.nextAhead() }
    val reachBox = ahead.reachArea?.boundingBox ?: box
    return combine(wanted, storedSitesIn(reachBox, anyNetwork)) { own, any ->
        (own.nextAhead() + any.nextAhead(withinKm = ahead.reachKm)).distinctBy { it.id }
    }
}

/** [sites] of [chargeNowSlice] ranked for a drive, each with its live state from [statuses]. */
internal fun RouteAhead.rank(
    sites: List<ChargeSite>,
    statuses: Map<String, List<ChargePointStatus>>,
    filters: ChargeFilters,
    networks: NetworkPreferences,
): ChargeNowResult = ChargeNowRanker.rankOnRoute(
    sites = sites,
    filters = filters,
    networks = networks,
    availability = sites.availability(statuses, filters),
    reachKm = reachKm,
    kmAhead = { kmTo(it.position) ?: Double.MAX_VALUE },
)

/** By site id; a site without live state is absent. */
internal fun List<ChargeSite>.availability(statuses: Map<String, List<ChargePointStatus>>, filters: ChargeFilters): Map<String, SiteAvailability> =
    mapNotNull { site ->
        site.liveStatusId?.let(statuses::get)?.let { SiteAvailability.of(it, filters.slowMode, filters.minPowerKw) }?.let { site.id to it }
    }.toMap()
