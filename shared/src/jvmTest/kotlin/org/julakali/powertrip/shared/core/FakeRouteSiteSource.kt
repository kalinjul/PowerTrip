package org.julakali.powertrip.shared.core

import org.julakali.powertrip.shared.domain.ChargeSite
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.RouteSite
import org.julakali.powertrip.shared.domain.RouteSiteSource
import org.julakali.powertrip.shared.domain.RouteWithSites

/** Answers the way the backend does: the sites within the buffer, placed on the route, in driving order. */
class FakeRouteSiteSource(
    private val route: Route?,
    private val sites: List<ChargeSite>,
) : RouteSiteSource {

    data class Request(val bufferKm: Double, val networkKeys: Set<String>, val minPowerKw: Double)

    val requests = mutableListOf<Request>()
    val plainRoutes = mutableListOf<Pair<LatLon, LatLon>>()

    override suspend fun route(from: LatLon, to: LatLon): Route? {
        plainRoutes += from to to
        return route
    }

    override suspend fun routeWithSites(
        from: LatLon,
        to: LatLon,
        bufferKm: Double,
        networkKeys: Set<String>,
        minPowerKw: Double,
    ): RouteWithSites? {
        requests += Request(bufferKm, networkKeys, minPowerKw)
        route ?: return null
        val measure = RouteMeasure(route)
        return RouteWithSites(
            route = route,
            sites = sites
                .filter { site -> site.connectors.any { it.maxPowerKw >= minPowerKw } }
                .filter { site -> networkKeys.isEmpty() || site.networkKey in networkKeys }
                .map { site ->
                    val projection = measure.project(site.position)
                    RouteSite(site, projection.kmFromStart, projection.distanceKm)
                }
                .filter { it.distanceFromRouteKm <= bufferKm }
                .sortedBy { it.kmFromStart },
        )
    }
}
