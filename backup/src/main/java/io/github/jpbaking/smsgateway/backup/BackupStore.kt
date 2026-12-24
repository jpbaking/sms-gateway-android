package io.github.jpbaking.smsgateway.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Storage Access Framework (SAF) operations for reading, writing, and pruning backup `.zip` files
 * inside a user-selected directory.
 */
object BackupStore {
    private const val FILENAME_DATE_PATTERN = "yyyyMMdd-HHmmss"

    /**
     * Takes persistable read+write URI permission for [treeUri] and returns a human-readable
     * folder name, or throws [BackupException] if the folder is not writable.
     */
    fun takeFolderPermission(context: Context, treeUri: Uri): String {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (e: SecurityException) {
            throw BackupException("Could not persist access to the selected backup folder.", e)
        }
        val dir = DocumentFile.fromTreeUri(context, treeUri)
        if (dir == null || !dir.exists() || !dir.isDirectory || !dir.canWrite()) {
            throw BackupException("The selected folder is not writable.")
        }
        return dir.name?.takeIf { it.isNotBlank() } ?: treeUri.lastPathSegment ?: "Selected folder"
    }

    /** Returns true if [treeUriString] still has a persisted, writable directory grant. */
    fun hasWritableFolder(context: Context, treeUriString: String?): Boolean {
        if (treeUriString.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return false
        val hasGrant = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!hasGrant) return false
        val dir = DocumentFile.fromTreeUri(context, uri) ?: return false
        return dir.exists() && dir.isDirectory && dir.canWrite()
    }

    /**
     * Writes a timestamped `.zip` backup into [treeUriString] and prunes older backups matching
     * [filePrefix] so at most [keepLast] remain. Returns the created file name.
     */
    suspend fun writeBackup(
        context: Context,
        treeUriString: String?,
        filePrefix: String,
        manifest: BackupManifest,
        dataJson: String,
        keepLast: Int,
    ): String = withContext(Dispatchers.IO) {
        if (treeUriString.isNullOrBlank()) {
            throw BackupException("No backup folder selected.")
        }
        val uri = Uri.parse(treeUriString)
        val dir = DocumentFile.fromTreeUri(context, uri)
            ?.takeIf { it.exists() && it.isDirectory && it.canWrite() }
            ?: throw BackupException("Backup folder is no longer accessible. Select a backup folder again.")

        val stamp = SimpleDateFormat(FILENAME_DATE_PATTERN, Locale.US).format(Date(manifest.createdAtMs))
        val safeReason = manifest.reason.lowercase(Locale.US).replace(Regex("[^a-z0-9_-]"), "")
            .ifBlank { "manual" }
        val fileName = "$filePrefix-$stamp-$safeReason.zip"

        val doc = dir.createFile(BackupArchive.MIME_ZIP, fileName)
            ?: throw BackupException("Could not create backup file in the selected folder.")

        try {
            val out = context.contentResolver.openOutputStream(doc.uri)
                ?: throw BackupException("Could not open backup file for writing.")
            out.use { BackupArchive.writeZip(it, manifest, dataJson) }
        } catch (e: Exception) {
            runCatching { doc.delete() }
            if (e is BackupException) throw e
            throw BackupException("Failed to write backup: ${e.message ?: e.javaClass.simpleName}", e)
        }

        pruneOldBackups(dir, filePrefix, keepLast)
        doc.name ?: fileName
    }

    /** Reads and validates a backup `.zip` file chosen by the user. */
    suspend fun readBackup(
        context: Context,
        fileUri: Uri,
        expectedAppTag: String,
    ): ParsedBackupArchive = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(fileUri)
            ?: throw BackupException("Could not open the selected backup file.")
        try {
            input.use { BackupArchive.readZip(it, expectedAppTag) }
        } catch (e: BackupException) {
            throw e
        } catch (e: IOException) {
            throw BackupException("This file is damaged or isn't a backup.", e)
        }
    }

    private fun pruneOldBackups(dir: DocumentFile, filePrefix: String, keepLast: Int) {
        val matching = dir.listFiles().filter { file ->
            file.isFile && isManagedBackupFile(file.name, filePrefix)
        }
        val toDelete = selectFilesToPrune(
            namesWithTimestamps = matching.map { (it.name ?: "") to it.lastModified() },
            keepLast = keepLast,
        ).toSet()
        matching.forEach { file ->
            if ((file.name ?: "") in toDelete) {
                runCatching { file.delete() }
            }
        }
    }

    internal fun isManagedBackupFile(name: String?, filePrefix: String): Boolean =
        name != null && name.startsWith("$filePrefix-") && name.endsWith(".zip", ignoreCase = true)

    /**
     * Pure pruning selector (testable on JVM): keeps the newest [keepLast] files ordered by
     * filename descending (since filenames contain `yyyyMMdd-HHmmss`) with `lastModified` tie-break.
     */
    internal fun selectFilesToPrune(
        namesWithTimestamps: List<Pair<String, Long>>,
        keepLast: Int,
    ): List<String> {
        val limit = keepLast.coerceAtLeast(1)
        if (namesWithTimestamps.size <= limit) return emptyList()
        val sortedNewestFirst = namesWithTimestamps.sortedWith(
            compareByDescending<Pair<String, Long>> { it.first }.thenByDescending { it.second },
        )
        return sortedNewestFirst.drop(limit).map { it.first }
    }
}
