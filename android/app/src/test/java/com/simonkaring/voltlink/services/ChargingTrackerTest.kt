package com.simonkaring.voltlink.services

import com.simonkaring.voltlink.core.telemetry.ChargingSessionMath
import com.simonkaring.voltlink.core.telemetry.TelemetrySnapshot
import com.simonkaring.voltlink.data.ChargingSessionRecord
import com.simonkaring.voltlink.data.ChargingSessionStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ChargingTrackerTest {
    private class FakeChargingSessionStore : ChargingSessionStore {
        private val _sessions = MutableStateFlow<List<ChargingSessionRecord>>(emptyList())
        override val chargingSessions: StateFlow<List<ChargingSessionRecord>> = _sessions.asStateFlow()

        val saved = mutableListOf<ChargingSessionRecord>()
        var failWrites = false
        var writeDelayMs = 0L
        var deleteCalls = 0

        override suspend fun saveChargingSession(session: ChargingSessionRecord, refreshHistory: Boolean) {
            kotlinx.coroutines.delay(writeDelayMs)
            check(!failWrites) { "disk full" }
            saved.removeAll { it.id == session.id }
            saved += session
            _sessions.value = saved.toList()
        }

        override suspend fun deleteChargingSession(id: String) {
            deleteCalls++
            _sessions.value = _sessions.value.filterNot { it.id == id }
        }
    }

    private val testScope = TestScope()
    private val store = FakeChargingSessionStore()
    private val tracker = ChargingTracker(testScope, store)
    private val start = Instant.parse("2026-10-25T10:00:00Z")

    private fun snapshot(
        at: Instant,
        charging: Boolean,
        soc: Double = 50.0,
        power: Double = 10.0,
    ) = TelemetrySnapshot(
        timestamp = at,
        speedKmH = 0.0,
        speedUpdatedAt = at,
        isCharging = charging,
        chargePowerKW = if (charging) power else 0.0,
        stateOfChargePct = soc,
    )

    @Test
    fun `checkpoint survives process loss and disconnect retries the final write`() = testScope.runTest {
        var notifications = 0
        tracker.onSessionFinished = { notifications++ }
        tracker.onTelemetry(snapshot(start, true), 80.0)
        tracker.onTelemetry(snapshot(start.plusSeconds(60), true), 80.0)
        testScheduler.runCurrent()
        val restored = ChargingTracker(testScope, store).history.value.single()
        assertEquals(start.plusSeconds(60), restored.endTime)
        assertTrue(restored.totalKWhDelivered > 0)
        assertEquals(0, notifications)
        tracker.onTelemetry(snapshot(start.plusSeconds(75), true), 80.0)
        store.failWrites = true
        store.writeDelayMs = 1_000
        tracker.onDisconnected()
        tracker.deleteSession(restored.id)
        assertEquals(0, store.deleteCalls)
        testScheduler.advanceUntilIdle()
        assertNotNull(tracker.state.value.error)
        assertEquals(0, notifications)
        store.failWrites = false
        tracker.retrySaving()
        testScheduler.advanceUntilIdle()
        assertNull(tracker.state.value.error)
        assertEquals(1, notifications)
        assertEquals(start.plusSeconds(75), store.saved.single().endTime)
        assertEquals(restored.id, store.saved.single().id)
    }

    @Test
    fun `short charging blip does not create a session`() = testScope.runTest {
        tracker.onTelemetry(snapshot(start, charging = true), targetPercent = 80.0)
        tracker.onTelemetry(snapshot(start.plusSeconds(30), charging = true), targetPercent = 80.0)
        assertNull(tracker.state.value.current)

        tracker.onTelemetry(snapshot(start.plusSeconds(40), charging = false), targetPercent = 80.0)
        testScheduler.advanceUntilIdle()
        assertNull(tracker.state.value.current)
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun `sustained charge starts a session and closes after the gap`() = testScope.runTest {
        tracker.onTelemetry(snapshot(start, charging = true, soc = 50.0), targetPercent = 80.0)
        tracker.onTelemetry(snapshot(start.plusSeconds(60), charging = true, soc = 51.0), targetPercent = 80.0)

        val session = tracker.state.value.current
        assertNotNull(session)
        assertEquals(start, session!!.startTime)

        // 90 s without charging closes the session.
        tracker.onTelemetry(snapshot(start.plusSeconds(150), charging = false, soc = 51.0), targetPercent = 80.0)
        testScheduler.advanceUntilIdle()

        assertNull(tracker.state.value.current)
        assertEquals(1, store.saved.size)
        assertEquals(start, store.saved.first().startTime)
    }

    @Test
    fun `curve samples stop at the cap`() = testScope.runTest {
        tracker.onTelemetry(snapshot(start, charging = true), targetPercent = 80.0)
        for (step in 1..800) {
            tracker.onTelemetry(
                snapshot(
                    start.plusSeconds(step * 30L),
                    charging = true,
                    soc = 50.0 + step * 0.05,
                ),
                targetPercent = 80.0,
            )
        }

        val session = tracker.state.value.current
        assertNotNull(session)
        assertEquals(ChargingSessionMath.maxCurveSamples, session!!.samples.size)
    }

    @Test
    fun `demo charge never requests a location`() = testScope.runTest {
        var locationCalls = 0
        val demoTracker = ChargingTracker(testScope, store) {
            locationCalls++
            LocationFix(start, 1.0, 1.0, 0.0, 0.0, 1f)
        }
        demoTracker.setDemoMode(true)
        demoTracker.onTelemetry(snapshot(start, charging = true), targetPercent = 80.0)
        demoTracker.onTelemetry(snapshot(start.plusSeconds(60), charging = true), targetPercent = 80.0)

        assertNotNull(demoTracker.state.value.current)
        assertEquals(0, locationCalls)
    }

    @Test
    fun `active and failed sessions cannot be deleted while writes are possible`() = testScope.runTest {
        tracker.onTelemetry(snapshot(start, true), 80.0)
        tracker.onTelemetry(snapshot(start.plusSeconds(60), true), 80.0)
        val activeId = tracker.state.value.current!!.id
        tracker.deleteSession(activeId)
        assertEquals(0, store.deleteCalls)

        store.failWrites = true
        tracker.onDisconnected()
        testScheduler.runCurrent()
        assertNotNull(tracker.state.value.error)
        tracker.deleteSession(activeId)
        testScheduler.runCurrent()
        assertEquals(0, store.deleteCalls)
    }

    @Test
    fun `target notification flag waits for a confirmed session and resets per session`() = testScope.runTest {
        tracker.onTelemetry(snapshot(start, true, soc = 81.0), 80.0)
        assertTrue(!tracker.state.value.lastCompletedTargetReached)
        tracker.onTelemetry(snapshot(start.plusSeconds(60), true, soc = 81.0), 80.0)
        assertTrue(tracker.state.value.lastCompletedTargetReached)
        val sessionId = tracker.state.value.current!!.id
        tracker.onTelemetry(snapshot(start.plusSeconds(70), false, soc = 81.0), 80.0)
        tracker.onTelemetry(snapshot(start.plusSeconds(75), true, soc = 82.0), 80.0)
        assertEquals(sessionId, tracker.state.value.current!!.id)
        assertTrue(tracker.state.value.lastCompletedTargetReached)

        tracker.onTelemetry(snapshot(start.plusSeconds(165), false, soc = 82.0), 80.0)
        tracker.onTelemetry(snapshot(start.plusSeconds(200), true, soc = 70.0), 80.0)
        tracker.onTelemetry(snapshot(start.plusSeconds(260), true, soc = 70.0), 80.0)
        assertTrue(!tracker.state.value.lastCompletedTargetReached)
    }
}
