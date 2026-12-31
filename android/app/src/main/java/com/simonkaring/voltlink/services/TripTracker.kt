package com.simonkaring.voltlink.services

import com.simonkaring.voltlink.core.telemetry.TelemetrySnapshot
import com.simonkaring.voltlink.core.telemetry.TripMath
import com.simonkaring.voltlink.data.TripHistoryStore
import com.simonkaring.voltlink.data.TripRecord
import com.simonkaring.voltlink.data.TripSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/**
 * Records trips from the telemetry stream: integrates energy and distance, keeps one route
 * sample per second, and auto-starts/stops around a configurable stationary countdown.
 */
class TripTracker(
    private val scope: CoroutineScope,
    private val store: TripHistoryStore,
    private val clock: () -> Instant = Instant::now,
) {
    data class State(
        val current: TripRecord? = null,
        val isRecording: Boolean = false,
        val averageConsumption: Double? = null,
        val stationarySecondsRemaining: Int? = null,
        val isAutoTripEnabled: Boolean = true,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    var autoStopDelaySeconds: Int = 120
        set(value) {
            field = value.coerceAtLeast(30)
        }

    private var lastSampleTime: Instant? = null
    private var lastStoredSampleAt: Instant? = null
    private var lastSaveAt: Instant? = null
    private var samples = mutableListOf<TripSample>()
    private var stationaryJob: Job? = null
    private var stationarySince: Instant? = null
    private var speedTotal = 0.0
    private var speedCount = 0

    /** Samples already written to the database for the current trip. */
    private var persistedSamples = 0

    /** A downsample invalidated the stored rows; the next save replaces them instead of appending. */
    private var rewriteSamples = false

    private var progressSave: Job? = null
    private val unsaved = mutableMapOf<String, TripRecord>()
    private val pendingFinishedWrites = mutableSetOf<String>()

    val history: StateFlow<List<TripRecord>> get() = store.trips

    /**
     * Simulated driving is never persisted: the history database holds measured trips only.
     * Switching sources closes an in-flight recording under the mode it was started in.
     */
    var isDemoMode: Boolean = false
        private set

    fun setDemoMode(enabled: Boolean) {
        if (enabled == isDemoMode) return
        stop(_state.value.current?.endSocPct ?: 0.0)
        isDemoMode = enabled
    }

    fun setAutoTrips(enabled: Boolean) {
        _state.value = _state.value.copy(isAutoTripEnabled = enabled)
        if (!enabled) resetStationary()
    }

    fun start(startSoc: Double, vehicleName: String) {
        if (_state.value.current != null) return
        val trip = TripRecord(
            startTime = clock(),
            startSocPct = startSoc,
            endSocPct = startSoc,
            vehicleName = vehicleName,
        )
        samples = mutableListOf()
        persistedSamples = 0
        rewriteSamples = false
        lastSampleTime = null
        lastStoredSampleAt = null
        lastSaveAt = trip.startTime
        speedTotal = 0.0
        speedCount = 0
        resetStationary()
        _state.value = _state.value.copy(current = trip, isRecording = true, averageConsumption = null)
    }

    fun stop(endSoc: Double) {
        val trip = _state.value.current ?: return
        val now = clock()
        val avgSpeed = averageSpeed(trip.startTime, now, trip.distanceKm)
        val finished = trip.copy(
            endTime = now,
            endSocPct = endSoc,
            averageSpeedKmH = avgSpeed,
        )
        // Capture the samples before the next trip can reset the list. Clear the live trip
        // immediately so a new start or auto-start is never blocked by the pending save.
        val sampleCopy = samples
        samples = mutableListOf()
        _state.value = _state.value.copy(current = null, isRecording = false, averageConsumption = null)
        // A demo trip is closed like any other but never written to the history database.
        if (!isDemoMode) saveFinished(finished.copy(samples = sampleCopy))
        resetStationary()
        lastSampleTime = null
    }

    private fun saveFinished(trip: TripRecord) {
        if (!pendingFinishedWrites.add(trip.id)) return
        val checkpoint = progressSave
        scope.launch {
            // A delayed checkpoint must never replace a completed trip.
            try {
                checkpoint?.join()
                store.saveTrip(trip)
                unsaved.remove(trip.id)
                if (unsaved.isEmpty()) _state.value = _state.value.copy(error = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                unsaved[trip.id] = trip
                _state.value = _state.value.copy(error = "Trip history could not be saved: ${e.message}")
            } finally {
                pendingFinishedWrites.remove(trip.id)
            }
        }
    }

    fun retrySaving() {
        unsaved.values.toList().forEach(::saveFinished)
        if (!isDemoMode) _state.value.current?.let { persist(it, clock()) }
    }

    fun deleteTrip(id: String): Boolean {
        if (_state.value.current?.id == id || id in pendingFinishedWrites || id in unsaved) return false
        scope.launch { store.deleteTrip(id) }
        return true
    }

    fun clearAll() {
        if (_state.value.current != null || progressSave?.isActive == true ||
            pendingFinishedWrites.isNotEmpty() || unsaved.isNotEmpty()
        ) return
        scope.launch { store.clearAllTrips() }
    }

    suspend fun loadSamples(tripId: String): List<TripSample> = store.loadTripSamples(tripId)

    /** Feeds a telemetry snapshot into the active trip and the auto start/stop policy. */
    fun process(snapshot: TelemetrySnapshot, vehicleName: String, hasPowerData: Boolean = true) {
        val state = _state.value
        if (state.isRecording) {
            record(snapshot, hasPowerData)
            if (state.isAutoTripEnabled) {
                // A missing speed reading is not "parked": an unarmed countdown must not
                // start on a Bluetooth drop, or a dropped speed PID would end the drive.
                if (TripMath.isStationary(snapshot.isCharging, snapshot.hasFreshSpeed, snapshot.speedKmH)) {
                    startStationaryCountdown(snapshot)
                } else if (snapshot.hasFreshSpeed) {
                    resetStationary()
                }
            }
        } else if (state.isAutoTripEnabled) {
            resetStationary()
            if (TripMath.shouldAutoStart(snapshot.hasFreshSpeed, snapshot.speedKmH, hasPowerData, false)) {
                start(snapshot.stateOfChargePct, vehicleName)
                record(snapshot, hasPowerData)
            }
        }
    }

    private fun startStationaryCountdown(snapshot: TelemetrySnapshot) {
        if (stationarySince == null) stationarySince = Instant.now()
        if (stationaryJob?.isActive == true) return
        stationaryJob = scope.launch {
            while (isActive) {
                val since = stationarySince ?: break
                val elapsed = Duration.between(since, Instant.now()).seconds
                val remaining = TripMath.stationarySecondsRemaining(
                    autoStopDelaySeconds.toLong(),
                    elapsed,
                ).toInt()
                _state.value = _state.value.copy(stationarySecondsRemaining = remaining)
                if (elapsed >= autoStopDelaySeconds) {
                    // Read SoC at fire time; the value captured at countdown start is stale.
                    stop(_state.value.current?.endSocPct ?: snapshot.stateOfChargePct)
                    break
                }
                delay(1_000)
            }
        }
    }

    private fun resetStationary() {
        stationaryJob?.cancel()
        stationaryJob = null
        stationarySince = null
        if (_state.value.stationarySecondsRemaining != null) {
            _state.value = _state.value.copy(stationarySecondsRemaining = null)
        }
    }

    private fun record(snapshot: TelemetrySnapshot, hasPowerData: Boolean) {
        val trip = _state.value.current ?: return
        val now = clock()
        val interval = lastSampleTime?.let { Duration.between(it, now).toMillis() / 1000.0 }
        lastSampleTime = now

        val progress = if (interval == null) {
            TripMath.Progress(trip.distanceKm, trip.totalKWhUsed, trip.totalKWhRecovered ?: 0.0, trip.energyComplete)
        } else {
            TripMath.advance(
                distanceKm = trip.distanceKm,
                kWhUsed = trip.totalKWhUsed,
                kWhRecovered = trip.totalKWhRecovered ?: 0.0,
                energyComplete = trip.energyComplete,
                intervalSeconds = interval,
                speedKmH = snapshot.speedKmH,
                powerKW = snapshot.powerKW,
                hasFreshSpeed = snapshot.hasFreshSpeed,
                hasFreshPower = snapshot.hasFreshPower,
                hasPowerData = hasPowerData,
                isCharging = snapshot.isCharging,
            )
        }

        val sampleDue = lastStoredSampleAt == null || Duration.between(lastStoredSampleAt, now).seconds >= 1
        if (sampleDue && snapshot.speedKmH.isFinite()) {
            speedTotal += snapshot.speedKmH
            speedCount++
        }
        val avgSpeed = averageSpeed(trip.startTime, now, progress.distanceKm)
        val updated = trip.copy(
            distanceKm = progress.distanceKm,
            totalKWhUsed = progress.kWhUsed,
            totalKWhRecovered = progress.kWhRecovered,
            endSocPct = snapshot.stateOfChargePct,
            maxPowerKW = maxOf(trip.maxPowerKW, snapshot.powerKW),
            maxRegenKW = minOf(trip.maxRegenKW, snapshot.powerKW),
            averageSpeedKmH = avgSpeed,
            energyComplete = progress.energyComplete,
        )
        val consumption = if (updated.energyComplete && hasPowerData && updated.distanceKm > 0.1) {
            updated.efficiencyKWhPer100Km
        } else {
            null
        }
        _state.value = _state.value.copy(current = updated, averageConsumption = consumption)

        if (sampleDue) {
            lastStoredSampleAt = now
            // A recent fix gives the sample its route coordinate; without one it stays 0/0 and
            // the CSV column is blank, exactly like the iOS recorder before a fix arrives.
            val fix = if (isDemoMode) null else TripLocation.fixFor(now)
            if (samples.size >= MAX_SAMPLES) {
                // Four hours at 1 Hz. Thinning the route in place keeps the whole drive in the
                // export at half the density, and forces one full rewrite of the stored rows.
                samples = samples.filterIndexed { index, _ -> index % 2 == 0 }.toMutableList()
                persistedSamples = 0
                rewriteSamples = true
            }
            samples += TripSample(
                timestamp = now,
                latitude = fix?.latitude ?: 0.0,
                longitude = fix?.longitude ?: 0.0,
                speedKmH = snapshot.speedKmH,
                powerKW = snapshot.powerKW,
                socPct = snapshot.stateOfChargePct,
                batteryTempC = snapshot.batteryTempC,
            )
        }
        if (!isDemoMode && Duration.between(lastSaveAt, now).seconds >= 30) persist(updated, now)
    }

    /**
     * Saves the in-progress trip and only the samples recorded since the last save. Rewriting
     * the whole list every 30 s meant re-inserting every sample already in the database.
     */
    private fun persist(trip: TripRecord, now: Instant) {
        if (progressSave?.isActive == true) return
        lastSaveAt = now
        val source = samples
        val count = source.size
        val replace = rewriteSamples
        val payload = if (replace) samples.toList() else samples.drop(persistedSamples)
        progressSave = scope.launch {
            try {
                if (replace) store.saveTrip(trip, payload) else store.saveTripProgress(trip, payload)
                if (samples === source) {
                    persistedSamples = count
                    rewriteSamples = false
                    if (unsaved.isEmpty()) _state.value = _state.value.copy(error = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = "Trip progress could not be saved: ${e.message}")
            }
        }
    }

    private fun averageSpeed(startTime: Instant, endTime: Instant, distanceKm: Double): Double {
        if (speedCount > 0) return speedTotal / speedCount
        val hours = Duration.between(startTime, endTime).toMillis() / 3_600_000.0
        return if (hours > 0.0) distanceKm / hours else 0.0
    }

    private companion object {
        /** One sample per second for four hours; past that the route is thinned in place. */
        const val MAX_SAMPLES = 14_400
    }
}
