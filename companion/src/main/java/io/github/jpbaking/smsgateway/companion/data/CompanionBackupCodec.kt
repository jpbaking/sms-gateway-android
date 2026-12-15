package io.github.jpbaking.smsgateway.companion.data

import io.github.jpbaking.smsgateway.backup.BackupAppTag
import io.github.jpbaking.smsgateway.backup.BackupException
import io.github.jpbaking.smsgateway.backup.BackupManifest
import io.github.jpbaking.smsgateway.backup.BackupPayload
import io.github.jpbaking.smsgateway.backup.ParsedBackupArchive
import io.github.jpbaking.smsgateway.companion.BuildConfig
import io.github.jpbaking.smsgateway.companion.CompanionApp
import io.github.jpbaking.smsgateway.companion.api.GatewayConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class CompanionBackupSnapshot(
    val gateway: GatewayConfigSnapshot? = null,
    val readBaseline: Long = 0L,
    val readUpTo: Map<String, Long> = emptyMap(),
)

@Serializable
data class GatewayConfigSnapshot(
    val baseUrl: String,
    val apiKey: String,
    val pinnedSha256: String? = null,
    val accessClientId: String? = null,
    val accessClientSecret: String? = null,
)

/**
 * Exports and restores logical Companion backups.
 *
 * Plaintext secrets are written inside the unencrypted `.zip` on export and re-encrypted with
 * the local device's Android Keystore ([SecretBox]) on restore.
 */
object CompanionBackupCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(snapshot: CompanionBackupSnapshot): String = json.encodeToString(snapshot)

    fun decode(dataJson: String): CompanionBackupSnapshot = try {
        json.decodeFromString<CompanionBackupSnapshot>(dataJson)
    } catch (e: Exception) {
        throw BackupException("Backup data is corrupted or unreadable.", e)
    }

    suspend fun export(app: CompanionApp, reason: String): BackupPayload = withContext(Dispatchers.IO) {
        val cfg = app.settings.config.value
        val readUpTo = app.readState.readUpTo.value
        val snapshot = CompanionBackupSnapshot(
            gateway = cfg?.let {
                GatewayConfigSnapshot(
                    baseUrl = it.baseUrl,
                    apiKey = it.apiKey,
                    pinnedSha256 = it.pinnedSha256,
                    accessClientId = it.accessClientId,
                    accessClientSecret = it.accessClientSecret,
                )
            },
            readBaseline = app.readState.baseline.value,
            readUpTo = readUpTo,
        )
        val summary = buildString {
            append(if (cfg != null) "Gateway: ${cfg.baseUrl}" else "No gateway configured")
            append(", ${readUpTo.size} conversation read states")
        }
        val manifest = BackupManifest(
            app = BackupAppTag.COMPANION,
            appVersion = BuildConfig.VERSION_NAME,
            createdAtMs = System.currentTimeMillis(),
            reason = reason,
            encrypted = false,
            summary = summary,
        )
        BackupPayload(manifest = manifest, dataJson = encode(snapshot))
    }

    suspend fun restore(app: CompanionApp, archive: ParsedBackupArchive) = withContext(Dispatchers.IO) {
        val snapshot = decode(archive.dataJson)
        val gw = snapshot.gateway
        if (gw != null) {
            app.settings.save(
                GatewayConfig(
                    baseUrl = gw.baseUrl,
                    apiKey = gw.apiKey,
                    pinnedSha256 = gw.pinnedSha256,
                    accessClientId = gw.accessClientId,
                    accessClientSecret = gw.accessClientSecret,
                ),
            )
        } else {
            app.settings.clear()
        }
        app.readState.replaceAll(snapshot.readBaseline, snapshot.readUpTo)
    }
}
