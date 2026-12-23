package org.julakali.powertrip.shared

import org.jetbrains.compose.resources.StringResource
import org.julakali.powertrip.shared.domain.UnreachableTrip
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.plan_failed_no_charger
import org.julakali.powertrip.shared.resources.plan_failed_no_charger_at_start
import org.julakali.powertrip.shared.resources.plan_failed_no_charger_own_networks
import org.julakali.powertrip.shared.resources.plan_failed_no_charger_own_networks_at_start
import org.julakali.powertrip.shared.resources.plan_failed_no_connection
import org.julakali.powertrip.shared.resources.plan_failed_no_route
import kotlin.math.roundToInt

/** Why there is no plan, as a resource and its arguments. */
fun UnreachableTrip.messageResource(): Pair<StringResource, Array<Any>> = when (this) {
    is UnreachableTrip.NoCharger -> {
        val km = afterKm.roundToInt()
        when {
            km == 0 && ownNetworksOnly -> Res.string.plan_failed_no_charger_own_networks_at_start to emptyArray()
            km == 0 -> Res.string.plan_failed_no_charger_at_start to emptyArray()
            ownNetworksOnly -> Res.string.plan_failed_no_charger_own_networks to arrayOf(km)
            else -> Res.string.plan_failed_no_charger to arrayOf(km)
        }
    }
    UnreachableTrip.NoRoute -> Res.string.plan_failed_no_route to emptyArray()
    UnreachableTrip.NoConnection -> Res.string.plan_failed_no_connection to emptyArray()
}
