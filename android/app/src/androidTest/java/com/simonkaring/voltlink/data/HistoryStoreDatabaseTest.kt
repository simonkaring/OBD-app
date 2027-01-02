package com.simonkaring.voltlink.data

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.simonkaring.voltlink.core.backup.BackupBatteryHealth
import com.simonkaring.voltlink.core.backup.HistoryBackup
import com.simonkaring.voltlink.core.backup.BackupTrip
import com.simonkaring.voltlink.core.backup.BackupTripSample
import com.simonkaring.voltlink.core.telemetry.TelemetrySnapshot
import com.simonkaring.voltlink.services.ChargingTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

class HistoryStoreDatabaseTest {
    private suspend fun HistoryStore.backupSnapshot(): HistoryBackup {
        val parts = mutableListOf<HistoryBackup>()
        writeBackupParts(1L) { parts += it }
        return parts.single()
    }

    @Test
    fun versionThreeTripsMigrateWithUnknownDistanceCompleteness() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "history-test-${UUID.randomUUID()}.db"
        val isolated = DatabaseContext(context, dbName)
        val start = Instant.parse("2026-10-24T07:30:00Z")
        try {
            VoltLinkDatabase(isolated, dbName, 3).use { legacy ->
                legacy.writableDatabase.execSQL(
                    """INSERT INTO trips(
                        id, start_time, distance_km, start_soc, end_soc, kwh_used,
                        avg_speed, max_power, max_regen, vehicle_name, energy_complete
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    arrayOf("legacy", start.toEpochMilli(), 12.0, 80.0, 70.0, 4.0, 50.0, 20.0, 0.0, "EQA", 1),
                )
            }
            val store = HistoryStore(isolated, CoroutineScope(Dispatchers.Unconfined))
            val restored = store.backupSnapshot().trips.single()
            assertEquals("legacy", restored.id)
            assertEquals(false, restored.distanceComplete)
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun invalidSampleRollsBackWholeRestore() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "history-test-${UUID.randomUUID()}.db"
        val store = HistoryStore(DatabaseContext(context, dbName), CoroutineScope(Dispatchers.Unconfined))
        try {
            // SQLite stores NaN as NULL, violating the sample's NOT NULL constraint.
            val invalid = BackupTripSample(1L, speedKmH = Double.NaN)
            val parts = sequenceOf(
                HistoryBackup(trips = listOf(BackupTrip("first", 0L))),
                HistoryBackup(trips = listOf(BackupTrip("second", 1L, samples = listOf(invalid)))),
            )
            assertTrue(runCatching { store.restoreParts(parts) }.isFailure)
            assertTrue(store.backupSnapshot().isEmpty)
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun interruptedChargeSurvivesReopeningDatabase() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "history-test-${UUID.randomUUID()}.db"
        val isolated = DatabaseContext(context, dbName)
        try {
            val start = Instant.now()
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val store = HistoryStore(isolated, scope)
            val reading = TelemetrySnapshot(
                timestamp = start, stateOfChargePct = 40.0, isCharging = true, chargePowerKW = 36.0,
            )
            kotlinx.coroutines.coroutineScope {
                val recording = ChargingTracker(this, store)
                recording.onTelemetry(reading, 80.0)
                recording.onTelemetry(reading.copy(timestamp = start.plusSeconds(60)), 80.0)
            }
            val recovered = HistoryStore(isolated, scope).backupSnapshot().chargingSessions.single()
            assertEquals(0.6, recovered.totalKWhDelivered, 0.001)
            assertEquals(start.plusSeconds(60).toEpochMilli(), recovered.endTimeMs)
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun restoreChecksRealDatabaseAndGroupsTripSamples() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "history-test-${UUID.randomUUID()}.db"
        val store = HistoryStore(DatabaseContext(context, dbName), CoroutineScope(Dispatchers.Unconfined))
        try {
            val start = Instant.parse("2026-10-24T07:30:00Z")
            val original = TripRecord(
                id = "existing", startTime = start, distanceKm = 12.0,
                energyComplete = false, distanceComplete = false,
            )
            store.saveTrip(original, listOf(TripSample(start, speedKmH = 10.0)))
            val backup = HistoryBackup(
                trips = listOf(
                    BackupTrip("existing", start.toEpochMilli(), distanceKm = 99.0),
                    BackupTrip("new", start.plusSeconds(5).toEpochMilli(), distanceKm = 8.0,
                        samples = listOf(
                            BackupTripSample(start.toEpochMilli(), speedKmH = 20.0),
                            BackupTripSample(start.plusSeconds(1).toEpochMilli(), speedKmH = 30.0),
                        )),
                ),
                chargingSessions = emptyList(),
                batteryHealth = emptyList(),
            )

            assertEquals(listOf("new"), store.restore(backup).trips.map { it.id })

            val rows = store.backupSnapshot().trips.associateBy { it.id }
            assertEquals(2, rows.size)
            assertEquals(12.0, rows.getValue("existing").distanceKm, 0.0)
            assertEquals(false, rows.getValue("existing").energyComplete)
            assertEquals(false, rows.getValue("existing").distanceComplete)
            assertEquals(listOf(20.0, 30.0), rows.getValue("new").samples.map { it.speedKmH })
            assertEquals(10.0, rows.getValue("existing").samples.single().speedKmH, 0.0)
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun restoreKeepsExistingBatteryReadingForLocalDay() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "history-test-${UUID.randomUUID()}.db"
        val store = HistoryStore(DatabaseContext(context, dbName), CoroutineScope(Dispatchers.Unconfined))
        try {
            val at = Instant.parse("2026-10-24T07:30:00Z")
            store.recordBatteryHealth(97.0, "EQA", at)
            store.restore(HistoryBackup(
                trips = emptyList(),
                chargingSessions = emptyList(),
                batteryHealth = listOf(BackupBatteryHealth(at.plusSeconds(3600).toEpochMilli(), 88.0, "EQA")),
            ))
            assertEquals(97.0, store.backupSnapshot().batteryHealth.single().sohPct, 0.0)
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    private class DatabaseContext(context: Context, private val dbName: String) : android.content.ContextWrapper(context) {
        override fun getApplicationContext(): Context = this
        override fun getDatabasePath(name: String) = super.getDatabasePath(dbName)

        override fun openOrCreateDatabase(
            name: String,
            mode: Int,
            factory: android.database.sqlite.SQLiteDatabase.CursorFactory?,
        ) = super.openOrCreateDatabase(dbName, mode, factory)

        override fun openOrCreateDatabase(
            name: String,
            mode: Int,
            factory: android.database.sqlite.SQLiteDatabase.CursorFactory?,
            errorHandler: android.database.DatabaseErrorHandler?,
        ) = super.openOrCreateDatabase(dbName, mode, factory, errorHandler)
    }
}
