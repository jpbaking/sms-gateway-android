package io.github.jpbaking.smsgateway.data

import android.database.SQLException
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
     * Replaces all Gateway data with [archive]. Checks and prepares everything first, then stops the
     * server, replaces the database in one transaction and then the settings, and starts the server
     * again if it was running, even if the restore failed.
     */
    suspend fun restore(app: GatewayApp, archive: ParsedBackupArchive) = withContext(Dispatchers.IO) {
        val snapshot = decode(archive.dataJson)
        validate(snapshot.settings)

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

        val messageEntities = snapshot.messages.map { it.toEntity() }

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

        val wasRunning = GatewayService.state.value is ServerState.Running
        try {
            if (wasRunning) {
                GatewayService.stop(app)
                withTimeoutOrNull(STOP_TIMEOUT_MS) {
                    GatewayService.state.first { it is ServerState.Stopped }
                } ?: throw BackupException("The server didn't stop, so nothing was restored. Try again.")
            }

            try {
                app.db.withTransaction {
                    app.db.events().deleteAll()
                    app.db.messages().deleteAll()
                    app.db.webhooks().deleteAll()
                    app.db.apiKeys().deleteAll()

                    if (apiKeyEntities.isNotEmpty()) app.db.apiKeys().insertAll(apiKeyEntities)
                    if (webhookEntities.isNotEmpty()) app.db.webhooks().insertAll(webhookEntities)
                    if (messageEntities.isNotEmpty()) app.db.messages().insertAll(messageEntities)
                }
            } catch (e: SQLException) {
                throw BackupException("The backup's contents are inconsistent, so nothing was restored.", e)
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
        } finally {
            // Also after a failed restore: the gateway must not stay down. Restart rather than start,
            // so that a server that didn't stop picks up the settings too.
            if (wasRunning) GatewayService.restart(app)
        }
    }

    /** Refuses values the settings screen wouldn't accept, before anything is replaced. */
    internal fun validate(settings: GatewaySettingsSnapshot) {
        val ports = 1024..65535
        val clash = settings.httpsEnabled && settings.port == settings.httpsPort
        if (settings.port !in ports || settings.httpsPort !in ports || clash) {
            throw BackupException("Backup data has an invalid port.")
        }
    }

    private const val STOP_TIMEOUT_MS = 10_000L
}

/**
 * The message as it's stored on restore. One that was still on its way out when the backup was made
 * is marked failed: left queued, it would be sent again when the server starts.
 */
internal fun MessageSnapshot.toEntity(): MessageEntity {
    val saved = MessageStatus.entries.firstOrNull { it.name == status } ?: MessageStatus.FAILED
    val unfinished = saved == MessageStatus.QUEUED || saved == MessageStatus.SENDING
    return MessageEntity(
        id = id,
        direction = Direction.entries.firstOrNull { it.name == direction } ?: Direction.OUT,
        phoneNumber = phoneNumber,
        body = body,
        subscriptionId = subscriptionId,
        simSlot = simSlot,
        status = if (unfinished) MessageStatus.FAILED else saved,
        partCount = partCount,
        partsSent = partsSent,
        partsDelivered = partsDelivered,
        error = if (unfinished) UNFINISHED_ERROR else error,
        createdAt = createdAt,
        updatedAt = updatedAt,
        apiKeyId = apiKeyId,
        apiKeyName = apiKeyName,
    )
}

internal const val UNFINISHED_ERROR =
    "Restored from a backup made while this message was being sent, so it may or may not have gone out"
