package org.julakali.powertrip.shared.domain.usecases

import org.julakali.powertrip.shared.domain.Interactor
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.RouteSiteSource

/** The road to a charger the driver picked; `null` when no road leads there. */
class RouteToChargerInteractor(
    private val source: RouteSiteSource,
) : Interactor<RouteToChargerInteractor.Params, Route?>() {

    data class Params(val from: LatLon, val charger: LatLon)

    override suspend fun doWork(params: Params): Route? = source.route(params.from, params.charger)
}
