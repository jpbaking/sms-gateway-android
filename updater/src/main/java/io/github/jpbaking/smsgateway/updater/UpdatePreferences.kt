package io.github.jpbaking.smsgateway.updater

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** How often the opt-in background auto-update check runs. */
enum class UpdateFrequency(val label: String, val intervalDays: Long) {
    DAILY("Daily", 1L),
    WEEKLY("Weekly", 7L),
    MONTHLY("Monthly", 30L),
    ;

    companion object {
        fun fromName(name: String?): UpdateFrequency =
            entries.firstOrNull { it.name == name } ?: WEEKLY
    }
}

/** Snapshot of user preferences for the updater. */
data class UpdateConfig(
    val autoUpdateEnabled: Boolean = false,
    val frequency: UpdateFrequency = UpdateFrequency.WEEKLY,
    /** Background checks and downloads wait for Wi-Fi or another unmetered network. */
    val wifiOnly: Boolean = true,
    val lastCheckedAtMs: Long = 0L,
)

/** A release discovered (and possibly pre-downloaded) by a background check. */
@Serializable
data class PendingUpdate(
    val release: ReleaseInfo,
    val isMajorUpgrade: Boolean,
    val downloadedFilePath: String? = null,
    val verifiedSha256: Boolean = false,
    /** Android refused to install it unattended, so the background check doesn't try again. */
    val autoInstallFailed: Boolean = false,
)

/** SharedPreferences storage for opt-in auto-update settings and persisted background check state. */
class UpdatePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun loadConfig(): UpdateConfig = UpdateConfig(
        autoUpdateEnabled = prefs.getBoolean(KEY_AUTO_ENABLED, false),
        frequency = UpdateFrequency.fromName(prefs.getString(KEY_FREQUENCY, null)),
        wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
        lastCheckedAtMs = prefs.getLong(KEY_LAST_CHECKED, 0L),
    )

    fun setAutoUpdateEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ENABLED, enabled).apply()
    }

    fun setFrequency(frequency: UpdateFrequency) {
        prefs.edit().putString(KEY_FREQUENCY, frequency.name).apply()
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, wifiOnly).apply()
    }

    fun setLastCheckedAtMs(timestampMs: Long) {
        prefs.edit().putLong(KEY_LAST_CHECKED, timestampMs).apply()
    }

    fun loadPendingUpdate(): PendingUpdate? {
        val raw = prefs.getString(KEY_PENDING_UPDATE, null) ?: return null
        return runCatching { json.decodeFromString<PendingUpdate>(raw) }.getOrNull()
    }

    fun savePendingUpdate(pending: PendingUpdate?) {
        val editor = prefs.edit()
        if (pending == null) {
            editor.remove(KEY_PENDING_UPDATE)
        } else {
            editor.putString(KEY_PENDING_UPDATE, json.encodeToString(pending))
        }
        editor.apply()
    }

    companion object {
        private const val PREFS_NAME = "app_updater"
        private const val KEY_AUTO_ENABLED = "auto_update_enabled"
        private const val KEY_FREQUENCY = "update_frequency"
        private const val KEY_WIFI_ONLY = "update_wifi_only"
        private const val KEY_LAST_CHECKED = "last_checked_at_ms"
        private const val KEY_PENDING_UPDATE = "pending_update_json"
    }
}
