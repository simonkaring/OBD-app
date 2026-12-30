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

        override suspend fun saveChargingSession(session: ChargingSessionRecord) {
            saved += session
            _sessions.value = _sessions.value + session
        }

        override suspend fun deleteChargingSession(id: String) {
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
}
