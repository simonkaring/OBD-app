package com.simonkaring.voltlink.core.telemetry

import java.time.Instant
import uniffi.voltlink_core.ChargingPowerOutcome
import uniffi.voltlink_core.ChargingPowerSample
import uniffi.voltlink_core.chargingPowerUpdate

/**
 * Estimates charging power from the SoC slope when a profile cannot report pack current or
 * an explicit charge rate. The caller keeps the snapshot and the history window; the window,
 * freshness and plausibility rules live in the shared Rust core.
 */
class ChargingPowerEstimator {
    private var history: List<ChargingPowerSample> = emptyList()

    fun reset() {
        history = emptyList()
    }

    /** Clears an estimate that outlived its SoC reading or must yield to a measured value. */
    fun clear(snapshot: TelemetrySnapshot): TelemetrySnapshot {
        if (snapshot.chargePowerSource != ChargePowerSource.SOC_ESTIMATE) return snapshot
        return snapshot.copy(
            isCharging = false,
            chargePowerKW = 0.0,
            chargePowerUpdatedAt = null,
            chargePowerSource = null,
        )
    }

    /** Drops the history window and the published estimate; true when the snapshot changed. */
    fun invalidate(snapshot: TelemetrySnapshot): Pair<TelemetrySnapshot, Boolean> {
        if (snapshot.chargePowerSource != ChargePowerSource.SOC_ESTIMATE) return snapshot to false
        reset()
        return clear(snapshot) to true
    }

    fun update(
        soc: Double,
        capacityKWh: Double,
        timestamp: Instant,
        chargingPermitted: Boolean,
        snapshot: TelemetrySnapshot,
    ): TelemetrySnapshot {
        val measuredAt = if (snapshot.chargePowerSource == ChargePowerSource.MEASURED) {
            snapshot.chargePowerUpdatedAt?.toEpochMilli()
        } else {
            null
        }
        val result = chargingPowerUpdate(
            history = history,
            socPct = soc,
            capacityKwh = capacityKWh,
            timestampMs = timestamp.toEpochMilli(),
            chargingPermitted = chargingPermitted,
            measuredAtMs = measuredAt,
        )
        history = result.samples
        return when (val outcome = result.outcome) {
            is ChargingPowerOutcome.Hold -> snapshot
            is ChargingPowerOutcome.Reset, is ChargingPowerOutcome.Clear -> clear(snapshot)
            is ChargingPowerOutcome.Estimate -> snapshot.copy(
                isCharging = true,
                chargePowerKW = outcome.kw,
                chargePowerUpdatedAt = timestamp,
                chargePowerSource = ChargePowerSource.SOC_ESTIMATE,
            )
        }
    }
}
