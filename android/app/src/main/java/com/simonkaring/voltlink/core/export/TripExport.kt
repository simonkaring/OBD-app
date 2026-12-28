package com.simonkaring.voltlink.core.export

import com.simonkaring.voltlink.data.ChargingSessionRecord
import com.simonkaring.voltlink.data.TripRecord
import com.simonkaring.voltlink.data.TripSample
import java.time.Instant
import java.time.ZoneId
import uniffi.voltlink_core.ChargingExportData
import uniffi.voltlink_core.TripExportData
import uniffi.voltlink_core.TripExportSample
import uniffi.voltlink_core.chargingExportCsv
import uniffi.voltlink_core.chargingExportFilename
import uniffi.voltlink_core.tripExportCsv
import uniffi.voltlink_core.tripExportFilename
import uniffi.voltlink_core.tripExportGpx

/**
 * File exports for recorded trips and charging sessions.
 *
 * CSV/GPX layout, formatting and escaping live in the shared Rust core, so a file exported
 * from either platform opens the same way in spreadsheets and route tools.
 */
object TripExport {

    // ---------------------------------------------------------------- CSV

    fun csv(trip: TripRecord, samples: List<TripSample> = trip.samples): String =
        tripExportCsv(tripData(trip, samples))

    fun chargingCsv(session: ChargingSessionRecord): String =
        chargingExportCsv(sessionData(session))

    // ---------------------------------------------------------------- GPX

    fun gpx(
        trip: TripRecord,
        samples: List<TripSample> = trip.samples,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = tripExportGpx(tripData(trip, samples), offsetMinutes(trip.startTime, zone))

    // ---------------------------------------------------------------- filenames

    fun tripFilename(
        trip: TripRecord,
        extension: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = tripExportFilename(
        trip.startTime.toEpochMilli(),
        extension,
        offsetMinutes(trip.startTime, zone),
    )

    fun chargingFilename(
        session: ChargingSessionRecord,
        extension: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = chargingExportFilename(
        session.startTime.toEpochMilli(),
        extension,
        offsetMinutes(session.startTime, zone),
    )

    /** A trip with no GPS fix still produces a valid (empty) route. */
    fun hasRoute(samples: List<TripSample>): Boolean = samples.any { it.hasValidCoordinate }

    // ---------------------------------------------------------------- model snapshots

    private fun offsetMinutes(instant: Instant, zone: ZoneId): Int =
        zone.rules.getOffset(instant).totalSeconds / 60

    private fun tripData(trip: TripRecord, samples: List<TripSample>): TripExportData =
        TripExportData(
            vehicleName = trip.vehicleName,
            startTimeMs = trip.startTime.toEpochMilli(),
            samples = samples.map { sample ->
                TripExportSample(
                    timestampMs = sample.timestamp.toEpochMilli(),
                    latitude = sample.latitude,
                    longitude = sample.longitude,
                    speedKmh = sample.speedKmH,
                    powerKw = sample.powerKW,
                    socPct = sample.socPct,
                    batteryTempC = sample.batteryTempC,
                )
            },
        )

    private fun sessionData(session: ChargingSessionRecord): ChargingExportData =
        ChargingExportData(
            startTimeMs = session.startTime.toEpochMilli(),
            endTimeMs = session.endTime?.toEpochMilli(),
            startSocPct = session.startSocPct,
            endSocPct = session.endSocPct,
            totalKwhDelivered = session.totalKWhDelivered,
            peakPowerKw = session.peakPowerKW,
            averagePowerKw = session.averagePowerKW,
            locationName = session.locationName,
            latitude = session.latitude,
            longitude = session.longitude,
        )
}
