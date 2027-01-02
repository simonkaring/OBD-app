package com.simonkaring.voltlink.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import com.simonkaring.voltlink.core.backup.BackupBatteryHealth
import com.simonkaring.voltlink.core.backup.BackupChargingSession
import com.simonkaring.voltlink.core.backup.BackupChargingSample
import com.simonkaring.voltlink.core.backup.BackupPlan
import com.simonkaring.voltlink.core.backup.BackupTrip
import com.simonkaring.voltlink.core.backup.BackupTripSample
import com.simonkaring.voltlink.core.backup.HistoryBackup
import com.simonkaring.voltlink.core.backup.HistoryBackupBatcher
import com.simonkaring.voltlink.core.telemetry.ChargingTimeEstimator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

data class TripSample(
    val timestamp: Instant,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val speedKmH: Double = 0.0,
    val powerKW: Double = 0.0,
    val socPct: Double = 0.0,
    val batteryTempC: Double = 25.0,
) {
    val hasValidCoordinate: Boolean
        get() = latitude in -90.0..90.0 && longitude in -180.0..180.0 && !(latitude == 0.0 && longitude == 0.0)
}

data class TripRecord(
    val id: String = UUID.randomUUID().toString(),
    val startTime: Instant = Instant.now(),
    val endTime: Instant? = null,
    val distanceKm: Double = 0.0,
    val startSocPct: Double = 0.0,
    val endSocPct: Double = 0.0,
    val totalKWhUsed: Double = 0.0,
    val totalKWhRecovered: Double? = 0.0,
    val averageSpeedKmH: Double = 0.0,
    val maxPowerKW: Double = 0.0,
    val maxRegenKW: Double = 0.0,
    val vehicleName: String = "Vehicle",
    val samples: List<TripSample> = emptyList(),
    val energyComplete: Boolean = true,
    val distanceComplete: Boolean = true,
) {
    val efficiencyKWhPer100Km: Double
        get() = if (distanceKm <= 0.1) 0.0 else ((totalKWhUsed - (totalKWhRecovered ?: 0.0)) / distanceKm) * 100.0

    val duration: java.time.Duration
        get() = java.time.Duration.between(startTime, endTime ?: Instant.now())

    val computedAverageSpeedKmH: Double
        get() {
            val speeds = samples.map { it.speedKmH }.filter { it.isFinite() }
            if (speeds.isNotEmpty()) return speeds.average()
            if (averageSpeedKmH > 0) return averageSpeedKmH
            val end = endTime ?: return 0.0
            val hours = java.time.Duration.between(startTime, end).toMillis() / 3_600_000.0
            return if (hours > 0) distanceKm / hours else 0.0
        }
}

data class ChargingSample(val timestamp: Instant, val socPct: Double, val powerKW: Double)

data class ChargingSessionRecord(
    val id: String = UUID.randomUUID().toString(),
    val startTime: Instant = Instant.now(),
    val endTime: Instant? = null,
    val startSocPct: Double = 0.0,
    val endSocPct: Double = 0.0,
    val totalKWhDelivered: Double = 0.0,
    val peakPowerKW: Double = 0.0,
    val averagePowerKW: Double = 0.0,
    val locationName: String = "Fast Charger",
    /** Position captured when the session started, when a fix was already available. */
    val latitude: Double? = null,
    val longitude: Double? = null,
    val startBatteryTempC: Double? = null,
    val endBatteryTempC: Double? = null,
    val startRangeKm: Double? = null,
    val endRangeKm: Double? = null,
    /** DC classification recorded at session close; null on rows written before it existed. */
    val isDC: Boolean? = null,
    val samples: List<ChargingSample> = emptyList(),
) {
    val duration: java.time.Duration
        get() = java.time.Duration.between(startTime, endTime ?: Instant.now())

    val hasLocation: Boolean
        get() {
            val latitude = latitude ?: return false
            val longitude = longitude ?: return false
            return latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
                !(latitude == 0.0 && longitude == 0.0)
        }

    /** Older rows have no stored class, so their peak power decides it. */
    val isDCCharging: Boolean
        get() = isDC ?: (peakPowerKW > ChargingTimeEstimator.DC_POWER_THRESHOLD_KW)
}

data class BatteryHealthRecord(
    val timestamp: Instant,
    val sohPct: Double,
    val vehicleName: String,
)

/** SQLite schema mirroring the SwiftData V3 models used by the iOS app. */
internal class VoltLinkDatabase(
    context: Context,
    name: String = "voltlink.db",
    private val schemaVersion: Int = 4,
) : SQLiteOpenHelper(context, name, null, schemaVersion) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE trips(
                id TEXT PRIMARY KEY, start_time INTEGER NOT NULL, end_time INTEGER,
                distance_km REAL NOT NULL, start_soc REAL NOT NULL, end_soc REAL NOT NULL,
                kwh_used REAL NOT NULL, kwh_recovered REAL, avg_speed REAL NOT NULL,
                max_power REAL NOT NULL, max_regen REAL NOT NULL, vehicle_name TEXT NOT NULL,
                energy_complete INTEGER NOT NULL DEFAULT 1${if (schemaVersion >= 4) ", distance_complete INTEGER NOT NULL DEFAULT 1" else ""})""",
        )
        db.execSQL(
            """CREATE TABLE trip_samples(
                id INTEGER PRIMARY KEY AUTOINCREMENT, trip_id TEXT NOT NULL,
                timestamp INTEGER NOT NULL, latitude REAL NOT NULL, longitude REAL NOT NULL,
                speed REAL NOT NULL, power REAL NOT NULL, soc REAL NOT NULL, battery_temp REAL NOT NULL)""",
        )
        db.execSQL("CREATE INDEX idx_trip_samples ON trip_samples(trip_id, timestamp)")
        db.execSQL(
            """CREATE TABLE charging_sessions(
                id TEXT PRIMARY KEY, start_time INTEGER NOT NULL, end_time INTEGER,
                start_soc REAL NOT NULL, end_soc REAL NOT NULL, kwh REAL NOT NULL,
                peak_power REAL NOT NULL, avg_power REAL NOT NULL, location_name TEXT NOT NULL,
                latitude REAL, longitude REAL, start_temp REAL, end_temp REAL,
                start_range REAL, end_range REAL, is_dc INTEGER)""",
        )
        db.execSQL(
            """CREATE TABLE charging_samples(
                id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL,
                timestamp INTEGER NOT NULL, soc REAL NOT NULL, power REAL NOT NULL)""",
        )
        db.execSQL("CREATE INDEX idx_charging_samples ON charging_samples(session_id, timestamp)")
        db.execSQL(
            """CREATE TABLE battery_health(
                id INTEGER PRIMARY KEY AUTOINCREMENT, timestamp INTEGER NOT NULL,
                soh REAL NOT NULL, vehicle_name TEXT NOT NULL)""",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE trips ADD COLUMN energy_complete INTEGER NOT NULL DEFAULT 1")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE trips ADD COLUMN distance_complete INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 2) {
            // Additive columns: existing sessions keep their rows and simply have no location,
            // temperature, range or recorded AC/DC class.
            listOf(
                "latitude REAL",
                "longitude REAL",
                "start_temp REAL",
                "end_temp REAL",
                "start_range REAL",
                "end_range REAL",
                "is_dc INTEGER",
            ).forEach { column -> db.execSQL("ALTER TABLE charging_sessions ADD COLUMN $column") }
        }
    }
}

interface ChargingSessionStore {
    val chargingSessions: StateFlow<List<ChargingSessionRecord>>
    suspend fun saveChargingSession(session: ChargingSessionRecord, refreshHistory: Boolean = true)
    suspend fun deleteChargingSession(id: String)
}

interface TripHistoryStore {
    val trips: StateFlow<List<TripRecord>>
    suspend fun saveTrip(trip: TripRecord, samples: List<TripSample> = trip.samples)
    suspend fun saveTripProgress(trip: TripRecord, newSamples: List<TripSample> = emptyList())
    suspend fun deleteTrip(id: String)
    suspend fun clearAllTrips()
    suspend fun loadTripSamples(tripId: String): List<TripSample>
}

/**
 * Persistence for trips, charging sessions and battery-health readings. Writes happen on
 * [Dispatchers.IO]; published lists refresh after every write so the UI stays in sync.
 */
class HistoryStore(context: Context, private val scope: CoroutineScope) : TripHistoryStore, ChargingSessionStore {
    private val db = VoltLinkDatabase(context.applicationContext)

    private val _trips = MutableStateFlow<List<TripRecord>>(emptyList())
    override val trips: StateFlow<List<TripRecord>> = _trips.asStateFlow()

    private val _chargingSessions = MutableStateFlow<List<ChargingSessionRecord>>(emptyList())
    override val chargingSessions: StateFlow<List<ChargingSessionRecord>> = _chargingSessions.asStateFlow()

    private val _batteryHealth = MutableStateFlow<List<BatteryHealthRecord>>(emptyList())
    val batteryHealth: StateFlow<List<BatteryHealthRecord>> = _batteryHealth.asStateFlow()

    /** Serialises row writes so the periodic progress save and the final save cannot interleave. */
    private val tripWrites = Mutex()

    init {
        refreshAll()
    }

    fun refreshAll() {
        refreshTrips()
        refreshChargingSessions()
        refreshBatteryHealth()
    }

    /** Reloads only the trip list, so a trip write does not re-read the whole database. */
    fun refreshTrips() {
        scope.launch { _trips.value = loadTrips() }
    }

    fun refreshChargingSessions() {
        scope.launch { _chargingSessions.value = loadChargingSessions() }
    }

    fun refreshBatteryHealth() {
        scope.launch { _batteryHealth.value = loadBatteryHealth() }
    }

    override suspend fun saveTrip(trip: TripRecord, samples: List<TripSample>) =
        tripWrites.withLock {
            withContext(Dispatchers.IO) {
                val writable = db.writableDatabase
                writable.beginTransaction()
                try {
                    upsertTrip(writable, trip)
                    writable.delete("trip_samples", "trip_id = ?", arrayOf(trip.id))
                    if (samples.isNotEmpty()) insertTripSamples(writable, trip.id, samples)
                    writable.setTransactionSuccessful()
                } finally {
                    writable.endTransaction()
                }
                refreshTrips()
            }
        }

    /** Saves the in-progress trip row and appends only the samples recorded since the last save. */
    override suspend fun saveTripProgress(trip: TripRecord, newSamples: List<TripSample>) =
        tripWrites.withLock {
            withContext(Dispatchers.IO) {
                val writable = db.writableDatabase
                writable.beginTransaction()
                try {
                    upsertTrip(writable, trip)
                    if (newSamples.isNotEmpty()) insertTripSamples(writable, trip.id, newSamples)
                    writable.setTransactionSuccessful()
                } finally {
                    writable.endTransaction()
                }
                refreshTrips()
            }
        }

    private fun upsertTrip(writable: SQLiteDatabase, trip: TripRecord) {
        val values = ContentValues().apply {
            put("id", trip.id)
            put("start_time", trip.startTime.toEpochMilli())
            put("end_time", trip.endTime?.toEpochMilli())
            put("distance_km", trip.distanceKm)
            put("start_soc", trip.startSocPct)
            put("end_soc", trip.endSocPct)
            put("kwh_used", trip.totalKWhUsed)
            put("energy_complete", trip.energyComplete)
            put("distance_complete", trip.distanceComplete)
            put("kwh_recovered", trip.totalKWhRecovered)
            put("avg_speed", trip.averageSpeedKmH)
            put("max_power", trip.maxPowerKW)
            put("max_regen", trip.maxRegenKW)
            put("vehicle_name", trip.vehicleName)
        }
        check(writable.insertWithOnConflict("trips", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
            "Could not save trip ${trip.id}"
        }
    }

    private fun insertTripSamples(writable: SQLiteDatabase, tripId: String, samples: List<TripSample>) {
        samples.forEach { sample ->
            writable.insertOrThrow(
                "trip_samples",
                null,
                ContentValues().apply {
                    put("trip_id", tripId)
                    put("timestamp", sample.timestamp.toEpochMilli())
                    put("latitude", sample.latitude)
                    put("longitude", sample.longitude)
                    put("speed", sample.speedKmH)
                    put("power", sample.powerKW)
                    put("soc", sample.socPct)
                    put("battery_temp", sample.batteryTempC)
                },
            )
        }
    }

    override suspend fun deleteTrip(id: String) = withContext(Dispatchers.IO) {
        val writable = db.writableDatabase
        writable.beginTransaction()
        try {
            writable.delete("trip_samples", "trip_id = ?", arrayOf(id))
            writable.delete("trips", "id = ?", arrayOf(id))
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
        refreshTrips()
    }

    override suspend fun clearAllTrips() = withContext(Dispatchers.IO) {
        val writable = db.writableDatabase
        writable.beginTransaction()
        try {
            writable.delete("trip_samples", null, null)
            writable.delete("trips", null, null)
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
        refreshTrips()
    }

    override suspend fun loadTripSamples(tripId: String): List<TripSample> = withContext(Dispatchers.IO) {
        val samples = mutableListOf<TripSample>()
        db.readableDatabase.rawQuery(
            "SELECT timestamp, latitude, longitude, speed, power, soc, battery_temp FROM trip_samples WHERE trip_id = ? ORDER BY timestamp",
            arrayOf(tripId),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                samples += TripSample(
                    timestamp = Instant.ofEpochMilli(cursor.getLong(0)),
                    latitude = cursor.getDouble(1),
                    longitude = cursor.getDouble(2),
                    speedKmH = cursor.getDouble(3),
                    powerKW = cursor.getDouble(4),
                    socPct = cursor.getDouble(5),
                    batteryTempC = cursor.getDouble(6),
                )
            }
        }
        samples
    }

    /** Streams one bounded backup part at a time while holding a consistent database snapshot. */
    suspend fun writeBackupParts(
        exportedAtMs: Long,
        writePart: (HistoryBackup) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val readable = db.readableDatabase
        readable.beginTransactionNonExclusive()
        try {
            val batcher = HistoryBackupBatcher(exportedAtMs, writePart = writePart)
            val headers = HistoryBackup.capture(loadTrips(), loadChargingSessions(includeSamples = false), loadBatteryHealth())
            val trips = headers.trips.associateBy { it.id }.toMutableMap()
            readable.rawQuery(
                "SELECT trip_id, timestamp, latitude, longitude, speed, power, soc, battery_temp FROM trip_samples ORDER BY trip_id, timestamp",
                null,
            ).use { cursor ->
                var trip: BackupTrip? = null
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    if (trip?.id != id) trip = trips.remove(id)
                    batcher.addTripSample(
                        trip ?: continue,
                        BackupTripSample(
                            timestampMs = cursor.getLong(1),
                            latitude = cursor.getDouble(2),
                            longitude = cursor.getDouble(3),
                            speedKmH = cursor.getDouble(4),
                            powerKW = cursor.getDouble(5),
                            socPct = cursor.getDouble(6),
                            batteryTempC = cursor.getDouble(7),
                        ),
                    )
                }
            }
            // Headers left in the maps are records without samples.
            trips.values.forEach { batcher.addTrip(it) }
            val sessions = headers.chargingSessions.associateBy { it.id }.toMutableMap()
            readable.rawQuery(
                "SELECT session_id, timestamp, soc, power FROM charging_samples ORDER BY session_id, timestamp",
                null,
            ).use { cursor ->
                var session: BackupChargingSession? = null
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    if (session?.id != id) session = sessions.remove(id)
                    batcher.addChargingSample(
                        session ?: continue,
                        BackupChargingSample(cursor.getLong(1), cursor.getDouble(2), cursor.getDouble(3)),
                    )
                }
            }
            sessions.values.forEach { batcher.addChargingSession(it) }
            headers.batteryHealth.forEach { batcher.addBatteryHealth(it) }
            if (headers.isEmpty) writePart(HistoryBackup(exportedAtMs = exportedAtMs))
            batcher.flush()
            readable.setTransactionSuccessful()
        } finally {
            readable.endTransaction()
        }
    }

    /** Read and apply one part at a time under a single transaction; failures roll back every part. */
    suspend fun restore(backup: HistoryBackup): BackupPlan = restoreParts(sequenceOf(backup))

    suspend fun restoreParts(parts: Sequence<HistoryBackup>): BackupPlan = withContext(Dispatchers.IO) {
        val writable = db.writableDatabase
        val restored = writable.transaction {
            fun ids(table: String) = rawQuery("SELECT id FROM $table", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            val existingTripIds = ids("trips")
            val existingSessionIds = ids("charging_sessions")
            val existingHealthDayKeys = loadBatteryHealth().mapTo(mutableSetOf()) {
                BackupBatteryHealth(it.timestamp.toEpochMilli(), it.sohPct, it.vehicleName).dayKey
            }
            val restoredTrips = linkedMapOf<String, BackupTrip>()
            val restoredSessions = linkedMapOf<String, BackupChargingSession>()
            val restoredHealth = linkedMapOf<String, BackupBatteryHealth>()
            var sawPart = false
            for (backup in parts) {
                sawPart = true
                backup.trips.forEach { trip ->
                    if (trip.id in existingTripIds) return@forEach
                    if (restoredTrips.putIfAbsent(trip.id, trip.copy(samples = emptyList())) == null) {
                        upsertTrip(writable, trip.toRecord())
                    }
                    insertTripSamples(writable, trip.id, trip.toSamples())
                }
                backup.chargingSessions.forEach { item ->
                    if (item.id in existingSessionIds) return@forEach
                    if (restoredSessions.putIfAbsent(item.id, item.copy(samples = emptyList())) == null) {
                        insertChargingSession(writable, item.toRecord().copy(samples = emptyList()))
                    }
                    insertChargingSamples(writable, item.id, item.toRecord().samples)
                }
                backup.batteryHealth.forEach { item ->
                    if (item.sohPct !in 50.0..100.0 || item.dayKey in existingHealthDayKeys) return@forEach
                    existingHealthDayKeys += item.dayKey
                    restoredHealth.putIfAbsent(item.dayKey, item)
                    insertOrThrow("battery_health", null, ContentValues().apply {
                        put("timestamp", item.timestampMs)
                        put("soh", item.sohPct)
                        put("vehicle_name", item.vehicleName)
                    })
                }
            }
            check(sawPart) { "backup set is empty" }
            BackupPlan(
                trips = restoredTrips.values.toList(),
                chargingSessions = restoredSessions.values.toList(),
                batteryHealth = restoredHealth.values.toList(),
            )
        }
        refreshAll()
        restored
    }

    override suspend fun saveChargingSession(session: ChargingSessionRecord, refreshHistory: Boolean) = withContext(Dispatchers.IO) {
        val writable = db.writableDatabase
        writable.transaction {
            delete("charging_samples", "session_id = ?", arrayOf(session.id))
            insertChargingSession(writable, session)
        }
        if (refreshHistory) refreshChargingSessions()
    }

    override suspend fun deleteChargingSession(id: String) = withContext(Dispatchers.IO) {
        val writable = db.writableDatabase
        writable.beginTransaction()
        try {
            writable.delete("charging_samples", "session_id = ?", arrayOf(id))
            writable.delete("charging_sessions", "id = ?", arrayOf(id))
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
        refreshChargingSessions()
    }

    /** One reading per day per vehicle; a second reading on the same day updates the first. */
    suspend fun recordBatteryHealth(sohPct: Double, vehicleName: String, at: Instant = Instant.now()) =
        withContext(Dispatchers.IO) {
            if (!sohPct.isFinite() || sohPct !in 50.0..100.0) return@withContext
            // "One reading per day" means the driver's day. A UTC bucket would merge two
            // local evenings west of UTC and split a local day east of it.
            val zone = ZoneId.systemDefault()
            val day = at.atZone(zone).toLocalDate()
            val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val values = ContentValues().apply {
                put("timestamp", at.toEpochMilli())
                put("soh", sohPct)
                put("vehicle_name", vehicleName)
            }
            db.writableDatabase.transaction {
                val changed = update(
                    "battery_health", values, "timestamp >= ? AND timestamp < ? AND vehicle_name = ?",
                    arrayOf(dayStart.toString(), dayEnd.toString(), vehicleName),
                )
                if (changed == 0) insertOrThrow("battery_health", null, values)
            }
            refreshBatteryHealth()
        }

    private fun ContentValues.putNullable(key: String, value: Double?) {
        if (value == null || !value.isFinite()) putNull(key) else put(key, value)
    }

    private fun insertChargingSession(writable: SQLiteDatabase, session: ChargingSessionRecord) {
        val values = ContentValues().apply {
            put("id", session.id)
            put("start_time", session.startTime.toEpochMilli())
            put("end_time", session.endTime?.toEpochMilli())
            put("start_soc", session.startSocPct)
            put("end_soc", session.endSocPct)
            put("kwh", session.totalKWhDelivered)
            put("peak_power", session.peakPowerKW)
            put("avg_power", session.averagePowerKW)
            put("location_name", session.locationName)
            putNullable("latitude", session.latitude)
            putNullable("longitude", session.longitude)
            putNullable("start_temp", session.startBatteryTempC)
            putNullable("end_temp", session.endBatteryTempC)
            putNullable("start_range", session.startRangeKm)
            putNullable("end_range", session.endRangeKm)
            putNullable("is_dc", session.isDC?.let { if (it) 1 else 0 })
        }
        check(writable.insertWithOnConflict("charging_sessions", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
            "Could not save charging session ${session.id}"
        }
        insertChargingSamples(writable, session.id, session.samples)
    }

    private fun insertChargingSamples(writable: SQLiteDatabase, sessionId: String, samples: List<ChargingSample>) {
        samples.forEach { sample ->
            writable.insertOrThrow("charging_samples", null, ContentValues().apply {
                put("session_id", sessionId)
                put("timestamp", sample.timestamp.toEpochMilli())
                put("soc", sample.socPct)
                put("power", sample.powerKW)
            })
        }
    }

    private fun ContentValues.putNullable(key: String, value: Int?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private suspend fun loadTrips(): List<TripRecord> = withContext(Dispatchers.IO) {
        val trips = mutableListOf<TripRecord>()
        db.readableDatabase.rawQuery(
            "SELECT id, start_time, end_time, distance_km, start_soc, end_soc, kwh_used, kwh_recovered, avg_speed, max_power, max_regen, vehicle_name, energy_complete, distance_complete FROM trips ORDER BY start_time DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                trips += TripRecord(
                    id = cursor.getString(0),
                    startTime = Instant.ofEpochMilli(cursor.getLong(1)),
                    endTime = if (cursor.isNull(2)) null else Instant.ofEpochMilli(cursor.getLong(2)),
                    distanceKm = cursor.getDouble(3),
                    startSocPct = cursor.getDouble(4),
                    endSocPct = cursor.getDouble(5),
                    totalKWhUsed = cursor.getDouble(6),
                    totalKWhRecovered = if (cursor.isNull(7)) null else cursor.getDouble(7),
                    averageSpeedKmH = cursor.getDouble(8),
                    maxPowerKW = cursor.getDouble(9),
                    maxRegenKW = cursor.getDouble(10),
                    vehicleName = cursor.getString(11),
                    energyComplete = cursor.getInt(12) != 0,
                    distanceComplete = cursor.getInt(13) != 0,
                )
            }
        }
        trips
    }

    private suspend fun loadChargingSessions(includeSamples: Boolean = true): List<ChargingSessionRecord> = withContext(Dispatchers.IO) {
        val sessions = mutableListOf<ChargingSessionRecord>()
        db.readableDatabase.rawQuery(
            "SELECT id, start_time, end_time, start_soc, end_soc, kwh, peak_power, avg_power, location_name, latitude, longitude, start_temp, end_temp, start_range, end_range, is_dc FROM charging_sessions ORDER BY start_time DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                sessions += ChargingSessionRecord(
                    id = cursor.getString(0),
                    startTime = Instant.ofEpochMilli(cursor.getLong(1)),
                    endTime = if (cursor.isNull(2)) null else Instant.ofEpochMilli(cursor.getLong(2)),
                    startSocPct = cursor.getDouble(3),
                    endSocPct = cursor.getDouble(4),
                    totalKWhDelivered = cursor.getDouble(5),
                    peakPowerKW = cursor.getDouble(6),
                    averagePowerKW = cursor.getDouble(7),
                    locationName = cursor.getString(8),
                    latitude = if (cursor.isNull(9)) null else cursor.getDouble(9),
                    longitude = if (cursor.isNull(10)) null else cursor.getDouble(10),
                    startBatteryTempC = if (cursor.isNull(11)) null else cursor.getDouble(11),
                    endBatteryTempC = if (cursor.isNull(12)) null else cursor.getDouble(12),
                    startRangeKm = if (cursor.isNull(13)) null else cursor.getDouble(13),
                    endRangeKm = if (cursor.isNull(14)) null else cursor.getDouble(14),
                    isDC = if (cursor.isNull(15)) null else cursor.getInt(15) != 0,
                )
            }
        }
        if (!includeSamples) return@withContext sessions
        // Archived sessions keep their curve: both the card and the detail sheet draw it.
        // One grouped query replaces a per-session query, which cost hundreds of statements
        // per refresh once the history was a few months old.
        val curves = loadAllChargingSamples()
        sessions.map { session -> session.copy(samples = curves[session.id].orEmpty()) }
    }

    private suspend fun loadAllChargingSamples(): Map<String, List<ChargingSample>> = withContext(Dispatchers.IO) {
        val grouped = mutableMapOf<String, MutableList<ChargingSample>>()
        db.readableDatabase.rawQuery(
            "SELECT session_id, timestamp, soc, power FROM charging_samples ORDER BY session_id, timestamp",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                grouped.getOrPut(cursor.getString(0)) { mutableListOf() } += ChargingSample(
                    timestamp = Instant.ofEpochMilli(cursor.getLong(1)),
                    socPct = cursor.getDouble(2),
                    powerKW = cursor.getDouble(3),
                )
            }
        }
        grouped
    }

    private suspend fun loadBatteryHealth(): List<BatteryHealthRecord> = withContext(Dispatchers.IO) {
        val readings = mutableListOf<BatteryHealthRecord>()
        db.readableDatabase.rawQuery(
            "SELECT timestamp, soh, vehicle_name FROM battery_health ORDER BY timestamp",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                readings += BatteryHealthRecord(
                    timestamp = Instant.ofEpochMilli(cursor.getLong(0)),
                    sohPct = cursor.getDouble(1),
                    vehicleName = cursor.getString(2),
                )
            }
        }
        readings
    }
}
