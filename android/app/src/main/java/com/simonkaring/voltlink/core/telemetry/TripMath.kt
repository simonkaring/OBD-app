package com.simonkaring.voltlink.core.telemetry

import uniffi.voltlink_core.tripIsStationary
import uniffi.voltlink_core.tripMathAdvance
import uniffi.voltlink_core.tripDistanceIntervalComplete
import uniffi.voltlink_core.tripUseGpsDistance
import uniffi.voltlink_core.tripGpsDistanceMeters
import uniffi.voltlink_core.tripShouldAutoStart
import uniffi.voltlink_core.tripStationarySecondsRemaining

/**
 * Distance and energy integration for the trip recorder, kept pure so the arithmetic and its
 * freshness rules can be tested without a database, a clock or a coroutine scope. The
 * arithmetic and the auto-start/auto-stop rules live in the shared Rust core so iOS and
 * Android advance trips identically.
 */
object TripMath {
    data class Progress(
        val distanceKm: Double,
        val kWhUsed: Double,
        val kWhRecovered: Double,
        val energyComplete: Boolean,
    )

    /**
     * Adds one interval of travel and energy. A value whose reading is stale is never
     * integrated: a frozen speed would otherwise keep counting kilometres while parked, and
     * a frozen power reading would keep adding energy while parked or charging.
     */
    fun advance(
        distanceKm: Double,
        kWhUsed: Double,
        kWhRecovered: Double,
        energyComplete: Boolean,
        intervalSeconds: Double,
        speedKmH: Double,
        powerKW: Double,
        hasFreshSpeed: Boolean,
        hasFreshPower: Boolean,
        hasPowerData: Boolean,
        isCharging: Boolean,
    ): Progress {
        val progress = tripMathAdvance(
            distanceKm = distanceKm,
            kwhUsed = kWhUsed,
            kwhRecovered = kWhRecovered,
            energyComplete = energyComplete,
            intervalSeconds = intervalSeconds,
            speedKmh = speedKmH,
            powerKw = powerKW,
            hasFreshSpeed = hasFreshSpeed,
            hasFreshPower = hasFreshPower,
            hasPowerData = hasPowerData,
            isCharging = isCharging,
        )
        return Progress(
            distanceKm = progress.distanceKm,
            kWhUsed = progress.kwhUsed,
            kWhRecovered = progress.kwhRecovered,
            energyComplete = progress.energyComplete,
        )
    }

    fun useGpsDistance(hasFreshVehicleSpeed: Boolean, hasGpsDistance: Boolean): Boolean =
        tripUseGpsDistance(hasFreshVehicleSpeed, hasGpsDistance)

    fun distanceIntervalComplete(intervalSeconds: Double, hasSpeedSource: Boolean): Boolean =
        tripDistanceIntervalComplete(intervalSeconds, hasSpeedSource)

    fun gpsDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        tripGpsDistanceMeters(lat1, lon1, lat2, lon2)

    /** True when an idle tracker should open a trip from this snapshot. */
    fun shouldAutoStart(
        hasFreshSpeed: Boolean,
        speedKmH: Double,
        hasPowerData: Boolean,
        requiresPowerForAutoStart: Boolean,
    ): Boolean = tripShouldAutoStart(
        hasFreshSpeed,
        speedKmH,
        hasPowerData,
        requiresPowerForAutoStart,
    )

    /** True when a recording trip should arm or keep the stationary countdown. */
    fun isStationary(isCharging: Boolean, hasFreshSpeed: Boolean, speedKmH: Double): Boolean =
        tripIsStationary(isCharging, hasFreshSpeed, speedKmH)

    /** Seconds left on the auto-stop countdown, floored at zero. */
    fun stationarySecondsRemaining(delaySeconds: Long, elapsedSeconds: Long): Long =
        tripStationarySecondsRemaining(delaySeconds, elapsedSeconds)
}
