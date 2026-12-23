package org.julakali.powertrip.shared.domain


data class ChargeNowCandidate(
    val site: ChargeSite,
    val distanceKm: Double,
    val maxPowerKw: Double,
    /** `null` when the site reports no live state. */
    val availability: SiteAvailability.Live? = null,
) {
    val isFull: Boolean get() = availability?.free == 0
}

enum class RelaxedFilter { NETWORKS }

data class ChargeNowResult(
    val candidates: List<ChargeNowCandidate>,
    val relaxed: List<RelaxedFilter>,
    /** Everything DC-qualified that missed the top spots, nearest first — the expanded sheet scrolls on. */
    val more: List<ChargeNowCandidate> = emptyList(),
    /** During a drive: how far ahead [candidates] reach; `null` around a position. */
    val reachKm: Double? = null,
    /** During a drive: [more] holds only the driver's networks. */
    val moreOwnNetworks: Boolean = false,
) {
    val isEmpty: Boolean get() = candidates.isEmpty() && more.isEmpty()

    /** 1-based place in the list, [more] counted on from the top ones; `null` if absent. */
    fun rankOf(siteId: String): Int? {
        val top = candidates.indexOfFirst { it.site.id == siteId }
        if (top >= 0) return top + 1
        val tail = more.indexOfFirst { it.site.id == siteId }
        return if (tail >= 0) candidates.size + tail + 1 else null
    }

    /** The candidate at a 1-based [rank], as counted by [rankOf]. */
    fun atRank(rank: Int): ChargeNowCandidate? = candidates.getOrNull(rank - 1) ?: more.getOrNull(rank - 1 - candidates.size)
}

/**
 * The best charging sites, nearest first: around the current position, or
 * by [rank]'s own measure. A full site is listed after the best ones, a
 * broken one not at all.
 */
object ChargeNowRanker {

    const val MIN_RESULTS = 2
    const val MAX_RESULTS = 3

    fun rank(
        sites: List<ChargeSite>,
        position: LatLon,
        filters: ChargeFilters,
        networks: NetworkPreferences,
        /** By site id; a site missing here reports no live state. */
        availability: Map<String, SiteAvailability> = emptyMap(),
        distanceKm: (ChargeSite) -> Double = { position.distanceKmTo(it.position) },
    ): ChargeNowResult {
        val candidates = candidates(sites, filters, availability, distanceKm)

        // Only the networks give way, and only when they were asked for; AC mode ignores them.
        val ladder = if (networks.isActive && !filters.slowMode) {
            listOf(RelaxedFilter.NETWORKS to { c: ChargeNowCandidate -> networks.allowsSite(c.site) })
        } else {
            emptyList()
        }

        for (relaxCount in 0..ladder.size) {
            val enforced = ladder.drop(relaxCount)
            val hits = candidates
                .filter { candidate -> !candidate.isFull && enforced.all { (_, passes) -> passes(candidate) } }
                .sortedBy { it.distanceKm }
                .take(MAX_RESULTS)
            if (hits.size >= MIN_RESULTS || relaxCount == ladder.size) {
                val chosen = hits.map { it.site.id }.toSet()
                return ChargeNowResult(
                    candidates = hits,
                    relaxed = ladder.take(relaxCount).map { it.first },
                    more = candidates.filter { it.site.id !in chosen }.sortedBy { it.distanceKm },
                )
            }
        }
        // Unreachable: the loop always returns on its last iteration.
        return ChargeNowResult(emptyList(), RelaxedFilter.entries.toList())
    }

    /**
     * During a drive, at least [MAX_RESULTS] where there are that many: the driver's networks within
     * [reachKm] in the order the route passes them, filled up from other networks within reach, and
     * past the reach from the driver's networks further on; those follow in [ChargeNowResult.more].
     * A full charger counts: the driver may well wait. [ChargeNowResult.relaxed] says other networks were wanted.
     */
    fun rankOnRoute(
        sites: List<ChargeSite>,
        filters: ChargeFilters,
        networks: NetworkPreferences,
        availability: Map<String, SiteAvailability> = emptyMap(),
        reachKm: Double,
        kmAhead: (ChargeSite) -> Double,
    ): ChargeNowResult {
        val all = candidates(sites, filters, availability, kmAhead).sortedBy { it.distanceKm }
        val picky = networks.isActive && !filters.slowMode
        val own = if (picky) all.filter { networks.allowsSite(it.site) } else all
        val (ownNear, ownFurther) = own.partition { it.distanceKm <= reachKm }
        val othersWanted = picky && ownNear.size < MAX_RESULTS
        val fill = if (othersWanted) (all - own.toSet()).filter { it.distanceKm <= reachKm }.take(MAX_RESULTS - ownNear.size) else emptyList()
        val pastReach = ownFurther.take((MAX_RESULTS - ownNear.size - fill.size).coerceAtLeast(0))
        return ChargeNowResult(
            candidates = ownNear + fill + pastReach,
            relaxed = if (othersWanted) listOf(RelaxedFilter.NETWORKS) else emptyList(),
            more = ownFurther.drop(pastReach.size),
            reachKm = reachKm,
            moreOwnNetworks = picky,
        )
    }

    private fun candidates(
        sites: List<ChargeSite>,
        filters: ChargeFilters,
        availability: Map<String, SiteAvailability>,
        distanceKm: (ChargeSite) -> Double,
    ): List<ChargeNowCandidate> = sites.mapNotNull { site ->
        val live = availability[site.id]
        if (live == SiteAvailability.OutOfOrder) return@mapNotNull null
        // AC mode browses the slow posts, any connector; otherwise "charge now" means fast
        // charging on CCS2 or NACS, and the driver's minimum is a hard line: a weaker post
        // is never a recommendation.
        val maxPower = if (filters.slowMode) {
            site.maxPowerKw?.takeIf { it < MIN_DC_POWER_KW }
        } else {
            site.maxDcPowerKw?.takeIf { it >= maxOf(MIN_DC_POWER_KW, filters.minPowerKw) }
        } ?: return@mapNotNull null
        ChargeNowCandidate(
            site = site,
            distanceKm = distanceKm(site),
            maxPowerKw = maxPower,
            availability = live as? SiteAvailability.Live,
        )
    }
}
