package org.julakali.powertrip.shared.domain.usecases

import org.julakali.powertrip.shared.domain.Interactor
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.PreferencesRepository
import org.julakali.powertrip.shared.domain.SiteRepository
import org.julakali.powertrip.shared.domain.chargeNowArea
import org.julakali.powertrip.shared.domain.chargeNowSlice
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

    data class Params(val position: LatLon, val along: Route? = null)

    override suspend fun doWork(params: Params) {
        val filters = preferences.chargeFilters.first()
        val networks = preferences.networks.first()
        val ahead = params.along?.let { RouteAhead(it, params.position) }
        val area = if (ahead != null) ahead.area ?: return else chargeNowArea(params.position)
        // AC mode browses every network, so it fetches unfiltered.
        repository.load(area, if (filters.slowMode) emptySet() else networks.selectedKeys())
        // Then the live state of what the ranking will look at; the observer picks it up from the status store.
        val slice = if (ahead != null) repository.chargeNowSlice(ahead, filters, networks) else repository.chargeNowSlice(params.position, filters, networks)
        val ids = slice.first().mapNotNull { it.liveStatusId }
        if (ids.isNotEmpty()) statusRepository.refresh(ids)
    }
}
