package com.simonkaring.voltlink.core.telemetry

import uniffi.voltlink_core.tripMathAdvance

/**
 * Distance and energy integration for the trip recorder, kept pure so the arithmetic and its
 * freshness rules can be tested without a database, a clock or a coroutine scope. The
 * arithmetic lives in the shared Rust core so iOS and Android advance trips identically.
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
}
