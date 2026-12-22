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

/** The stretch of [route] ahead of [position], and how far along it a place lies. */
internal class RouteAhead(route: Route, position: LatLon) {

    private val points: List<LatLon>
    private val kmAt: List<Double>
    private val fromKm: Double

    init {
        val all = route.points
        val from = all.indices.drop(1).minByOrNull { position.distanceKmToSegment(all[it - 1], all[it]) }?.minus(1) ?: 0
        var walked = 0.0
        var to = from + 1
        while (to < all.lastIndex && walked < CHARGE_NOW_AHEAD_KM) {
            walked += all[to].distanceKmTo(all[to + 1])
            to++
        }
        points = all.subList(from, minOf(to, all.lastIndex) + 1)
        kmAt = points.runningFold(0.0 to points.first()) { (km, last), point -> km + last.distanceKmTo(point) to point }.drop(1).map { it.first }
        fromKm = kmAlong(position)?.first ?: 0.0
    }

    /** `null` when fewer than two points are left of the route. */
    val area: PolylineArea? = if (points.size >= 2) PolylineArea(points, STOP_BUFFER_KM) else null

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

/** The stored sites "charge now" ranks from during a drive: the next ones along the route, capped. */
internal fun SiteRepository.chargeNowSlice(ahead: RouteAhead, filters: ChargeFilters, networks: NetworkPreferences): Flow<List<ChargeSite>> {
    val box = ahead.area?.boundingBox ?: return flowOf(emptyList())
    val anyNetwork = MapFilter(NetworkPreferences(), minPowerKw = filters.minPowerKw, slowMode = filters.slowMode)
    val stored = if (filters.slowMode) {
        storedSitesIn(box, anyNetwork)
    } else {
        combine(storedSitesIn(box, MapFilter(networks, minPowerKw = filters.minPowerKw, slowMode = false)), storedSitesIn(box, anyNetwork)) { matching, any ->
            (matching + any).distinctBy { it.id }
        }
    }
    return stored.map { sites ->
        sites.mapNotNull { site -> ahead.kmTo(site.position)?.let { site to it } }.sortedBy { it.second }.take(CHARGE_NOW_SLICE).map { it.first }
    }
}
