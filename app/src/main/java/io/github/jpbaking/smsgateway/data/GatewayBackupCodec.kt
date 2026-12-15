package io.github.jpbaking.smsgateway.data

import androidx.room.withTransaction
import io.github.jpbaking.smsgateway.BuildConfig
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.backup.BackupAppTag
import io.github.jpbaking.smsgateway.backup.BackupException
import io.github.jpbaking.smsgateway.backup.BackupManifest
import io.github.jpbaking.smsgateway.backup.BackupPayload
import io.github.jpbaking.smsgateway.backup.ParsedBackupArchive
import io.github.jpbaking.smsgateway.net.ListenMode
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.ServerState
import io.github.jpbaking.smsgateway.tls.TlsMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class GatewayBackupSnapshot(
    val settings: GatewaySettingsSnapshot,
    val messages: List<MessageSnapshot> = emptyList(),
    val webhooks: List<WebhookSnapshot> = emptyList(),
    val apiKeys: List<ApiKeySnapshot> = emptyList(),
)

@Serializable
data class GatewaySettingsSnapshot(
    val port: Int = Settings.DEFAULT_PORT,
    val autoStart: Boolean = false,
    val webhookRetryIntervalSeconds: Int = Settings.DEFAULT_RETRY_INTERVAL_SECONDS,
    val webhookRetryMaxHours: Int = Settings.DEFAULT_RETRY_MAX_HOURS,
    val messageRetentionDays: Int = Settings.DEFAULT_RETENTION_DAYS,
    val tunnelEnabled: Boolean = false,
    val tunnelMode: String = TunnelMode.TOKEN.name,
    val tunnelToken: String? = null,
    val tunnelHostname: String = "",
    val eventStreamEnabled: Boolean = false,
    val httpsEnabled: Boolean = false,
    val httpsPort: Int = Settings.DEFAULT_HTTPS_PORT,
    val httpOnLan: Boolean = false,
    val listenMode: String = ListenMode.LAN.name,
    val allowTailscale: Boolean = false,
    val webhooksPhoneOnly: Boolean = false,
    val tlsSource: String? = null,
    val tlsCertPem: String? = null,
    val tlsPrivateKeyPem: String? = null,
)

@Serializable
data class MessageSnapshot(
    val id: String,
    val direction: String,
    val phoneNumber: String,
    val body: String,
    val subscriptionId: Int,
    val simSlot: Int,
    val status: String,
    val partCount: Int = 1,
    val partsSent: Int = 0,
    val partsDelivered: Int = 0,
    val error: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val apiKeyId: String? = null,
    val apiKeyName: String? = null,
)

@Serializable
data class WebhookSnapshot(
    val id: String,
    val url: String,
    val events: String,
    val secret: String,
    val createdAt: Long,
    val headers: List<StoredHeader> = emptyList(),
    val insecure: Boolean = false,
    val createdByKeyId: String? = null,
    val createdByKeyName: String? = null,
    val createdVia: String = WebhookOrigin.UNKNOWN,
    val enabled: Boolean = true,
    val tlsFingerprints: String? = null,
)

@Serializable
data class ApiKeySnapshot(
    val id: String,
    val name: String,
    val keyHash: String,
    val keyPrefix: String,
    val createdAt: Long,
    val lastUsedAt: Long? = null,
    val scopes: String,
    val enabled: Boolean = true,
    val needsReview: Boolean = false,
    val countries: String? = null,
    val maxParts: Int = 0,
    val ratePerMinute: Int = 0,
    val ratePerDay: Int = 0,
)

/**
 * Exports and restores logical Gateway backups.
 *
 * Decrypts [SecretBox]-protected values on export (plain JSON inside the `.zip`) and re-encrypts
 * them with the local device's Android Keystore on restore, so backups remain portable across
 * reinstalls and devices.
 */
object GatewayBackupCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(snapshot: GatewayBackupSnapshot): String = json.encodeToString(snapshot)

    fun decode(dataJson: String): GatewayBackupSnapshot = try {
        json.decodeFromString<GatewayBackupSnapshot>(dataJson)
    } catch (e: Exception) {
        throw BackupException("Backup data is corrupted or unreadable.", e)
    }

    suspend fun export(app: GatewayApp, reason: String): BackupPayload = withContext(Dispatchers.IO) {
        val s = app.settings
        val tls = s.tlsMaterial()
        val settingsSnap = GatewaySettingsSnapshot(
            port = s.port,
            autoStart = s.autoStart,
            webhookRetryIntervalSeconds = s.webhookRetryIntervalSeconds,
            webhookRetryMaxHours = s.webhookRetryMaxHours,
            messageRetentionDays = s.messageRetentionDays,
            tunnelEnabled = s.tunnelEnabled,
            tunnelMode = s.tunnelMode.name,
            tunnelToken = s.tunnelToken,
            tunnelHostname = s.tunnelHostname,
            eventStreamEnabled = s.eventStreamEnabled,
            httpsEnabled = s.httpsEnabled,
            httpsPort = s.httpsPort,
            httpOnLan = s.httpOnLan,
            listenMode = s.listenMode.name,
            allowTailscale = s.allowTailscale,
            webhooksPhoneOnly = s.webhooksPhoneOnly,
            tlsSource = s.tlsSource?.name,
            tlsCertPem = tls?.certificatePem(),
            tlsPrivateKeyPem = tls?.privateKeyPem(),
        )

        val messages = app.db.messages().all().map { m ->
            MessageSnapshot(
                id = m.id,
                direction = m.direction.name,
                phoneNumber = m.phoneNumber,
                body = m.body,
                subscriptionId = m.subscriptionId,
                simSlot = m.simSlot,
                status = m.status.name,
                partCount = m.partCount,
                partsSent = m.partsSent,
                partsDelivered = m.partsDelivered,
                error = m.error,
                createdAt = m.createdAt,
                updatedAt = m.updatedAt,
                apiKeyId = m.apiKeyId,
                apiKeyName = m.apiKeyName,
            )
        }

        val webhooks = app.db.webhooks().all().map { w ->
            val decryptedHeaders = w.storedHeaders().map { h ->
                if (h.isSecret) h.copy(value = SecretBox.decrypt(h.value)) else h
            }
            WebhookSnapshot(
                id = w.id,
                url = w.url,
                events = w.events,
                secret = SecretBox.decrypt(w.secret),
                createdAt = w.createdAt,
                headers = decryptedHeaders,
                insecure = w.insecure,
                createdByKeyId = w.createdByKeyId,
                createdByKeyName = w.createdByKeyName,
                createdVia = w.createdVia,
                enabled = w.enabled,
                tlsFingerprints = w.tlsFingerprints,
            )
        }

        val apiKeys = app.db.apiKeys().all().map { k ->
            ApiKeySnapshot(
                id = k.id,
                name = k.name,
                keyHash = k.keyHash,
                keyPrefix = k.keyPrefix,
                createdAt = k.createdAt,
                lastUsedAt = k.lastUsedAt,
                scopes = k.scopes,
                enabled = k.enabled,
                needsReview = k.needsReview,
                countries = k.countries,
                maxParts = k.maxParts,
                ratePerMinute = k.ratePerMinute,
                ratePerDay = k.ratePerDay,
            )
        }

        val snapshot = GatewayBackupSnapshot(
            settings = settingsSnap,
            messages = messages,
            webhooks = webhooks,
            apiKeys = apiKeys,
        )
        val summary = "${messages.size} messages, ${webhooks.size} webhooks, ${apiKeys.size} API keys"
        val manifest = BackupManifest(
            app = BackupAppTag.GATEWAY,
            appVersion = BuildConfig.VERSION_NAME,
            createdAtMs = System.currentTimeMillis(),
            reason = reason,
            encrypted = false,
            summary = summary,
        )
        BackupPayload(manifest = manifest, dataJson = encode(snapshot))
    }

    /**
     * Replaces all Gateway data with [archive]. Stops the running server/tunnel first, applies the
     * database and settings atomically, and restarts the server if it was running before restore.
     */
    suspend fun restore(app: GatewayApp, archive: ParsedBackupArchive) = withContext(Dispatchers.IO) {
        val snapshot = decode(archive.dataJson)

        val restoredTls = if (!snapshot.settings.tlsCertPem.isNullOrBlank() &&
            !snapshot.settings.tlsPrivateKeyPem.isNullOrBlank()
        ) {
            try {
                TlsMaterial.fromPem(snapshot.settings.tlsCertPem + "\n" + snapshot.settings.tlsPrivateKeyPem)
            } catch (e: Exception) {
                throw BackupException("Backup contains an invalid HTTPS certificate/key: ${e.message}", e)
            }
        } else {
            null
        }

        val wasRunning = GatewayService.state.value !is ServerState.Stopped
        if (wasRunning) {
            GatewayService.stop(app)
            withTimeoutOrNull(3_000L) {
                GatewayService.state.first { it is ServerState.Stopped }
            }
        }

        val messageEntities = snapshot.messages.map { m ->
            MessageEntity(
                id = m.id,
                direction = Direction.entries.firstOrNull { it.name == m.direction } ?: Direction.OUT,
                phoneNumber = m.phoneNumber,
                body = m.body,
                subscriptionId = m.subscriptionId,
                simSlot = m.simSlot,
                status = MessageStatus.entries.firstOrNull { it.name == m.status } ?: MessageStatus.FAILED,
                partCount = m.partCount,
                partsSent = m.partsSent,
                partsDelivered = m.partsDelivered,
                error = m.error,
                createdAt = m.createdAt,
                updatedAt = m.updatedAt,
                apiKeyId = m.apiKeyId,
                apiKeyName = m.apiKeyName,
            )
        }

        val webhookEntities = snapshot.webhooks.map { w ->
            val encryptedHeaders = w.headers.takeIf { it.isNotEmpty() }?.map { h ->
                if (h.isSecret) h.copy(value = SecretBox.encrypt(h.value)) else h
            }?.let { StoredHeader.encode(it) }
            WebhookEntity(
                id = w.id,
                url = w.url,
                events = w.events,
                secret = SecretBox.encrypt(w.secret),
                createdAt = w.createdAt,
                headers = encryptedHeaders,
                insecure = w.insecure,
                createdByKeyId = w.createdByKeyId,
                createdByKeyName = w.createdByKeyName,
                createdVia = w.createdVia,
                enabled = w.enabled,
                tlsFingerprints = w.tlsFingerprints,
            )
        }

        val apiKeyEntities = snapshot.apiKeys.map { k ->
            ApiKeyEntity(
                id = k.id,
                name = k.name,
                keyHash = k.keyHash,
                keyPrefix = k.keyPrefix,
                createdAt = k.createdAt,
                lastUsedAt = k.lastUsedAt,
                scopes = k.scopes,
                enabled = k.enabled,
                needsReview = k.needsReview,
                countries = k.countries,
                maxParts = k.maxParts,
                ratePerMinute = k.ratePerMinute,
                ratePerDay = k.ratePerDay,
            )
        }

        app.db.withTransaction {
            app.db.events().deleteAll()
            app.db.messages().deleteAll()
            app.db.webhooks().deleteAll()
            app.db.apiKeys().deleteAll()

            if (apiKeyEntities.isNotEmpty()) app.db.apiKeys().insertAll(apiKeyEntities)
            if (webhookEntities.isNotEmpty()) app.db.webhooks().insertAll(webhookEntities)
            if (messageEntities.isNotEmpty()) app.db.messages().insertAll(messageEntities)
        }

        val st = snapshot.settings
        app.settings.apply {
            clearLegacyApiKey()
            port = st.port
            autoStart = st.autoStart
            webhookRetryIntervalSeconds = st.webhookRetryIntervalSeconds
            webhookRetryMaxHours = st.webhookRetryMaxHours
            messageRetentionDays = st.messageRetentionDays
            tunnelEnabled = st.tunnelEnabled
            tunnelMode = TunnelMode.entries.firstOrNull { it.name == st.tunnelMode } ?: TunnelMode.TOKEN
            tunnelToken = st.tunnelToken
            tunnelHostname = st.tunnelHostname
            httpsEnabled = st.httpsEnabled
            httpsPort = st.httpsPort
            httpOnLan = st.httpOnLan
            listenMode = ListenMode.entries.firstOrNull { it.name == st.listenMode } ?: ListenMode.LAN
            allowTailscale = st.allowTailscale
            webhooksPhoneOnly = st.webhooksPhoneOnly
            if (restoredTls != null) {
                val source = TlsSource.entries.firstOrNull { it.name == st.tlsSource } ?: TlsSource.PEM
                saveTls(restoredTls, source)
            } else {
                clearTls()
            }
        }
        app.events.setEnabled(st.eventStreamEnabled)

        if (wasRunning) {
            GatewayService.start(app)
        }
    }
}
