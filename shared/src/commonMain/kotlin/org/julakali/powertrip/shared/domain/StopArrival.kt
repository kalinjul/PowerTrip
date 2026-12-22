package org.julakali.powertrip.shared.domain

/** When a drive counts as standing at a charging stop, and when as having left it again. */
object StopArrival {

    private const val REACHED_WITHIN_KM = 0.15

    // Wider than [REACHED_WITHIN_KM], so a fix wandering at the edge doesn't flip back and forth.
    private const val LEFT_BEYOND_KM = 0.4

    // Driving past on the road next to the chargers is not stopping.
    private const val ROLLING_MPS = 3.0

    fun reached(fix: Fix, stop: LatLon): Boolean =
        fix.position.distanceKmTo(stop) <= REACHED_WITHIN_KM && (fix.speedMps ?: 0.0) < ROLLING_MPS

    fun left(fix: Fix, stop: LatLon): Boolean = fix.position.distanceKmTo(stop) > LEFT_BEYOND_KM
}
