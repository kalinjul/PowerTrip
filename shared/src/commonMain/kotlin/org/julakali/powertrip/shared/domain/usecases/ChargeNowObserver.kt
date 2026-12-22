package org.julakali.powertrip.shared.domain.usecases

import org.julakali.powertrip.shared.domain.AppCoroutineDispatchers
import org.julakali.powertrip.shared.domain.ChargeFilters
import org.julakali.powertrip.shared.domain.ChargeNowRanker
import org.julakali.powertrip.shared.domain.ChargeNowResult
import org.julakali.powertrip.shared.domain.ChargePointStatus
import org.julakali.powertrip.shared.domain.ChargePointStatusRepository
import org.julakali.powertrip.shared.domain.ChargeSite
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.PreferencesRepository
import org.julakali.powertrip.shared.domain.SiteAvailability
import org.julakali.powertrip.shared.domain.SiteRepository
import org.julakali.powertrip.shared.domain.SubjectInteractor
import org.julakali.powertrip.shared.domain.chargeNowSlice
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.RouteAhead
import org.julakali.powertrip.shared.domain.distanceKmTo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn

/**
 * The best fast chargers among the stored sites, around a position or ahead
 * on a route, ranked against the driver's filters — and if need be relaxing
 * them. Each comes with its live availability.
 *
 * Never fetches: [RefreshChargeNowInteractor] refills the store.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChargeNowObserver(
    private val repository: SiteRepository,
    private val statusRepository: ChargePointStatusRepository,
    private val preferences: PreferencesRepository,
    private val dispatchers: AppCoroutineDispatchers,
) : SubjectInteractor<ChargeNowObserver.Params, ChargeNowResult?>() {

    /** [position] `null` means: no location yet, and no result. With [along], only what lies ahead on that route. */
    data class Params(val position: LatLon?, val along: Route? = null)

    override fun createObservable(params: Params): Flow<ChargeNowResult?> {
        val position = params.position ?: return flowOf(null)
        val ahead = params.along?.let { RouteAhead(it, position) }
        return combine(preferences.chargeFilters, preferences.networks, ::Pair)
            .distinctUntilChanged()
            .flatMapLatest { (filters, networks) ->
                val slice = if (ahead != null) repository.chargeNowSlice(ahead, filters, networks) else repository.chargeNowSlice(position, filters, networks)
                combine(slice, statusRepository.statuses) { sites, statuses ->
                    ChargeNowRanker.rank(
                        sites = sites,
                        position = position,
                        filters = filters,
                        networks = networks,
                        availability = sites.mapNotNull { site -> site.availability(statuses, filters)?.let { site.id to it } }.toMap(),
                        distanceKm = { site -> ahead?.kmTo(site.position) ?: position.distanceKmTo(site.position) },
                    )
                }
            }
            // Upstream too: the store maps and merges every row per emission, and it emits per tile
            // the refill writes, all while the sheet is animating on main.
            .flowOn(dispatchers.computation)
    }

    private fun ChargeSite.availability(statuses: Map<String, List<ChargePointStatus>>, filters: ChargeFilters): SiteAvailability? =
        liveStatusId?.let(statuses::get)?.let { SiteAvailability.of(it, filters.slowMode, filters.minPowerKw) }
}
