package com.simonkaring.voltlink.core.backup

import com.simonkaring.voltlink.data.BatteryHealthRecord
import com.simonkaring.voltlink.data.ChargingSample
import com.simonkaring.voltlink.data.ChargingSessionRecord
import com.simonkaring.voltlink.data.TripRecord
import com.simonkaring.voltlink.data.TripSample
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId

/**
 * A portable JSON document holding a bounded part of the history screens' data.
 *
 * Times are epoch milliseconds and every value stays SI, so a backup written on one device can
 * be restored on another without unit conversion. This is the Android counterpart of the iOS
 * iCloud mirror — the file goes wherever the user points the folder picker.
 */
@Serializable
data class HistoryBackup(
    val version: Int = CURRENT_VERSION,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val trips: List<BackupTrip> = emptyList(),
    val chargingSessions: List<BackupChargingSession> = emptyList(),
    val batteryHealth: List<BackupBatteryHealth> = emptyList(),
) {
    val isEmpty: Boolean
        get() = trips.isEmpty() && chargingSessions.isEmpty() && batteryHealth.isEmpty()

    fun toJson(): String = CODEC.encodeToString(serializer(), this)

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    fun writeTo(stream: OutputStream) {
        var remaining = MAX_TEXT_BYTES
        CODEC.encodeToStream(serializer(), this, object : OutputStream() {
            override fun write(b: Int) {
                require(remaining > 0) { SIZE_ERROR }
                stream.write(b)
                remaining--
            }

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                require(length <= remaining) { SIZE_ERROR }
                stream.write(bytes, offset, length)
                remaining -= length
            }
        })
    }

    companion object {
        const val MAX_TEXT_BYTES = 32 * 1024 * 1024
        const val SIZE_ERROR = "Backup exceeds the 32 MiB restore limit."
        const val CURRENT_VERSION = 2
        private val CODEC = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        internal fun encodedBytes(item: BackupTrip): Int =
            CODEC.encodeToString(BackupTrip.serializer(), item).toByteArray(StandardCharsets.UTF_8).size

        internal fun encodedBytes(item: BackupTripSample): Int =
            CODEC.encodeToString(BackupTripSample.serializer(), item).toByteArray(StandardCharsets.UTF_8).size

        internal fun encodedBytes(item: BackupChargingSession): Int =
            CODEC.encodeToString(BackupChargingSession.serializer(), item).toByteArray(StandardCharsets.UTF_8).size

        internal fun encodedBytes(item: BackupChargingSample): Int =
            CODEC.encodeToString(BackupChargingSample.serializer(), item).toByteArray(StandardCharsets.UTF_8).size

        internal fun encodedBytes(item: BackupBatteryHealth): Int =
            CODEC.encodeToString(BackupBatteryHealth.serializer(), item).toByteArray(StandardCharsets.UTF_8).size

        fun fromJson(text: String): HistoryBackup {
            val backup = CODEC.decodeFromString(serializer(), text)
            require(backup.version in 1..CURRENT_VERSION) {
                "unsupported backup version ${backup.version}"
            }
            return backup
        }

        fun capture(
            trips: List<TripRecord>,
            chargingSessions: List<ChargingSessionRecord>,
            batteryHealth: List<BatteryHealthRecord>,
        ): HistoryBackup = HistoryBackup(
            trips = trips.map { trip ->
                BackupTrip(
                    id = trip.id,
                    startTimeMs = trip.startTime.toEpochMilli(),
                    endTimeMs = trip.endTime?.toEpochMilli(),
                    distanceKm = trip.distanceKm,
                    startSocPct = trip.startSocPct,
                    endSocPct = trip.endSocPct,
                    totalKWhUsed = trip.totalKWhUsed,
                    totalKWhRecovered = trip.totalKWhRecovered,
                    averageSpeedKmH = trip.averageSpeedKmH,
                    maxPowerKW = trip.maxPowerKW,
                    maxRegenKW = trip.maxRegenKW,
                    vehicleName = trip.vehicleName,
                    energyComplete = trip.energyComplete,
                    distanceComplete = trip.distanceComplete,
                    samples = trip.samples.map { it.toBackup() },
                )
            },
            chargingSessions = chargingSessions.map { session ->
                BackupChargingSession(
                    id = session.id,
                    startTimeMs = session.startTime.toEpochMilli(),
                    endTimeMs = session.endTime?.toEpochMilli(),
                    startSocPct = session.startSocPct,
                    endSocPct = session.endSocPct,
                    totalKWhDelivered = session.totalKWhDelivered,
                    peakPowerKW = session.peakPowerKW,
                    averagePowerKW = session.averagePowerKW,
                    locationName = session.locationName,
                    latitude = session.latitude,
                    longitude = session.longitude,
                    startBatteryTempC = session.startBatteryTempC,
                    endBatteryTempC = session.endBatteryTempC,
                    startRangeKm = session.startRangeKm,
                    endRangeKm = session.endRangeKm,
                    isDC = session.isDC,
                    samples = session.samples.map { BackupChargingSample(it.timestamp.toEpochMilli(), it.socPct, it.powerKW) },
                )
            },
            batteryHealth = batteryHealth.map {
                BackupBatteryHealth(it.timestamp.toEpochMilli(), it.sohPct, it.vehicleName)
            },
        )
    }
}

/** Bounded, linear row accumulator. A trip/session may span parts without splitting a sample. */
class HistoryBackupBatcher(
    private val exportedAtMs: Long,
    private val targetBytes: Int = PART_TARGET_BYTES,
    private val writePart: (HistoryBackup) -> Unit,
) {
    companion object {
        const val PART_TARGET_BYTES = 4 * 1024 * 1024
        private const val PART_SIZE_ERROR = "A single backup record exceeds the 4 MiB part limit."
        private const val JSON_OVERHEAD_BYTES = 512
    }

    private data class TripRows(val record: BackupTrip, val samples: MutableList<BackupTripSample> = mutableListOf())
    private data class SessionRows(
        val record: BackupChargingSession,
        val samples: MutableList<BackupChargingSample> = mutableListOf(),
    )

    private val trips = linkedMapOf<String, TripRows>()
    private val sessions = linkedMapOf<String, SessionRows>()
    private val batteryHealth = mutableListOf<BackupBatteryHealth>()
    private var estimatedBytes = JSON_OVERHEAD_BYTES

    init {
        require(targetBytes in JSON_OVERHEAD_BYTES..HistoryBackup.MAX_TEXT_BYTES)
    }

    fun addTripSample(record: BackupTrip, sample: BackupTripSample) {
        addTrip(record)
        val bytes = HistoryBackup.encodedBytes(sample) + 1
        if (estimatedBytes + bytes > targetBytes) {
            flush()
            addTrip(record)
        }
        trips.getValue(record.id).samples += sample
        estimatedBytes += bytes
    }

    fun addChargingSample(record: BackupChargingSession, sample: BackupChargingSample) {
        addChargingSession(record)
        val bytes = HistoryBackup.encodedBytes(sample) + 1
        if (estimatedBytes + bytes > targetBytes) {
            flush()
            addChargingSession(record)
        }
        sessions.getValue(record.id).samples += sample
        estimatedBytes += bytes
    }

    fun addBatteryHealth(record: BackupBatteryHealth) {
        val bytes = HistoryBackup.encodedBytes(record) + 1
        if (estimatedBytes + bytes > targetBytes) flush()
        batteryHealth += record
        estimatedBytes += bytes
    }

    fun addTrip(record: BackupTrip) {
        if (record.id in trips) return
        val bytes = HistoryBackup.encodedBytes(record) + 1
        if (estimatedBytes + bytes > targetBytes) flush()
        require(estimatedBytes + bytes <= targetBytes) { PART_SIZE_ERROR }
        trips[record.id] = TripRows(record)
        estimatedBytes += bytes
    }

    fun addChargingSession(record: BackupChargingSession) {
        if (record.id in sessions) return
        val bytes = HistoryBackup.encodedBytes(record) + 1
        if (estimatedBytes + bytes > targetBytes) flush()
        require(estimatedBytes + bytes <= targetBytes) { PART_SIZE_ERROR }
        sessions[record.id] = SessionRows(record)
        estimatedBytes += bytes
    }

    fun flush() {
        if (trips.isEmpty() && sessions.isEmpty() && batteryHealth.isEmpty()) return
        val part = HistoryBackup(
            exportedAtMs = exportedAtMs,
            trips = trips.values.map { it.record.copy(samples = it.samples) },
            chargingSessions = sessions.values.map { it.record.copy(samples = it.samples) },
            batteryHealth = batteryHealth.toList(),
        )
        part.writeTo(CountingLimitOutputStream(targetBytes))
        writePart(part)
        trips.clear()
        sessions.clear()
        batteryHealth.clear()
        estimatedBytes = JSON_OVERHEAD_BYTES
    }

    private class CountingLimitOutputStream(private val limit: Int) : OutputStream() {
        private var count = 0
        override fun write(value: Int) {
            check(++count <= limit) { PART_SIZE_ERROR }
        }
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            count += length
            check(count <= limit) { PART_SIZE_ERROR }
        }
    }
}

@Serializable
data class BackupTrip(
    val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long? = null,
    val distanceKm: Double = 0.0,
    val startSocPct: Double = 0.0,
    val endSocPct: Double = 0.0,
    val totalKWhUsed: Double = 0.0,
    val totalKWhRecovered: Double? = null,
    val averageSpeedKmH: Double = 0.0,
    val maxPowerKW: Double = 0.0,
    val maxRegenKW: Double = 0.0,
    val vehicleName: String = "Vehicle",
    val energyComplete: Boolean? = null,
    val distanceComplete: Boolean? = null,
    val samples: List<BackupTripSample> = emptyList(),
) {
    fun toRecord(): TripRecord = TripRecord(
        id = id,
        startTime = Instant.ofEpochMilli(startTimeMs),
        endTime = endTimeMs?.let(Instant::ofEpochMilli),
        distanceKm = distanceKm,
        startSocPct = startSocPct,
        endSocPct = endSocPct,
        totalKWhUsed = totalKWhUsed,
        totalKWhRecovered = totalKWhRecovered,
        averageSpeedKmH = averageSpeedKmH,
        maxPowerKW = maxPowerKW,
        maxRegenKW = maxRegenKW,
        vehicleName = vehicleName,
        energyComplete = energyComplete ?: true,
        distanceComplete = distanceComplete ?: true,
    )

    fun toSamples(): List<TripSample> = samples.map {
        TripSample(
            timestamp = Instant.ofEpochMilli(it.timestampMs),
            latitude = it.latitude,
            longitude = it.longitude,
            speedKmH = it.speedKmH,
            powerKW = it.powerKW,
            socPct = it.socPct,
            batteryTempC = it.batteryTempC,
        )
    }
}

@Serializable
data class BackupTripSample(
    val timestampMs: Long,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val speedKmH: Double = 0.0,
    val powerKW: Double = 0.0,
    val socPct: Double = 0.0,
    val batteryTempC: Double = 25.0,
)

@Serializable
data class BackupChargingSession(
    val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long? = null,
    val startSocPct: Double = 0.0,
    val endSocPct: Double = 0.0,
    val totalKWhDelivered: Double = 0.0,
    val peakPowerKW: Double = 0.0,
    val averagePowerKW: Double = 0.0,
    val locationName: String = "Fast Charger",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val startBatteryTempC: Double? = null,
    val endBatteryTempC: Double? = null,
    val startRangeKm: Double? = null,
    val endRangeKm: Double? = null,
    val isDC: Boolean? = null,
    val samples: List<BackupChargingSample> = emptyList(),
) {
    fun toRecord(): ChargingSessionRecord = ChargingSessionRecord(
        id = id,
        startTime = Instant.ofEpochMilli(startTimeMs),
        endTime = endTimeMs?.let(Instant::ofEpochMilli),
        startSocPct = startSocPct,
        endSocPct = endSocPct,
        totalKWhDelivered = totalKWhDelivered,
        peakPowerKW = peakPowerKW,
        averagePowerKW = averagePowerKW,
        locationName = locationName,
        latitude = latitude,
        longitude = longitude,
        startBatteryTempC = startBatteryTempC,
        endBatteryTempC = endBatteryTempC,
        startRangeKm = startRangeKm,
        endRangeKm = endRangeKm,
        isDC = isDC,
        samples = samples.map { ChargingSample(Instant.ofEpochMilli(it.timestampMs), it.socPct, it.powerKW) },
    )
}

@Serializable
data class BackupChargingSample(val timestampMs: Long, val socPct: Double, val powerKW: Double)

@Serializable
data class BackupBatteryHealth(val timestampMs: Long, val sohPct: Double, val vehicleName: String) {
    /** One reading per vehicle per local day is all the trend chart draws. */
    val dayKey: String
        get() = "$vehicleName|${Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault()).toLocalDate()}"
}

/** What a restore would actually add; unchanged rows are skipped rather than duplicated. */
data class BackupPlan(
    val trips: List<BackupTrip>,
    val chargingSessions: List<BackupChargingSession>,
    val batteryHealth: List<BackupBatteryHealth>,
) {
    val isEmpty: Boolean get() = trips.isEmpty() && chargingSessions.isEmpty() && batteryHealth.isEmpty()

    val summary: String
        get() = "Restored ${trips.size} trips, ${chargingSessions.size} charges, " +
            "${batteryHealth.size} battery readings"

    companion object {
        /** Merge policy: newest row wins for unknown ids, existing ids are never overwritten. */
        fun of(
            backup: HistoryBackup,
            existingTripIds: Set<String>,
            existingSessionIds: Set<String>,
            existingHealthDayKeys: Set<String>,
        ): BackupPlan = BackupPlan(
            trips = backup.trips.filter { it.id !in existingTripIds }.distinctBy { it.id },
            chargingSessions = backup.chargingSessions.filter { it.id !in existingSessionIds }.distinctBy { it.id },
            batteryHealth = backup.batteryHealth.filter {
                it.sohPct in 50.0..100.0 && it.dayKey !in existingHealthDayKeys
            }.distinctBy { it.dayKey },
        )
    }
}

private fun TripSample.toBackup() = BackupTripSample(
    timestampMs = timestamp.toEpochMilli(),
    latitude = latitude,
    longitude = longitude,
    speedKmH = speedKmH,
    powerKW = powerKW,
    socPct = socPct,
    batteryTempC = batteryTempC,
)
