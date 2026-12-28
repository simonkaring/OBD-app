package com.simonkaring.voltlink.core.telemetry

import java.time.Duration
import java.time.Instant
import uniffi.voltlink_core.chargingAveragePowerKw

/** Session arithmetic shared by the live charging card and the stored record. */
object ChargingSessionMath {
    /**
     * Delivered energy over elapsed time — the figure a charger reports too. `null` until
     * positive energy and enough time have accumulated, so callers keep the last known value.
     * The ratio is computed by the shared Rust core.
     */
    fun averagePowerKW(energyKWh: Double, start: Instant, end: Instant): Double? {
        val elapsedSeconds = Duration.between(start, end).toMillis() / 1000.0
        return chargingAveragePowerKw(energyKWh, elapsedSeconds)
    }
}
