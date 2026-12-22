package org.julakali.powertrip.android.phone

import org.julakali.powertrip.shared.resources.home_pill_charge_now
import org.julakali.powertrip.shared.resources.active_route_end
import org.julakali.powertrip.shared.resources.nav_continue
import org.julakali.powertrip.shared.resources.nav_charge_until
import org.julakali.powertrip.shared.resources.nav_stop_reached
import org.julakali.powertrip.shared.ui.StopReached
import org.julakali.powertrip.android.phone.theme.tabular
import org.julakali.powertrip.android.phone.theme.DISABLED_ALPHA
import androidx.compose.ui.res.painterResource
import kotlin.math.roundToInt
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import org.julakali.powertrip.shared.resources.map_my_location
import org.julakali.powertrip.shared.resources.nav_mute
import org.julakali.powertrip.shared.resources.nav_show_route
import org.julakali.powertrip.shared.resources.nav_unmute
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.julakali.powertrip.android.phone.components.AppCard
import org.julakali.powertrip.shared.resources.Res
import org.julakali.powertrip.shared.resources.nav_finding_route
import org.julakali.powertrip.shared.resources.nav_no_position
import org.julakali.powertrip.shared.resources.nav_no_route
import org.julakali.powertrip.shared.resources.nav_dismiss
import org.julakali.powertrip.shared.resources.nav_reroute_failed
import org.julakali.powertrip.shared.resources.nav_retry
import org.julakali.powertrip.shared.resources.nav_stops

/** What sits on the home map during a drive, beside Ferrostar's own cards: mute and the camera's buttons under the turn card, "charge now", and what the route is up to. */
@Composable
fun BoxScope.DrivingOverlay(
    sessionState: NavigationSessionState,
    onRetry: () -> Unit,
    /** A tap on the stop's card; `null` on a drive to a charger alone, with no trip to list. */
    onShowStops: (() -> Unit)?,
    /** The drive rests at a charger: its card takes the place of guidance. */
    atStop: StopReached? = null,
    /** When charging at [atStop] is through, on the clock. */
    chargingUntil: String? = null,
    onContinue: () -> Unit = {},
    onEnd: () -> Unit = {},
    onChargeNow: () -> Unit = {},
    /** The camera left the driver. */
    canRecenter: Boolean = false,
    onRecenter: () -> Unit = {},
    /** There is a route, and the map isn't showing all of it. */
    canShowRoute: Boolean = false,
    onShowRoute: () -> Unit = {},
    /** `null` when nothing speaks. */
    muted: Boolean? = null,
    onToggleMute: () -> Unit = {},
    /** Where the turn card ends. */
    controlsTop: Dp = 0.dp,
) {
    val atEndEdge = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)).padding(end = 16.dp)
    if (atStop != null) {
        StopReachedCard(
            atStop, chargingUntil, onContinue, onEnd,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(vertical = 8.dp),
            onShowStops = onShowStops,
        )
        return
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.align(Alignment.TopEnd).padding(top = controlsTop).then(atEndEdge),
    ) {
        // All four keep their place; one that would change nothing is dimmed.
        RoundControl(
            rememberVectorPainter(if (muted == true) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp),
            stringResource(if (muted == true) Res.string.nav_unmute else Res.string.nav_mute),
            onToggleMute,
            enabled = muted != null,
        )
        RoundControl(painterResource(R.drawable.ic_near_me), stringResource(Res.string.map_my_location), onRecenter, enabled = canRecenter)
        RoundControl(painterResource(R.drawable.ic_route), stringResource(Res.string.nav_show_route), onShowRoute, enabled = canShowRoute)
        // One tap to the nearest chargers, for when the plan's next stop is too far after all.
        RoundControl(painterResource(R.drawable.ic_battery), stringResource(Res.string.home_pill_charge_now), onChargeNow)
    }
    SessionNotice(sessionState, onRetry, Modifier.align(Alignment.Center))
    if (sessionState is NavigationSessionState.Navigating && sessionState.routeOutdated) {
        OutdatedRouteNotice(sessionState.rerouting, onRetry, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun RoundControl(icon: Painter, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = if (enabled) 6.dp else 2.dp,
        modifier = Modifier.size(48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else DISABLED_ALPHA),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** The stop is reached: what to charge, and the way on. Driving off does the same as the button. [onEnd] where ending the trip already has its button. */
@Composable
fun StopReachedCard(
    stop: StopReached,
    chargingUntil: String?,
    onContinue: () -> Unit,
    onEnd: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** A tap on the card, where the stops aren't on screen already. */
    onShowStops: (() -> Unit)? = null,
) {
    val showStops = stringResource(Res.string.nav_stops)
    AppCard(
        modifier = modifier.padding(horizontal = 16.dp).widthIn(max = 480.dp)
            .then(if (onShowStops != null) Modifier.semantics { onClick(label = showStops, action = null) } else Modifier),
        onClick = onShowStops,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Text(stringResource(Res.string.nav_stop_reached), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stop.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                stop.place?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val chargeTo = stop.chargeToPercent
            if (chargeTo != null && chargingUntil != null) {
                Text(stringResource(Res.string.nav_charge_until, chargeTo.roundToInt(), chargingUntil), style = MaterialTheme.typography.bodyLarge.tabular)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                if (onEnd != null) {
                    TextButton(onClick = onEnd, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                        Text(stringResource(Res.string.active_route_end))
                    }
                }
                Button(onClick = onContinue, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.nav_continue)) }
            }
        }
    }
}

/** The old route is still guided, so this stays off the road ahead and can be sent away. */
@Composable
private fun OutdatedRouteNotice(rerouting: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    var dismissed by remember(rerouting) { mutableStateOf(false) }
    if (dismissed) return
    val colors = MaterialTheme.colorScheme
    Snackbar(
        // The app's snackbar colours, not Material's inverse ones.
        containerColor = colors.surface,
        contentColor = colors.onSurface,
        dismissActionContentColor = colors.onSurfaceVariant,
        action = {
            if (rerouting) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(end = 12.dp).size(20.dp))
            } else {
                TextButton(onClick = onRetry, colors = ButtonDefaults.textButtonColors(contentColor = colors.primary)) {
                    Text(stringResource(Res.string.nav_retry))
                }
            }
        },
        dismissAction = {
            IconButton(onClick = { dismissed = true }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(Res.string.nav_dismiss))
            }
        },
        // Above the drive's bar at the bottom.
        modifier = modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 112.dp),
    ) {
        Text(stringResource(Res.string.nav_reroute_failed))
    }
}

/** What the map can't say itself: the route is still on its way, or didn't come. */
@Composable
private fun SessionNotice(state: NavigationSessionState, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val message = when (state) {
        NavigationSessionState.FindingRoute -> Res.string.nav_finding_route
        NavigationSessionState.NoPosition -> Res.string.nav_no_position
        NavigationSessionState.NoRoute -> Res.string.nav_no_route
        NavigationSessionState.Idle, is NavigationSessionState.Navigating -> return
    }
    val waiting = state == NavigationSessionState.FindingRoute || state == NavigationSessionState.NoPosition
    // Clear of the stops tab at the edge.
    AppCard(modifier = modifier.navigationBarsPadding().padding(horizontal = 64.dp).widthIn(max = 320.dp)) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(20.dp),
        ) {
            if (waiting) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                Text(stringResource(message), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Button(onClick = onRetry, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.nav_retry)) }
            }
        }
    }
}
