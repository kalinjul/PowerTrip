package org.julakali.powertrip.shared.core

import org.julakali.powertrip.shared.domain.ChargeFilters
import org.julakali.powertrip.shared.domain.ChargeSite
import org.julakali.powertrip.shared.domain.ConnectorType
import org.julakali.powertrip.shared.domain.isDc
import org.julakali.powertrip.shared.domain.DEFAULT_RESERVE_SOC_PERCENT
import org.julakali.powertrip.shared.domain.Destination
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.MIN_DC_POWER_KW
import org.julakali.powertrip.shared.domain.NetworkPreferences
import org.julakali.powertrip.shared.domain.PlannedStop
import org.julakali.powertrip.shared.domain.Route
import org.julakali.powertrip.shared.domain.RouteSite
import org.julakali.powertrip.shared.domain.RouteChargers
import org.julakali.powertrip.shared.domain.RouteSiteSource
import org.julakali.powertrip.shared.domain.STOP_BUFFER_KM
import org.julakali.powertrip.shared.domain.TripPlan
import org.julakali.powertrip.shared.domain.TripPlanning
import org.julakali.powertrip.shared.domain.TripPlanResult
import org.julakali.powertrip.shared.domain.VehicleProfile
import org.julakali.powertrip.shared.domain.cancellableRunCatching

/**
 * Plans a trip with the charging stops that get there soonest.
 *
 * Every choice is priced in minutes — charging along the curve, the stop
 * itself, the detour — and [ChargeStopOptimizer] finds the cheapest
 * combination exactly. Only the driver's networks are fetched unless
 * `allNetworks` asks for every one; then another network only gets a stop
 * where the driver's can't get the car through.
 */
class TripPlanner(
    private val source: RouteSiteSource,
) : TripPlanning {

    override suspend fun plan(
        from: LatLon,
        destination: Destination,
        vehicle: VehicleProfile,
        startSocPercent: Double,
        arrivalSocPercent: Double,
        filters: ChargeFilters,
        networks: NetworkPreferences,
        allNetworks: Boolean,
    ): TripPlanResult {
        val networkKeys = if (allNetworks) emptySet() else networks.selectedKeys()
        val alongRoute = cancellableRunCatching {
            source.routeWithSites(from, destination.position, STOP_BUFFER_KM, networkKeys, MIN_DC_POWER_KW)
        }
            .getOrElse { return TripPlanResult.NoConnection }
            ?: return TripPlanResult.NoRoute
        val route = alongRoute.route

        val candidates = candidates(alongRoute.sites, vehicle)
        val consumption = RoadLoadConsumption(vehicle)
        val totalKm = route.distanceKm

        // What has to be left at the destination, never below the reserve.
        val arrivalReserve = maxOf(arrivalSocPercent, DEFAULT_RESERVE_SOC_PERCENT)

        val tables = HashMap<Double, ChargeTimeTable>()
        var previousKm = 0.0
        var previousSoc = 0.0
        val nodes = candidates.map { candidate ->
            val summitSoc = previousSoc + peakSocNeeded(consumption, route, vehicle, previousKm, candidate.kmFromStart)
            previousKm = candidate.kmFromStart
            previousSoc = socNeeded(consumption, route, vehicle, 0.0, candidate.kmFromStart)
            ChargeStopOptimizer.Node(
                km = candidate.kmFromStart,
                energyFromStartSoc = previousSoc,
                summitFromStartSoc = summitSoc,
                fixedMinutes = fixedMinutes(candidate, filters, networks),
                chargeTime = tables.getOrPut(acceptedPeakKw(vehicle, candidate.maxPowerKw)) {
                    chargeTimeTable(vehicle, candidate.maxPowerKw)
                },
            )
        }
        val totalEnergySoc = socNeeded(consumption, route, vehicle, 0.0, totalKm)
        val finalSummitSoc = previousSoc + peakSocNeeded(consumption, route, vehicle, previousKm, totalKm)

        val optimizer = ChargeStopOptimizer(MAX_DEPARTURE_SOC)
        fun optimize(excluded: Int? = null) = optimizer.optimize(
            nodes = nodes,
            totalEnergySoc = totalEnergySoc,
            startSoc = startSocPercent,
            reserveSoc = DEFAULT_RESERVE_SOC_PERCENT,
            arrivalSoc = arrivalReserve,
            excluded = excluded,
            finalSummitSoc = finalSummitSoc,
        )

        val found = when (val result = optimize()) {
            is ChargeStopOptimizer.Result.Unreachable ->
                return TripPlanResult.NoChargerInReach(result.furthestKm, ownNetworksOnly = networkKeys.isNotEmpty())
            is ChargeStopOptimizer.Result.Found -> result
        }

        val stops = mutableListOf<PlannedStop>()
        var timeAtStopsMinutes = 0.0
        for (choice in found.stops) {
            val candidate = candidates[choice.nodeIndex]
            val chargeMinutes = nodes[choice.nodeIndex].chargeTime
                .minutesBetween(choice.arrivalSoc, choice.departureSoc)
            timeAtStopsMinutes += chargeMinutes + STOP_OVERHEAD_MINUTES
            val savesMinutes = when (val without = optimize(excluded = choice.nodeIndex)) {
                is ChargeStopOptimizer.Result.Found -> minutesAtStops(nodes, without) - minutesAtStops(nodes, found)
                is ChargeStopOptimizer.Result.Unreachable -> null
            }
            stops += PlannedStop(
                site = candidate.site,
                kmFromStart = candidate.kmFromStart,
                arrivalSocPercent = choice.arrivalSoc,
                departureSocPercent = choice.departureSoc,
                chargeKwh = (choice.departureSoc - choice.arrivalSoc) / 100.0 * vehicle.usableBatteryKwh,
                chargeMinutes = chargeMinutes,
                etaMinutesFromStart = driveMinutesTo(route, candidate.kmFromStart) + timeAtStopsMinutes,
                maxPowerKw = candidate.maxPowerKw,
                stopMinutes = STOP_OVERHEAD_MINUTES,
                savesMinutes = savesMinutes,
            )
        }

        val lastDeparture = stops.lastOrNull()?.departureSocPercent ?: startSocPercent
        val lastKm = stops.lastOrNull()?.kmFromStart ?: 0.0
        return TripPlanResult.Planned(
            TripPlan(
                route = route,
                destination = destination,
                stops = stops,
                driveMinutes = route.durationMinutes,
                chargeMinutes = stops.sumOf { it.chargeMinutes },
                arrivalSocPercent = socAfter(consumption, route, vehicle, lastDeparture, lastKm, totalKm),
                stopMinutes = stops.sumOf { it.stopMinutes },
                allNetworks = allNetworks,
                chargers = RouteChargers(alongRoute.sites.map { it.site }, networkKeys),
            ),
        )
    }

    /** Time actually spent at the stops of [plan] — its cost without detour and penalties. */
    private fun minutesAtStops(nodes: List<ChargeStopOptimizer.Node>, plan: ChargeStopOptimizer.Result.Found): Double =
        plan.stops.sumOf { choice ->
            nodes[choice.nodeIndex].chargeTime.minutesBetween(choice.arrivalSoc, choice.departureSoc) +
                STOP_OVERHEAD_MINUTES
        }

    /** What a stop at [candidate] costs besides charging, in minutes. */
    private fun fixedMinutes(candidate: Candidate, filters: ChargeFilters, networks: NetworkPreferences): Double {
        var minutes = STOP_OVERHEAD_MINUTES + 2.0 * candidate.detourKm / DETOUR_SPEED_KMH * 60.0
        if (!networks.allowsSite(candidate.site)) minutes += OTHER_NETWORK_PENALTY_MINUTES
        if (candidate.maxPowerKw < filters.minPowerKw) minutes += WEAK_CHARGER_PENALTY_MINUTES
        return minutes
    }

    private data class Candidate(
        val site: ChargeSite,
        val kmFromStart: Double,
        val maxPowerKw: Double,
        /** Straight-line distance from the route. */
        val detourKm: Double,
    )

    private fun candidates(sites: List<RouteSite>, vehicle: VehicleProfile): List<Candidate> {
        // Stops are planned at DC sites only, whatever AC inlets the car also has.
        val usable = vehicle.acceptedConnectors.ifEmpty { setOf(ConnectorType.CCS2) }.filterTo(HashSet()) { it.isDc }
        return sites.mapNotNull { beside ->
            val power = beside.site.connectors
                .filter { it.type in usable }
                .maxOfOrNull { it.maxPowerKw }
                ?.takeIf { it >= MIN_DC_POWER_KW }
                ?: return@mapNotNull null
            Candidate(
                site = beside.site,
                kmFromStart = beside.kmFromStart,
                maxPowerKw = power,
                detourKm = beside.distanceFromRouteKm,
            )
        }
    }

    private fun socNeeded(
        consumption: ConsumptionModel,
        route: Route,
        vehicle: VehicleProfile,
        fromKm: Double,
        toKm: Double,
    ): Double = consumption.energyKwh(route, fromKm, toKm) / vehicle.usableBatteryKwh * 100.0

    private fun peakSocNeeded(
        consumption: ConsumptionModel,
        route: Route,
        vehicle: VehicleProfile,
        fromKm: Double,
        toKm: Double,
    ): Double = consumption.peakEnergyKwh(route, fromKm, toKm) / vehicle.usableBatteryKwh * 100.0

    /**
     * Driving time from the start to [km], on the same speed profile the energy
     * is priced on. Whatever the segments don't cover — all of it, on a route
     * without them — runs at the route average.
     */
    private fun driveMinutesTo(route: Route, km: Double): Double {
        val to = km.coerceIn(0.0, route.distanceKm)
        val averageMinutesPerKm = if (route.distanceKm <= 0.0) 0.0 else route.durationMinutes / route.distanceKm
        var minutes = 0.0
        var coveredKm = 0.0
        for (segment in route.segments) {
            val end = minOf(segment.fromKm + segment.distanceKm, to)
            val overlap = end - maxOf(segment.fromKm, 0.0)
            if (overlap <= 0.0 || segment.distanceKm <= 0.0) continue
            minutes += segment.durationMinutes * overlap / segment.distanceKm
            coveredKm += overlap
        }
        return minutes + (to - coveredKm).coerceAtLeast(0.0) * averageMinutesPerKm
    }

    /** Relative to the full battery, like the car's own display; never below empty or above full. */
    private fun socAfter(
        consumption: ConsumptionModel,
        route: Route,
        vehicle: VehicleProfile,
        socPercent: Double,
        fromKm: Double,
        toKm: Double,
    ): Double {
        return (socPercent - socNeeded(consumption, route, vehicle, fromKm, toKm)).coerceIn(0.0, 100.0)
    }

    private companion object {
        /** Charging is never planned past this; the curve prices everything below it. */
        const val MAX_DEPARTURE_SOC = 100.0

        // To calibrate against real stops (#72).

        /** Leaving the road, parking, plugging in and paying — part of every stop's time. */
        const val STOP_OVERHEAD_MINUTES = 10.0

        /** More than any trip's charging, so a plan with fewer stops at other networks always wins. */
        const val OTHER_NETWORK_PENALTY_MINUTES = 100_000.0

        /** The same for a charger below the driver's minimum power. */
        const val WEAK_CHARGER_PENALTY_MINUTES = 10.0

        /** Pace of the way off the route and back, priced both ways. */
        const val DETOUR_SPEED_KMH = 30.0

    }
}
