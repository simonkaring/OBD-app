package com.simonkaring.voltlink.core.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.simonkaring.voltlink.data.HistoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Opt-in mirror of the recorded history into a folder the user picks — Google Drive, OneDrive,
 * a NAS share or local storage, whichever document provider is installed.
 *
 * This is the Android counterpart of the iOS iCloud mirror, with the same rule: a local OBD
 * recorder never uploads history unless the owner turns it on and chooses a destination.
 * A backup contains JSON parts and a completion marker. Restore merges by ID and never deletes.
 */
class CloudBackupService(private val context: Context) {
    companion object {
        const val PREF_FILE = "voltlink_backup"
        const val KEY_ENABLED = "cloud_backup_enabled"
        const val KEY_FOLDER = "cloud_backup_folder"
        const val KEY_LAST_BACKUP = "cloud_backup_last_ms"
        const val FILE_PREFIX = "voltlink-backup-"
        const val MIME_TYPE = "application/json"
        private val FILE_SUFFIX = ".json"

        private val TIMESTAMP = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss")
        private val DISPLAYED = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
        private val MANIFEST_CODEC = Json
    }

    @Serializable
    private data class BackupManifest(val version: Int, val exportedAtMs: Long, val partCount: Int)

    private val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
    private val resolver get() = context.contentResolver

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var folder: Uri?
        get() = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
        private set(value) = prefs.edit().putString(KEY_FOLDER, value?.toString()).apply()

    val lastBackupAt: Instant? get() = prefs.getLong(KEY_LAST_BACKUP, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli)

    val lastBackupLabel: String?
        get() = lastBackupAt?.let { DISPLAYED.format(it.atZone(ZoneId.systemDefault())) }

    /** Keeps the granted read/write access across launches. */
    fun rememberFolder(uri: Uri): Result<Unit> = runCatching {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(uri, flags)
        val old = folder
        folder = uri
        prefs.edit().putBoolean(KEY_ENABLED, true).apply()
        if (old != null && old != uri) {
            releaseFolderGrant(old)
        }
    }

    fun forgetFolder(): Result<Unit> = runCatching {
        folder?.let(::releaseFolderGrant)
        folder = null
    }

    /** "Drive/VoltLink" for the chosen tree, or null when nothing has been picked yet. */
    fun folderLabel(): String? {
        val tree = folder ?: return null
        return runCatching {
            val base = baseDocumentUri(tree)
            resolver.query(base, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull() ?: "Selected folder"
    }

    /** Writes bounded parts and a completion marker; partial sets are never restored. */
    suspend fun backup(store: HistoryStore, at: Instant = Instant.now()): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val tree = requireFolder()
            val stamp = TIMESTAMP.format(at.atZone(ZoneId.systemDefault())) + "-" + UUID.randomUUID()
            val setName = FILE_PREFIX + stamp
            val created = mutableListOf<Uri>()
            var partCount = 0
            try {
                store.writeBackupParts(at.toEpochMilli()) { part ->
                    val name = "$setName-part-${(++partCount).toString().padStart(6, '0')}$FILE_SUFFIX"
                    val fileUri = DocumentsContract.createDocument(resolver, baseDocumentUri(tree), MIME_TYPE, name)
                        ?: error("the folder rejected the new file")
                    created += fileUri
                    resolver.openOutputStream(fileUri)?.use(part::writeTo)
                        ?: error("the folder could not be written")
                }
                val manifest = BackupManifest(HistoryBackup.CURRENT_VERSION, at.toEpochMilli(), partCount)
                val manifestName = "$setName-complete-${partCount.toString().padStart(6, '0')}$FILE_SUFFIX"
                val manifestUri = DocumentsContract.createDocument(resolver, baseDocumentUri(tree), MIME_TYPE, manifestName)
                    ?: error("the folder rejected the completion marker")
                created += manifestUri
                resolver.openOutputStream(manifestUri)?.use {
                    it.write(MANIFEST_CODEC.encodeToString(BackupManifest.serializer(), manifest).toByteArray(Charsets.UTF_8))
                } ?: error("the folder could not save the completion marker")
            } catch (e: Exception) {
                created.forEach { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
                throw e
            }
            prefs.edit().putLong(KEY_LAST_BACKUP, at.toEpochMilli()).apply()
            "$setName-complete-${partCount.toString().padStart(6, '0')}$FILE_SUFFIX"
        }
    }

    /** Reads the newest backup in the folder and merges the rows this device does not have. */
    suspend fun restore(store: HistoryStore): Result<BackupPlan> = withContext(Dispatchers.IO) {
        runCatching {
            val tree = requireFolder()
            val files = backups(tree)
            if (files.isEmpty()) error("no VoltLink backup in this folder")
            var lastError: Exception? = null
            for (set in files.groupBy { it.setId }.values.sortedBy { group ->
                BackupFileOrder(group.maxOf { it.modifiedMs }, group.maxOf { it.name })
            }) {
                val validated = try {
                    validateSet(set)
                } catch (e: Exception) {
                    lastError = e
                    continue
                }
                val parts = sequence {
                    validated.parts.sortedBy { it.partIndex }.forEach { yield(readBackup(it.uri)) }
                }
                return@runCatching store.restoreParts(parts)
            }
            error("no readable VoltLink backup in this folder (${lastError?.message ?: "unknown error"})")
        }
    }

    private data class BackupFile(
        val name: String,
        val setId: String,
        val partIndex: Int,
        val partCount: Int?,
        val isNewFormat: Boolean,
        val isManifest: Boolean,
        val uri: Uri,
        val modifiedMs: Long,
    )

    private data class ValidatedSet(val parts: List<BackupFile>)

    private fun validateSet(set: List<BackupFile>): ValidatedSet {
        val manifestFile = set.singleOrNull { it.isManifest }
        val partFiles = set.filterNot { it.isManifest }
        var manifestVersion: Int? = null
        val expected = if (manifestFile != null) {
            val manifest = MANIFEST_CODEC.decodeFromString(
                BackupManifest.serializer(),
                readText(manifestFile.uri),
            )
            require(manifest.version in 1..HistoryBackup.CURRENT_VERSION && manifest.partCount > 0) {
                "unsupported or empty backup set"
            }
            manifestVersion = manifest.version
            require(partFiles.size == manifest.partCount && partFiles.map { it.partIndex }.toSet() ==
                (1..manifest.partCount).toSet()
            ) { "backup set is incomplete" }
            manifest.partCount to manifest.exportedAtMs
        } else {
            require(set.none { it.isNewFormat }) { "backup completion marker is missing" }
            val count = set.first().partCount ?: 1
            require(set.size == count && set.all { it.partCount == count } &&
                partFiles.map { it.partIndex }.toSet() == (1..count).toSet()
            ) { "backup set is incomplete" }
            count to null
        }
        var first: HistoryBackup? = null
        partFiles.sortedBy { it.partIndex }.forEach { file ->
            val part = readBackup(file.uri)
            require(part.trips.isNotEmpty() || part.chargingSessions.isNotEmpty() || part.batteryHealth.isNotEmpty() ||
                partFiles.size == 1
            ) { "empty backup part" }
            val reference = first
            require(reference == null || (part.version == reference.version && part.exportedAtMs == reference.exportedAtMs)) {
                "backup set parts do not match"
            }
            first = part
        }
        require(first != null) { "backup set has no parts" }
        require(manifestVersion == null || manifestVersion == first!!.version) { "backup manifest does not match" }
        require(expected.second == null || expected.second == first!!.exportedAtMs) { "backup manifest does not match" }
        return ValidatedSet(partFiles)
    }

    private fun backups(tree: Uri): List<BackupFile> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree,
            DocumentsContract.getTreeDocumentId(tree),
        )
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val files = mutableListOf<BackupFile>()
        resolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(1) ?: continue
                if (!name.startsWith(FILE_PREFIX) || !name.endsWith(FILE_SUFFIX)) continue
                val newFormat = Regex("""^${Regex.escape(FILE_PREFIX)}(\d{8}-\d{6})-([0-9a-fA-F-]{36})-(part|complete)-(\d{6})\.json$""").matchEntire(name)
                val oldFormat = Regex("""^${Regex.escape(FILE_PREFIX)}(\d{8}-\d{6})(?:-part-(\d{4})-of-(\d{4}))?\.json$""").matchEntire(name)
                val match = newFormat ?: oldFormat ?: continue
                val stamp = runCatching {
                    LocalDateTime.parse(match.groupValues[1], TIMESTAMP).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }.getOrNull() ?: 0L
                val isNew = newFormat != null
                val isManifest = isNew && match.groupValues[3] == "complete"
                val index = if (isNew) match.groupValues[4].toIntOrNull() ?: continue else match.groupValues[2].toIntOrNull() ?: 1
                val count = if (isNew) null else match.groupValues[3].toIntOrNull() ?: 1
                val setId = if (isNew) match.groupValues[1] + "-" + match.groupValues[2] else {
                    match.groupValues[1] + if (match.groupValues[2].isEmpty()) "-legacy" else "-parts"
                }
                if (index <= 0) continue
                if (count != null && index !in 1..count) continue
                files += BackupFile(
                    name = name,
                    setId = setId,
                    partIndex = index,
                    partCount = count,
                    isNewFormat = isNew,
                    isManifest = isManifest,
                    uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)),
                    modifiedMs = (if (cursor.isNull(2)) 0L else cursor.getLong(2)).takeIf { it > 0 } ?: stamp,
                )
            }
        }
        return files
    }

    /** Reads at most [HistoryBackup.MAX_TEXT_BYTES]. */
    private fun readBackup(uri: Uri): HistoryBackup = HistoryBackup.fromJson(readText(uri))

    private fun readText(uri: Uri): String {
        val stream = resolver.openInputStream(uri) ?: error("the backup file could not be read")
        stream.use {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = it.read(buffer)
                if (read < 0) break
                total += read
                if (total > HistoryBackup.MAX_TEXT_BYTES) error(HistoryBackup.SIZE_ERROR)
                out.write(buffer, 0, read)
            }
            return out.toString("UTF-8")
        }
    }

    private fun requireFolder(): Uri = folder ?: error("choose a backup folder first")

    private fun releaseFolderGrant(uri: Uri) {
        val permission = resolver.persistedUriPermissions.firstOrNull { it.uri == uri } ?: return
        val flags = (if (permission.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (permission.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        if (flags != 0) resolver.releasePersistableUriPermission(uri, flags)
    }

    private fun baseDocumentUri(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
}

internal data class BackupFileOrder(val modifiedMs: Long, val name: String) : Comparable<BackupFileOrder> {
    override fun compareTo(other: BackupFileOrder): Int =
        compareValuesBy(other, this, BackupFileOrder::modifiedMs, BackupFileOrder::name)
}
