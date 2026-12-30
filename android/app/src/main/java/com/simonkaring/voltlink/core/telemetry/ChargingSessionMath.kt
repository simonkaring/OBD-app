package com.simonkaring.voltlink.core.telemetry

import java.time.Duration
import java.time.Instant
import uniffi.voltlink_core.chargingAveragePowerKw
import uniffi.voltlink_core.chargingBatteryTempPlausible
import uniffi.voltlink_core.chargingConfirmationReady
import uniffi.voltlink_core.chargingCurveMaxSamples
import uniffi.voltlink_core.chargingCurveSampleDue
import uniffi.voltlink_core.chargingEnergyIncrementKwh
import uniffi.voltlink_core.chargingIsActivelyCharging
import uniffi.voltlink_core.chargingRangePlausible
import uniffi.voltlink_core.chargingSessionIsTrivial

/**
 * Charging-session arithmetic and decision rules shared with iOS. Rust decides when a
 * reading is active, when a candidate session is confirmed, when the curve samples and
 * which sessions are detection artifacts; persistence and timers stay native.
 */
object ChargingSessionMath {
    val maxCurveSamples: Int = chargingCurveMaxSamples().toInt()

    /**
     * Delivered energy over elapsed time — the figure a charger reports too. `null` until
     * positive energy and enough time have accumulated, so callers keep the last known value.
     * The ratio is computed by the shared Rust core.
     */
    fun averagePowerKW(energyKWh: Double, start: Instant, end: Instant): Double? {
        val elapsedSeconds = Duration.between(start, end).toMillis() / 1000.0
        return chargingAveragePowerKw(energyKWh, elapsedSeconds)
    }

    /** True when charging is active: the car is not moving, or its speed reading is stale. */
    fun isActivelyCharging(isCharging: Boolean, hasFreshSpeed: Boolean, speedKmH: Double): Boolean =
        chargingIsActivelyCharging(isCharging, hasFreshSpeed, speedKmH)

    /** True when a candidate session has been observed long enough to record. */
    fun confirmationReady(isDemo: Boolean, firstSeenMillis: Long, nowMillis: Long): Boolean =
        chargingConfirmationReady(isDemo, firstSeenMillis, nowMillis)

    /** Energy added by one polling interval, in kilowatt-hours. */
    fun energyIncrementKWh(powerKW: Double, intervalSeconds: Double): Double =
        chargingEnergyIncrementKwh(powerKW, intervalSeconds)

    /** True when the charge curve should take a sample at this state of charge and time. */
    fun curveSampleDue(
        lastSocPct: Double?,
        lastAtMillis: Long?,
        socPct: Double,
        nowMillis: Long,
        minIntervalSeconds: Double,
    ): Boolean = chargingCurveSampleDue(
        lastSocPct,
        lastAtMillis,
        socPct,
        nowMillis,
        minIntervalSeconds,
    )

    /** A session this short that delivered almost nothing cannot be a real charge. */
    fun isTrivial(durationSeconds: Double, energyKWh: Double): Boolean =
        chargingSessionIsTrivial(durationSeconds, energyKWh)

    fun batteryTempPlausible(value: Double): Boolean = chargingBatteryTempPlausible(value)

    fun rangePlausible(value: Double?): Boolean = chargingRangePlausible(value)
}
