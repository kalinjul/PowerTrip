package org.julakali.powertrip.uitests

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.julakali.powertrip.android.phone.NavigationSession
import org.julakali.powertrip.android.phone.NavigationSessionState
import org.julakali.powertrip.android.phone.TurnByTurnEngine
import org.julakali.powertrip.shared.domain.Fix
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.LocationSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationSessionTest {

    private val hamburg = Fix(LatLon(53.55, 9.99), null, null, 0L)
    private val viaKassel = listOf(LatLon(51.31, 9.48), LatLon(48.137, 11.575))
    private val viaWuerzburg = listOf(LatLon(49.79, 9.95), LatLon(48.137, 11.575))

    private class FakeEngine : TurnByTurnEngine {
        val guided = mutableListOf<List<LatLon>>()
        var failing = false
        var gate: CompletableDeferred<Unit>? = null
        var stopped = 0

        override suspend fun guide(from: Fix, waypoints: List<LatLon>) {
            gate?.await()
            if (failing) error("no route")
            guided += waypoints
        }

        override fun stop() {
            stopped++
        }
    }

    private class FakeLocations(var current: Fix?, private val later: CompletableDeferred<Fix> = CompletableDeferred()) : LocationSource {
        override val updates: Flow<Fix> = flow { emit(later.await()) }

        override suspend fun currentFix(): Fix? = current

        fun fixArrives(fix: Fix) = later.complete(fix)
    }

    private val engine = FakeEngine()
    private val locations = FakeLocations(hamburg)
    private val session = NavigationSession(engine, locations)

    @Test
    fun `a found route is guided along`() = runBlocking {
        session.navigate(viaKassel)

        assertEquals(listOf(viaKassel), engine.guided)
        assertEquals(NavigationSessionState.Navigating(to = viaKassel), session.state.value)
        assertTrue(session.follows(viaKassel))
    }

    @Test
    fun `no route says so, and another try can find one`() = runBlocking {
        engine.failing = true
        session.navigate(viaKassel)
        assertEquals(NavigationSessionState.NoRoute, session.state.value)
        assertFalse(session.follows(viaKassel))

        engine.failing = false
        session.retry()
        assertEquals(NavigationSessionState.Navigating(to = viaKassel), session.state.value)
        assertEquals(listOf(viaKassel), engine.guided)
    }

    @Test
    fun `a re-plan replaces the route under way`() = runBlocking {
        session.navigate(viaKassel)
        assertFalse(session.follows(viaWuerzburg))

        session.navigate(viaWuerzburg)

        assertEquals(listOf(viaKassel, viaWuerzburg), engine.guided)
        assertEquals(NavigationSessionState.Navigating(to = viaWuerzburg), session.state.value)
    }

    @Test
    fun `a re-plan whose route doesn't come keeps the old route, says it is outdated and where it still goes`() = runBlocking {
        session.navigate(viaKassel)
        engine.failing = true

        session.navigate(viaWuerzburg)

        assertEquals(NavigationSessionState.Navigating(routeOutdated = true, to = viaKassel), session.state.value)
        assertFalse("the new stops are still owed a route", session.follows(viaWuerzburg))

        engine.gate = CompletableDeferred()
        val retry = launch(Dispatchers.Unconfined) { session.retry() }
        assertEquals(NavigationSessionState.Navigating(routeOutdated = true, rerouting = true, to = viaKassel), session.state.value)
        assertTrue(session.follows(viaWuerzburg))
        engine.failing = false
        engine.gate?.complete(Unit)
        retry.join()
        assertEquals(listOf(viaKassel, viaWuerzburg), engine.guided)
        assertEquals(NavigationSessionState.Navigating(to = viaWuerzburg), session.state.value)
    }

    @Test
    fun `a route request cut short by the next one doesn't report a failure`() = runBlocking {
        engine.gate = CompletableDeferred()
        val first = launch(Dispatchers.Unconfined) { session.navigate(viaKassel) }
        assertEquals(NavigationSessionState.FindingRoute, session.state.value)
        assertTrue(session.follows(viaKassel))

        first.cancelAndJoin()

        assertEquals(NavigationSessionState.FindingRoute, session.state.value)
    }

    @Test
    fun `without a position navigation waits for the first fix, then starts`() = runBlocking {
        locations.current = null
        val waiting = launch(Dispatchers.Unconfined) { session.navigate(viaKassel) }
        assertEquals(NavigationSessionState.NoPosition, session.state.value)

        locations.fixArrives(hamburg)
        waiting.join()

        assertEquals(NavigationSessionState.Navigating(to = viaKassel), withTimeout(5_000) { session.state.first { it is NavigationSessionState.Navigating } })
        assertEquals(listOf(viaKassel), engine.guided)
    }

    @Test
    fun `stopping ends the guidance`() = runBlocking {
        session.navigate(viaKassel)

        session.stop()

        assertEquals(1, engine.stopped)
        assertEquals(NavigationSessionState.Idle, session.state.value)
        assertFalse(session.follows(viaKassel))
    }
}
