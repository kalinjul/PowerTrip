package org.julakali.powertrip.shared.domain.usecases

import org.julakali.powertrip.shared.domain.Interactor
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.PreferencesRepository
import org.julakali.powertrip.shared.domain.SiteRepository
import org.julakali.powertrip.shared.domain.chargeNowArea
import org.julakali.powertrip.shared.domain.chargeNowSlice
import org.julakali.powertrip.shared.domain.ChargeSite
import org.julakali.powertrip.shared.domain.rank
import org.julakali.powertrip.shared.domain.RouteChargers
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.RouteAhead
import org.julakali.powertrip.shared.domain.ChargePointStatusRepository
import kotlinx.coroutines.flow.first

/**
 * Refills the store around a position, or ahead on a route, with the driver's
 * current network selection, and the live state of what is there. [ChargeNowObserver] picks the new sites up from the store's flow.
 */
class RefreshChargeNowInteractor(
    private val repository: SiteRepository,
    private val statusRepository: ChargePointStatusRepository,
    private val preferences: PreferencesRepository,
) : Interactor<RefreshChargeNowInteractor.Params, Unit>() {

    /** [stops] and [chargers] as in [ChargeNowObserver.Params]. */
    data class Params(
        val position: LatLon,
        val along: Route? = null,
        val stops: List<ChargeSite> = emptyList(),
        val chargers: RouteChargers? = null,
    )

    override suspend fun doWork(params: Params) {
        val filters = preferences.chargeFilters.first()
        val networks = preferences.networks.first()
        val ahead = params.along?.let { RouteAhead(it, params.position, params.stops) }
        val area = if (ahead != null) ahead.area ?: return else chargeNowArea(params.position)
        // The trip plan came with the chargers along its route; only AC mode, which browses every network, still has to ask.
        val planned = params.chargers.takeIf { ahead != null && !filters.slowMode && it?.sitesFor(networks) != null }
        if (planned == null) repository.load(area, if (filters.slowMode) emptySet() else networks.selectedKeys())
        // Then the live state of what the ranking will look at; the observer picks it up from the status store.
        val slice = if (ahead != null) repository.chargeNowSlice(ahead, filters, networks, planned) else repository.chargeNowSlice(params.position, filters, networks)
        val sites = slice.first()
        refreshStatuses(sites)
        if (ahead == null) return
        // The driver's networks have nothing free near enough: the other networks there are fetched, not left to what the store happens to hold.
        if (ahead.rank(sites, statusRepository.statuses.first(), filters, networks).relaxed.isEmpty()) return
        repository.load(ahead.reachArea ?: return, emptySet())
        refreshStatuses(slice.first() - sites.toSet())
    }

    private suspend fun refreshStatuses(sites: List<ChargeSite>) {
        val ids = sites.mapNotNull { it.liveStatusId }
        if (ids.isNotEmpty()) statusRepository.refresh(ids)
    }
}
