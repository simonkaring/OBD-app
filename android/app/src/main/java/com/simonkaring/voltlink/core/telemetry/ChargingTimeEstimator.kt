package com.simonkaring.voltlink.core.telemetry

import uniffi.voltlink_core.ChargingCurvePoint as BoundChargingCurvePoint

/** A charge-power reading placed on the state-of-charge axis. */
data class ChargingCurveSample(val socPct: Double, val powerKW: Double)

/**
 * Projects remaining charging time by integrating energy band-by-band instead of dividing
 * once by the live rate — a straight division is badly wrong on a tapering DC session.
 *
 * Backed by the shared Rust core (`voltlink-core`); this object keeps the Kotlin API the
 * app already uses.
 */
object ChargingTimeEstimator {
    val DC_POWER_THRESHOLD_KW = uniffi.voltlink_core.chargingDcPowerThresholdKw()
    val TAPER_START_SOC = uniffi.voltlink_core.chargingTaperStartSoc()
    val TAPER_FLOOR_RATIO = uniffi.voltlink_core.chargingTaperFloorRatio()
    val TAPER_DECAY_SOC = uniffi.voltlink_core.chargingTaperDecaySoc()
    val MAXIMUM_ESTIMATE_SECONDS = uniffi.voltlink_core.chargingMaximumEstimate()

    /** Seconds needed to charge from [currentSoc] to [targetSoc], or null for bad inputs. */
    fun secondsToTarget(
        currentSoc: Double,
        targetSoc: Double,
        currentPowerKW: Double,
        capacityKWh: Double,
        observedCurve: List<ChargingCurveSample> = emptyList(),
    ): Double? =
        uniffi.voltlink_core.chargingSecondsToTarget(
            currentSoc,
            targetSoc,
            currentPowerKW,
            capacityKWh,
            observedCurve.map { BoundChargingCurvePoint(it.socPct, it.powerKW) },
        )

    /** Charge rate expected at a future state of charge. */
    fun projectedPowerKW(
        soc: Double,
        currentSoc: Double,
        currentPowerKW: Double,
        observedCurve: List<ChargingCurveSample>,
    ): Double =
        uniffi.voltlink_core.chargingProjectedPowerKw(
            soc,
            currentSoc,
            currentPowerKW,
            observedCurve.map { BoundChargingCurvePoint(it.socPct, it.powerKW) },
        )

    /** kW-per-percent slope from the newest measurable part of the curve, if falling. */
    fun observedTaperSlope(curve: List<ChargingCurveSample>): Double? =
        uniffi.voltlink_core.chargingObservedTaperSlope(
            curve.map { BoundChargingCurvePoint(it.socPct, it.powerKW) },
        )
}
