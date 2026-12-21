package org.julakali.powertrip.android.phone

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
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

/** What sits on the home map during a drive, beside Ferrostar's own cards: the way to the stops, and what the route is up to. */
@Composable
fun BoxScope.DrivingOverlay(sessionState: NavigationSessionState, onRetry: () -> Unit, onShowStops: () -> Unit) {
    StopsHandle(onClick = onShowStops, modifier = Modifier.align(Alignment.CenterStart))
    SessionNotice(sessionState, onRetry, Modifier.align(Alignment.Center))
    if (sessionState is NavigationSessionState.Navigating && sessionState.routeOutdated) {
        OutdatedRouteNotice(sessionState.rerouting, onRetry, Modifier.align(Alignment.BottomCenter))
    }
}

/** The trip's stops, one tap from the map. */
@Composable
private fun StopsHandle(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 3.dp,
        // The system's back swipe owns this edge otherwise.
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
            .systemGestureExclusion()
            .size(width = 48.dp, height = 96.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                Icons.AutoMirrored.Filled.FormatListBulleted,
                contentDescription = stringResource(Res.string.nav_stops),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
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
        // Above Ferrostar's trip progress at the bottom.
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
