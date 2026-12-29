package com.simonkaring.voltlink.core.history

import com.simonkaring.voltlink.data.ChargingSessionRecord
import java.time.Instant
import java.time.ZoneId
import uniffi.voltlink_core.ChargingHistorySession
import uniffi.voltlink_core.chargingHistorySummarize

/**
 * Aggregates completed charging sessions into the period summary shown above the charging
 * history, mirroring the trip log's month card. Kept outside the view so energy, cost and the
 * AC/DC split are testable without Compose.
 */
data class ChargingHistoryInsights(
    val sessionCount: Int = 0,
    val energyKWh: Double = 0.0,
    val cost: Double = 0.0,
    val hasCost: Boolean = false,
    val dcSessions: Int = 0,
    val acSessions: Int = 0,
    /** Delivered energy over elapsed time across the period, not the mean of samples. */
    val averagePowerKW: Double = 0.0,
) {
    companion object {
        val empty = ChargingHistoryInsights()

        /**
         * @param sessions all recorded sessions; the in-flight one is ignored.
         * @param since inclusive start of the reporting period.
         * @param pricePerKWh user's electricity price; `0` disables the cost estimate.
         */
        fun summarize(
            sessions: List<ChargingSessionRecord>,
            since: Instant,
            pricePerKWh: Double = 0.0,
        ): ChargingHistoryInsights {
            val entries = sessions.map { session ->
                ChargingHistorySession(
                    startMs = session.startTime.toEpochMilli(),
                    endMs = session.endTime?.toEpochMilli(),
                    totalKwhDelivered = session.totalKWhDelivered,
                    isDcCharging = session.isDCCharging,
                )
            }
            val summary = chargingHistorySummarize(entries, since.toEpochMilli(), pricePerKWh)
            return ChargingHistoryInsights(
                sessionCount = summary.sessionCount.toInt(),
                energyKWh = summary.energyKwh,
                cost = summary.cost,
                hasCost = summary.hasCost,
                dcSessions = summary.dcSessions.toInt(),
                acSessions = summary.acSessions.toInt(),
                averagePowerKW = summary.averagePowerKw,
            )
        }

        /** Start of the calendar month containing [date], used as the default period. */
        fun startOfMonth(date: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Instant =
            TripHistoryInsights.startOfMonth(date, zone)
    }
}
