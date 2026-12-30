package com.simonkaring.voltlink.services

import com.simonkaring.voltlink.core.telemetry.ChargingCurveSample
import com.simonkaring.voltlink.core.telemetry.ChargingSessionMath
import com.simonkaring.voltlink.core.telemetry.ChargingTimeEstimator
import com.simonkaring.voltlink.core.telemetry.TelemetrySnapshot
import com.simonkaring.voltlink.data.ChargingSample
import com.simonkaring.voltlink.data.ChargingSessionRecord
import com.simonkaring.voltlink.data.ChargingSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/**
 * Records charging sessions from the telemetry stream and projects time-to-target by
 * integrating the session's own power curve. Port of the iOS `ChargingTrackingManager` +
 * `ChargingSessionTracker`.
 */
class ChargingTracker(
    private val scope: CoroutineScope,
    private val store: ChargingSessionStore,
    /** Optional last-known position; never prompts, and returning null just omits the fix. */
    private val locationProvider: (() -> LocationFix?)? = null,
) {
    data class State(
        val current: ChargingSessionRecord? = null,
        val isCharging: Boolean = false,
        val secondsToTarget: Double? = null,
        val targetPercent: Double = 80.0,
        val lastCompletedTargetReached: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val history: StateFlow<List<ChargingSessionRecord>> get() = store.chargingSessions

    /**
     * A simulated session drives the live card but never reaches the history database.
     * Switching sources closes an in-flight session under the mode it was started in.
     */
    var isDemoMode: Boolean = false
        private set

    fun setDemoMode(enabled: Boolean) {
        if (enabled == isDemoMode) return
        _state.value.current?.let { session ->
            if (enabled) closeSession(session, Instant.now()) else discardSession()
        }
        pendingChargeStart = null
        isDemoMode = enabled
    }

    /** Called with the saved session when a real charge finishes; never for demo or artifacts. */
    var onSessionFinished: ((ChargingSessionRecord) -> Unit)? = null

    private var capacityKWh = 66.5
    private var lastUpdate: Instant? = null
    private var lastSampleAt: Instant? = null
    private var lastChargingAt: Instant? = null
    private var chargedKWh = 0.0
    private var targetReachedNotified = false
    /** First charging observation while waiting for the confirmation window. */
    private var pendingChargeStart: Pair<Instant, Double>? = null

    fun updateCapacity(kWh: Double) {
        if (kWh > 0) capacityKWh = kWh
    }

    /** Feeds a telemetry snapshot; starts, updates and closes sessions as charging changes. */
    fun onTelemetry(snapshot: TelemetrySnapshot, targetPercent: Double) {
        val now = snapshot.timestamp
        val charging = ChargingSessionMath.isActivelyCharging(
            snapshot.isCharging,
            snapshot.hasFreshSpeed,
            snapshot.speedKmH,
        )
        val session = _state.value.current

        if (charging) {
            lastChargingAt = now
            if (session == null) {
                if (pendingChargeStart == null) {
                    pendingChargeStart = now to snapshot.stateOfChargePct
                }
                val pending = pendingChargeStart
                if (pending != null && ChargingSessionMath.confirmationReady(
                        isDemoMode,
                        pending.first.toEpochMilli(),
                        now.toEpochMilli(),
                    )
                ) {
                    startSession(snapshot, startedAt = pending.first, startSocPct = pending.second, now = now)
                    pendingChargeStart = null
                }
            } else {
                updateSession(session, snapshot, now)
            }
            val seconds = ChargingTimeEstimator.secondsToTarget(
                currentSoc = snapshot.stateOfChargePct,
                targetSoc = targetPercent,
                currentPowerKW = snapshot.chargePowerKW,
                capacityKWh = capacityKWh,
                observedCurve = _state.value.current?.samples.orEmpty().map { ChargingCurveSample(it.socPct, it.powerKW) },
            )
            val reached = snapshot.stateOfChargePct >= targetPercent - 0.01
            _state.value = _state.value.copy(
                isCharging = true,
                secondsToTarget = seconds,
                targetPercent = targetPercent,
                lastCompletedTargetReached = if (reached && !targetReachedNotified) {
                    targetReachedNotified = true
                    true
                } else {
                    _state.value.lastCompletedTargetReached
                },
            )
        } else {
            pendingChargeStart = null
            val last = lastChargingAt
            val ended = last != null && Duration.between(last, now).seconds >= 90
            if (session != null && ended) {
                closeSession(session, now)
            }
            if (_state.value.isCharging) {
                _state.value = _state.value.copy(isCharging = false, secondsToTarget = null)
            }
        }
        lastUpdate = now
    }

    fun deleteSession(id: String) {
        scope.launch { store.deleteChargingSession(id) }
    }

    private fun startSession(snapshot: TelemetrySnapshot, startedAt: Instant, startSocPct: Double, now: Instant) {
        chargedKWh = 0.0
        targetReachedNotified = false
        lastSampleAt = null
        // Integration starts at the backdated first observation so the confirmation window's
        // energy is included in the first update.
        lastUpdate = startedAt
        val fix = runCatching { locationProvider?.invoke() }.getOrNull()?.takeIf { it.hasValidCoordinate }
        val session = ChargingSessionRecord(
            startTime = startedAt,
            startSocPct = startSocPct,
            endSocPct = snapshot.stateOfChargePct,
            locationName = if (snapshot.chargePowerKW > ChargingTimeEstimator.DC_POWER_THRESHOLD_KW) {
                "DC Fast Charger"
            } else {
                "AC Charger"
            },
            latitude = fix?.latitude,
            longitude = fix?.longitude,
            startBatteryTempC = snapshot.batteryTempC.takeIf(::plausibleBatteryTemp),
            startRangeKm = snapshot.vehicleRangeKm?.takeIf(::plausibleRange),
        )
        _state.value = _state.value.copy(current = session, isCharging = true)
        updateSession(session, snapshot, now)
    }

    private fun updateSession(session: ChargingSessionRecord, snapshot: TelemetrySnapshot, now: Instant) {
        val power = snapshot.chargePowerKW.coerceAtLeast(0.0)
        lastUpdate?.let { last ->
            val seconds = Duration.between(last, now).toMillis() / 1000.0
            chargedKWh += ChargingSessionMath.energyIncrementKWh(power, seconds)
        }
        lastUpdate = now

        val newSamples = session.samples.toMutableList()
        val shouldSample = ChargingSessionMath.curveSampleDue(
            lastSocPct = newSamples.lastOrNull()?.socPct,
            lastAtMillis = lastSampleAt?.toEpochMilli(),
            socPct = snapshot.stateOfChargePct,
            nowMillis = now.toEpochMilli(),
            minIntervalSeconds = 30.0,
        )
        if (shouldSample && newSamples.size < ChargingSessionMath.maxCurveSamples) {
            lastSampleAt = now
            newSamples += ChargingSample(now, snapshot.stateOfChargePct, power)
        }

        val updated = session.copy(
            endSocPct = snapshot.stateOfChargePct,
            totalKWhDelivered = chargedKWh,
            peakPowerKW = maxOf(session.peakPowerKW, power),
            averagePowerKW = ChargingSessionMath.averagePowerKW(chargedKWh, session.startTime, now)
                ?: session.averagePowerKW,
            endBatteryTempC = snapshot.batteryTempC.takeIf(::plausibleBatteryTemp)
                ?: session.endBatteryTempC,
            endRangeKm = snapshot.vehicleRangeKm?.takeIf(::plausibleRange) ?: session.endRangeKm,
            samples = newSamples,
        )
        _state.value = _state.value.copy(current = updated)
    }

    private fun closeSession(session: ChargingSessionRecord, now: Instant) {
        val end = lastChargingAt ?: now
        // The class is decided by what the session actually drew, not by its first reading.
        val isDC = session.peakPowerKW > ChargingTimeEstimator.DC_POWER_THRESHOLD_KW
        val finished = session.copy(
            endTime = end,
            averagePowerKW = ChargingSessionMath.averagePowerKW(chargedKWh, session.startTime, end)
                ?: session.averagePowerKW,
            isDC = isDC,
            locationName = if (isDC) "DC Fast Charger" else "AC Charger",
        )
        if (!isDemoMode && !isTrivial(finished)) {
            scope.launch {
                store.saveChargingSession(finished)
                onSessionFinished?.invoke(finished)
            }
        }
        discardSession()
    }

    /** A session this short that delivered almost nothing cannot be a real charge. */
    private fun isTrivial(session: ChargingSessionRecord): Boolean {
        val end = session.endTime ?: return false
        return ChargingSessionMath.isTrivial(
            Duration.between(session.startTime, end).toMillis() / 1000.0,
            session.totalKWhDelivered,
        )
    }

    private fun plausibleBatteryTemp(value: Double): Boolean =
        ChargingSessionMath.batteryTempPlausible(value)

    private fun plausibleRange(value: Double?): Boolean =
        ChargingSessionMath.rangePlausible(value)

    private fun discardSession() {
        _state.value = _state.value.copy(current = null, isCharging = false, secondsToTarget = null)
        lastUpdate = null
        lastChargingAt = null
        pendingChargeStart = null
    }

    companion object {
        /** Charging must be observed this long before a session starts (same as iOS). */
        const val START_CONFIRMATION_SECONDS = 60L
        /** A shorter session that delivered almost no energy is a detection artifact. */
        const val MINIMUM_RETAINED_SESSION_DURATION_SECONDS = 60L
        const val MINIMUM_RETAINED_SESSION_ENERGY_KWH = 0.5
        /** Curve points stop growing at 12 hours of one-per-minute samples. */
        const val MAX_CURVE_SAMPLES = 720
    }
}
