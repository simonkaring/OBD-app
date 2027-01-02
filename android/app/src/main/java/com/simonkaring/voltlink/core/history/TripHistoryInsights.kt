package com.simonkaring.voltlink.core.history

import com.simonkaring.voltlink.data.TripRecord
import java.time.Instant
import java.time.ZoneId
import uniffi.voltlink_core.TripHistoryEntry
import uniffi.voltlink_core.tripHistorySummarize

/**
 * Aggregates completed trips into the period summary shown at the top of the trip log.
 *
 * Kept as a value type outside the view so the arithmetic (net energy, weighted efficiency,
 * cost) is testable without Compose or a live manager. The filtering and arithmetic live in
 * the shared Rust core; only the calendar month stays in Kotlin.
 */
data class TripHistoryInsights(
    val tripCount: Int = 0,
    val distanceKm: Double = 0.0,
    /** Net energy drawn from the pack (used minus recovered), never negative. */
    val energyKWh: Double = 0.0,
    val efficiencyKWhPer100Km: Double = 0.0,
    val cost: Double = 0.0,
    val hasCost: Boolean = false,
    val energyComplete: Boolean = false,
    val distanceComplete: Boolean = false,
) {
    companion object {
        val empty = TripHistoryInsights()

        /**
         * @param trips all recorded trips; incomplete (active) trips are ignored.
         * @param since inclusive start of the reporting period.
         * @param pricePerKWh user's electricity price; `0` disables the cost estimate.
         */
        fun summarize(
            trips: List<TripRecord>,
            since: Instant,
            pricePerKWh: Double = 0.0,
        ): TripHistoryInsights {
            val entries = trips.map { trip ->
                TripHistoryEntry(
                    startTimeMs = trip.startTime.toEpochMilli(),
                    completed = trip.endTime != null,
                    energyComplete = trip.energyComplete,
                    distanceComplete = trip.distanceComplete,
                    distanceKm = trip.distanceKm,
                    totalKwhUsed = trip.totalKWhUsed,
                    totalKwhRecovered = trip.totalKWhRecovered,
                )
            }
            val summary = tripHistorySummarize(entries, since.toEpochMilli(), pricePerKWh)
            return TripHistoryInsights(
                tripCount = summary.tripCount.toInt(),
                distanceKm = summary.distanceKm,
                energyKWh = summary.energyKwh,
                efficiencyKWhPer100Km = summary.efficiencyKwhPer100Km,
                cost = summary.cost,
                hasCost = summary.hasCost,
                energyComplete = summary.energyComplete,
                distanceComplete = summary.distanceComplete,
            )
        }

        /** Start of the calendar month containing [date], used as the default period. */
        fun startOfMonth(date: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Instant =
            date.atZone(zone).toLocalDate().withDayOfMonth(1).atStartOfDay(zone).toInstant()
    }
}
