package com.simonkaring.voltlink.services

import com.simonkaring.voltlink.core.telemetry.TelemetrySnapshot
import com.simonkaring.voltlink.data.TripHistoryStore
import com.simonkaring.voltlink.data.TripRecord
import com.simonkaring.voltlink.data.TripSample
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class TripTrackerTest {

    private class FakeTripHistoryStore : TripHistoryStore {
        private val _trips = MutableStateFlow<List<TripRecord>>(emptyList())
        override val trips: StateFlow<List<TripRecord>> = _trips.asStateFlow()

        val savedTrips = mutableListOf<Pair<TripRecord, List<TripSample>>>()
        var failWrites = false
        var progressDelayMs = 0L
        var writeDelayMs = 0L
        var deleteCalls = 0

        override suspend fun saveTrip(trip: TripRecord, samples: List<TripSample>) {
            kotlinx.coroutines.delay(writeDelayMs)
            check(!failWrites) { "disk full" }
            savedTrips.removeAll { it.first.id == trip.id }
            savedTrips += trip to samples
            _trips.value = _trips.value + trip
        }

        override suspend fun saveTripProgress(trip: TripRecord, newSamples: List<TripSample>) {
            kotlinx.coroutines.delay(progressDelayMs)
            check(!failWrites) { "disk full" }
            val existing = savedTrips.indexOfFirst { it.first.id == trip.id }
            if (existing >= 0) {
                val current = savedTrips[existing]
                savedTrips[existing] = trip to (current.second + newSamples)
            } else {
                savedTrips += trip to newSamples
            }
        }

        override suspend fun deleteTrip(id: String) {
            deleteCalls++
            savedTrips.removeAll { it.first.id == id }
            _trips.value = _trips.value.filterNot { it.id == id }
        }

        override suspend fun clearAllTrips() {
            savedTrips.clear()
            _trips.value = emptyList()
        }

        override suspend fun loadTripSamples(tripId: String): List<TripSample> =
            savedTrips.firstOrNull { it.first.id == tripId }?.second ?: emptyList()
    }

    private val testScope = TestScope()
    private val fakeStore = FakeTripHistoryStore()
    private val tracker = TripTracker(testScope, fakeStore)

    @Test
    fun stopWaitsForOutstandingCheckpoint() = testScope.runTest {
        var now = Instant.now()
        val recorder = TripTracker(testScope, fakeStore) { now }
        fakeStore.progressDelayMs = 500
        recorder.start(80.0, "EQA")
        now = now.plusSeconds(30)
        recorder.process(TelemetrySnapshot(), "EQA")
        testScheduler.runCurrent()
        recorder.stop(75.0)
        testScheduler.advanceUntilIdle()
        val (trip, samples) = fakeStore.savedTrips.single()
        assertEquals(now, trip.endTime)
        assertEquals(1, samples.size)
    }

    @Test
    fun failedProgressAndStopKeepSamplesForRetry() = testScope.runTest {
        var now = Instant.now()
        val recorder = TripTracker(testScope, fakeStore) { now }
        recorder.start(80.0, "EQA")
        val reading = TelemetrySnapshot(speedKmH = 40.0)
        recorder.process(reading, "EQA")
        now = now.plusSeconds(30)
        fakeStore.failWrites = true
        recorder.process(reading, "EQA")
        testScheduler.runCurrent()
        assertNotNull(recorder.state.value.error)
        fakeStore.failWrites = false
        now = now.plusSeconds(30)
        recorder.process(reading, "EQA")
        testScheduler.runCurrent()
        assertEquals(3, fakeStore.savedTrips.single().second.size)
        fakeStore.failWrites = true
        recorder.stop(75.0)
        testScheduler.runCurrent()
        assertNotNull(recorder.state.value.error)
        val failedTripId = fakeStore.savedTrips.single().first.id
        recorder.deleteTrip(failedTripId)
        recorder.clearAll()
        testScheduler.runCurrent()
        assertEquals(0, fakeStore.deleteCalls)
        fakeStore.failWrites = false
        recorder.retrySaving()
        testScheduler.runCurrent()
        assertNull(recorder.state.value.error)
        assertEquals(now, fakeStore.savedTrips.single().first.endTime)
        assertEquals(3, fakeStore.savedTrips.single().second.size)
    }

    @Test
    fun manualTripStartAndStopCalculatesAverageSpeed() = testScope.runTest {
        tracker.start(startSoc = 90.0, vehicleName = "EQA 250")
        assertTrue(tracker.state.value.isRecording)
        assertEquals(90.0, tracker.state.value.current!!.startSocPct, 0.01)

        val now = Instant.now()
        val snap1 = TelemetrySnapshot(
            speedKmH = 60.0,
            speedUpdatedAt = now,
            powerKW = 20.0,
            powerUpdatedAt = now,
            stateOfChargePct = 89.0,
        )
        tracker.process(snap1, vehicleName = "EQA 250")

        Thread.sleep(50) // advance time slightly

        val now2 = Instant.now()
        val snap2 = TelemetrySnapshot(
            speedKmH = 80.0,
            speedUpdatedAt = now2,
            powerKW = 25.0,
            powerUpdatedAt = now2,
            stateOfChargePct = 88.0,
        )
        tracker.process(snap2, vehicleName = "EQA 250")

        tracker.stop(endSoc = 88.0)
        testScheduler.advanceUntilIdle()

        assertFalse(tracker.state.value.isRecording)
        assertNull(tracker.state.value.current)
        assertEquals(1, fakeStore.savedTrips.size)

        val (savedTrip, savedSamples) = fakeStore.savedTrips.first()
        assertEquals(88.0, savedTrip.endSocPct, 0.01)
        assertNotNull(savedTrip.endTime)
        // Average speed must not be 0.0 when samples with speed were recorded
        assertTrue("Average speed should be greater than 0, was ${savedTrip.averageSpeedKmH}", savedTrip.averageSpeedKmH > 0.0)
    }

    @Test
    fun autoStartsWhenSpeedExceedsFiveKmH() = testScope.runTest {
        tracker.setAutoTrips(true)

        val now = Instant.now()
        val slowSnap = TelemetrySnapshot(speedKmH = 2.0, speedUpdatedAt = now, stateOfChargePct = 85.0)
        tracker.process(slowSnap, vehicleName = "EQA 250")
        assertFalse(tracker.state.value.isRecording)

        val fastSnap = TelemetrySnapshot(speedKmH = 15.0, speedUpdatedAt = now, stateOfChargePct = 85.0)
        tracker.process(fastSnap, vehicleName = "EQA 250")
        assertTrue(tracker.state.value.isRecording)
        assertNotNull(tracker.state.value.current)
    }

    @Test
    fun armedAutoStopCountdownSurvivesLostSpeedReading() = testScope.runTest {
        tracker.setAutoTrips(true)
        tracker.autoStopDelaySeconds = 30
        tracker.start(startSoc = 90.0, vehicleName = "EQA 250")

        val parked = TelemetrySnapshot(
            speedKmH = 0.0,
            speedUpdatedAt = Instant.now(),
            stateOfChargePct = 90.0,
        )
        tracker.process(parked, vehicleName = "EQA 250")
        testScheduler.runCurrent()
        assertNotNull(tracker.state.value.stationarySecondsRemaining)

        // Ignition off also cuts adapter power; the car was already seen parked, so the
        // countdown should still be allowed to close the trip.
        tracker.process(TelemetrySnapshot(), vehicleName = "EQA 250")
        testScheduler.runCurrent()
        assertNotNull(tracker.state.value.stationarySecondsRemaining)
        assertTrue(tracker.state.value.isRecording)

        tracker.stop(endSoc = 90.0)
        testScheduler.advanceUntilIdle()
    }

    @Test
    fun demoModeDoesNotPersistToStore() = testScope.runTest {
        tracker.setDemoMode(true)
        tracker.start(startSoc = 80.0, vehicleName = "Demo EQA")
        assertTrue(tracker.state.value.isRecording)

        val now = Instant.now()
        val snap = TelemetrySnapshot(speedKmH = 50.0, speedUpdatedAt = now, stateOfChargePct = 79.0)
        tracker.process(snap, vehicleName = "Demo EQA")

        tracker.stop(endSoc = 79.0)
        testScheduler.advanceUntilIdle()

        assertFalse(tracker.state.value.isRecording)
        assertTrue(fakeStore.savedTrips.isEmpty())
    }

    @Test
    fun deleteIsIgnoredForActiveAndPendingTripWrites() = testScope.runTest {
        val recorder = TripTracker(testScope, fakeStore)
        recorder.start(80.0, "EQA")
        val activeId = recorder.state.value.current!!.id
        recorder.deleteTrip(activeId)
        assertEquals(0, fakeStore.deleteCalls)

        fakeStore.writeDelayMs = 1_000
        recorder.stop(79.0)
        assertTrue(fakeStore.savedTrips.isEmpty())
        recorder.deleteTrip(activeId)
        testScheduler.runCurrent()
        assertEquals(0, fakeStore.deleteCalls)
        testScheduler.advanceUntilIdle()
        assertEquals(0, fakeStore.deleteCalls)
    }

    @Test
    fun tripStoresIncompleteEnergyFlag() = testScope.runTest {
        var now = Instant.parse("2026-10-25T10:00:00Z")
        val recorder = TripTracker(testScope, fakeStore) { now }
        recorder.start(80.0, "EQA")
        recorder.process(TelemetrySnapshot(speedKmH = 20.0), "EQA", hasPowerData = false)
        now = now.plusSeconds(10)
        recorder.process(TelemetrySnapshot(speedKmH = 20.0), "EQA", hasPowerData = false)
        recorder.stop(79.0)
        testScheduler.advanceUntilIdle()
        assertFalse(fakeStore.savedTrips.single().first.energyComplete)
    }

    @Test
    fun missingSocDoesNotReplaceLastMeasuredTripSocIncludingZero() = testScope.runTest {
        var now = Instant.parse("2026-10-25T10:00:00Z")
        val recorder = TripTracker(testScope, fakeStore) { now }
        recorder.start(80.0, "EQA")
        recorder.process(
            TelemetrySnapshot(stateOfChargePct = 0.0, socUpdatedAt = now),
            "EQA",
        )
        now = now.plusSeconds(1)
        recorder.process(TelemetrySnapshot(), "EQA")
        recorder.stop()
        testScheduler.advanceUntilIdle()

        assertEquals(0.0, fakeStore.savedTrips.single().first.endSocPct, 0.0)
    }

    @Test
    fun disconnectedGpsCannotAutoStartAndMissingDistanceSourceIsFlagged() = testScope.runTest {
        var now = Instant.parse("2026-10-25T10:00:00Z")
        val recorder = TripTracker(testScope, fakeStore) { now }
        recorder.setAutoTrips(true)
        val walkingGps = TelemetrySnapshot(speedKmH = 5.0, speedUpdatedAt = now)
        recorder.process(walkingGps, "EQA", isVehicleConnected = false)
        assertFalse(recorder.state.value.isRecording)

        recorder.start(80.0, "EQA")
        recorder.process(TelemetrySnapshot(), "EQA", isVehicleConnected = false)
        now = now.plusSeconds(10)
        recorder.process(TelemetrySnapshot(), "EQA", isVehicleConnected = false)
        assertFalse(recorder.state.value.current!!.distanceComplete)
        assertEquals(0.0, recorder.state.value.current!!.distanceKm, 0.0)
        recorder.stop()
        testScheduler.advanceUntilIdle()
        assertFalse(fakeStore.savedTrips.single().first.distanceComplete)
    }

}
