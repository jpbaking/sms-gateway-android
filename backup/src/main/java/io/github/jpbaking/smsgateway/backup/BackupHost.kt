package io.github.jpbaking.smsgateway.backup

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

data class BackupPayload(
    val manifest: BackupManifest,
    val dataJson: String,
)

/**
 * Implemented by each app's `Application` class so both [BackupManager] and background workers
 * ([ScheduledBackupWorker], pre-update backup in `:updater`) can export and restore app-specific
 * data without circular module dependencies.
 */
interface BackupHost {
    val backupAppTag: String
    val backupFilePrefix: String
    val backupManager: BackupManager

    /** Builds an unencrypted logical JSON snapshot of the app's current data. */
    suspend fun exportBackupPayload(reason: String): BackupPayload

    /** Replaces all app data with [archive] (stopping/restarting live services if needed). */
    suspend fun importBackupPayload(archive: ParsedBackupArchive)

    /** Called just before the app installs its own update, which kills the running process. */
    fun beforeSelfUpdate() {}
}

sealed interface BackupUiState {
    data object Idle : BackupUiState
    data class Busy(val message: String) : BackupUiState
    data class Success(val message: String) : BackupUiState
    data class Error(val message: String) : BackupUiState
}

/**
 * Application-scoped coordinator for SAF backup folder management, manual backups, scheduled
 * backups, pre-update backups, and manual restores.
 */
class BackupManager(
    context: Context,
    private val host: BackupHost,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val appContext = context.applicationContext
    private val prefs = BackupPreferences(appContext)

    private val _config = MutableStateFlow(prefs.load())
    val config: StateFlow<BackupConfig> = _config.asStateFlow()

    private val _state = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    init {
        syncSchedule(_config.value)
    }

    fun refreshConfig() {
        _config.value = prefs.load()
    }

    fun hasWritableFolder(): Boolean =
        BackupStore.hasWritableFolder(appContext, _config.value.treeUri)

    fun setBackupFolder(treeUri: Uri): Result<String> = runCatching {
        val name = BackupStore.takeFolderPermission(appContext, treeUri)
        prefs.setFolder(treeUri.toString(), name)
        _config.value = prefs.load()
        name
    }.onFailure { err ->
        _state.value = BackupUiState.Error(err.message ?: "Could not use selected folder.")
    }

    fun setScheduledEnabled(enabled: Boolean) {
        if (enabled && !hasWritableFolder()) {
            _state.value = BackupUiState.Error("Select a backup folder before enabling scheduled backups.")
            return
        }
        prefs.setScheduledEnabled(enabled)
        val updated = prefs.load()
        _config.value = updated
        syncSchedule(updated)
    }

    fun setFrequency(frequency: BackupFrequency) {
        prefs.setFrequency(frequency)
        val updated = prefs.load()
        _config.value = updated
        syncSchedule(updated)
    }

    fun setKeepLast(count: Int) {
        prefs.setKeepLast(count)
        _config.value = prefs.load()
    }

    fun runManualBackup() {
        if (_state.value is BackupUiState.Busy) return
        _state.value = BackupUiState.Busy("Creating backup…")
        scope.launch {
            runBackupNow(reason = "manual")
                .onSuccess { fileName ->
                    _state.value = BackupUiState.Success("Backup saved: $fileName")
                }
                .onFailure { err ->
                    _state.value = BackupUiState.Error(err.message ?: "Backup failed.")
                }
        }
    }

    /**
     * Runs a backup synchronously (for [ScheduledBackupWorker] and pre-update backups in `:updater`).
     * Returns the created filename on success, or failure if the folder is missing/unwritable.
     */
    suspend fun runBackupNow(reason: String): Result<String> = runCatching {
        val cfg = prefs.load()
        if (!BackupStore.hasWritableFolder(appContext, cfg.treeUri)) {
            throw BackupException("No writable backup folder configured.")
        }
        val payload = host.exportBackupPayload(reason)
        val fileName = BackupStore.writeBackup(
            context = appContext,
            treeUriString = cfg.treeUri,
            filePrefix = host.backupFilePrefix,
            manifest = payload.manifest,
            dataJson = payload.dataJson,
            keepLast = cfg.keepLast,
        )
        prefs.recordSuccess(payload.manifest.createdAtMs, fileName)
        _config.value = prefs.load()
        fileName
    }.onFailure { err ->
        prefs.recordError(err.message ?: "Backup failed.")
        _config.value = prefs.load()
    }

    /** Reads and validates a user-selected backup file for preview before confirming restore. */
    suspend fun inspectBackup(fileUri: Uri): Result<ParsedBackupArchive> = runCatching {
        clearStatus() // The result of an earlier backup or restore says nothing about this file.
        BackupStore.readBackup(appContext, fileUri, host.backupAppTag)
    }

    /** Replaces all app data with [archive]. */
    fun restore(archive: ParsedBackupArchive) {
        if (_state.value is BackupUiState.Busy) return
        _state.value = BackupUiState.Busy("Restoring backup…")
        scope.launch {
            runCatching { host.importBackupPayload(archive) }
                .onSuccess {
                    _state.value = BackupUiState.Success("Backup restored successfully.")
                }
                .onFailure { err ->
                    _state.value = BackupUiState.Error(err.message ?: "Restore failed.")
                }
        }
    }

    fun clearStatus() {
        if (_state.value !is BackupUiState.Busy) {
            _state.value = BackupUiState.Idle
        }
    }

    private fun syncSchedule(cfg: BackupConfig) {
        // Doesn't look at the folder: storage may not be mounted yet when the app starts, and that
        // must not switch the schedule off. The worker records an error if it can't write.
        if (cfg.scheduledEnabled) {
            ScheduledBackupWorker.schedule(appContext, cfg.frequency)
        } else {
            ScheduledBackupWorker.cancel(appContext)
        }
    }

    companion object {
        const val UNENCRYPTED_WARNING =
            "Backups are saved as unencrypted .zip files. Anyone with access to the backup folder " +
                "can read your saved messages, settings, and API keys / secrets."
    }
}

/** Periodic WorkManager job for opt-in scheduled backups (Daily / Weekly / Monthly). */
class ScheduledBackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val host = applicationContext as? BackupHost ?: return Result.success()
        val prefs = BackupPreferences(applicationContext)
        if (!prefs.load().scheduledEnabled) return Result.success()

        val outcome = host.backupManager.runBackupNow(reason = "scheduled")
        return if (outcome.isSuccess) Result.success() else Result.failure()
    }

    companion object {
        private const val WORK_NAME = "scheduled_app_backup"

        fun schedule(context: Context, frequency: BackupFrequency) {
            val request = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(
                frequency.intervalDays,
                TimeUnit.DAYS,
            ).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
        }
    }
}
