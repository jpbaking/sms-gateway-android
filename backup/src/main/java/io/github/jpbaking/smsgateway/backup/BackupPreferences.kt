package io.github.jpbaking.smsgateway.backup

import android.content.Context

enum class BackupFrequency(val label: String, val intervalDays: Long) {
    DAILY("Daily", 1L),
    WEEKLY("Weekly", 7L),
    MONTHLY("Monthly", 30L),
    ;

    companion object {
        fun fromName(name: String?): BackupFrequency =
            entries.firstOrNull { it.name == name } ?: WEEKLY
    }
}

data class BackupConfig(
    val treeUri: String? = null,
    val folderDisplayName: String? = null,
    val scheduledEnabled: Boolean = false,
    val frequency: BackupFrequency = BackupFrequency.WEEKLY,
    val keepLast: Int = DEFAULT_KEEP_LAST,
    val lastBackupAtMs: Long = 0L,
    val lastBackupFileName: String? = null,
    val lastBackupError: String? = null,
) {
    val hasFolder: Boolean get() = !treeUri.isNullOrBlank()

    companion object {
        const val DEFAULT_KEEP_LAST = 5
        val KEEP_LAST_OPTIONS = listOf(3, 5, 10, 20)
    }
}

/** SharedPreferences storage for backup folder URI, schedule, retention, and last-run status. */
class BackupPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): BackupConfig = BackupConfig(
        treeUri = prefs.getString(KEY_TREE_URI, null),
        folderDisplayName = prefs.getString(KEY_FOLDER_NAME, null),
        scheduledEnabled = prefs.getBoolean(KEY_SCHEDULED_ENABLED, false),
        frequency = BackupFrequency.fromName(prefs.getString(KEY_FREQUENCY, null)),
        keepLast = prefs.getInt(KEY_KEEP_LAST, BackupConfig.DEFAULT_KEEP_LAST).coerceAtLeast(1),
        lastBackupAtMs = prefs.getLong(KEY_LAST_BACKUP_AT, 0L),
        lastBackupFileName = prefs.getString(KEY_LAST_FILE_NAME, null),
        lastBackupError = prefs.getString(KEY_LAST_ERROR, null),
    )

    fun setFolder(treeUri: String?, displayName: String?) {
        prefs.edit().apply {
            if (treeUri.isNullOrBlank()) {
                remove(KEY_TREE_URI)
                remove(KEY_FOLDER_NAME)
            } else {
                putString(KEY_TREE_URI, treeUri)
                putString(KEY_FOLDER_NAME, displayName)
            }
        }.apply()
    }

    fun setScheduledEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SCHEDULED_ENABLED, enabled).apply()
    }

    fun setFrequency(frequency: BackupFrequency) {
        prefs.edit().putString(KEY_FREQUENCY, frequency.name).apply()
    }

    fun setKeepLast(count: Int) {
        prefs.edit().putInt(KEY_KEEP_LAST, count.coerceAtLeast(1)).apply()
    }

    fun recordSuccess(timestampMs: Long, fileName: String) {
        prefs.edit()
            .putLong(KEY_LAST_BACKUP_AT, timestampMs)
            .putString(KEY_LAST_FILE_NAME, fileName)
            .remove(KEY_LAST_ERROR)
            .apply()
    }

    fun recordError(message: String) {
        prefs.edit().putString(KEY_LAST_ERROR, message).apply()
    }

    companion object {
        private const val PREFS_NAME = "app_backup"
        private const val KEY_TREE_URI = "tree_uri"
        private const val KEY_FOLDER_NAME = "folder_name"
        private const val KEY_SCHEDULED_ENABLED = "scheduled_enabled"
        private const val KEY_FREQUENCY = "frequency"
        private const val KEY_KEEP_LAST = "keep_last"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at_ms"
        private const val KEY_LAST_FILE_NAME = "last_file_name"
        private const val KEY_LAST_ERROR = "last_error"
    }
}
