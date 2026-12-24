package io.github.jpbaking.smsgateway

import android.app.Application
import io.github.jpbaking.smsgateway.backup.BackupAppTag
import io.github.jpbaking.smsgateway.backup.BackupHost
import io.github.jpbaking.smsgateway.backup.BackupManager
import io.github.jpbaking.smsgateway.backup.BackupPayload
import io.github.jpbaking.smsgateway.backup.ParsedBackupArchive
import io.github.jpbaking.smsgateway.data.ApiKeys
import io.github.jpbaking.smsgateway.data.AppDatabase
import io.github.jpbaking.smsgateway.data.GatewayBackupCodec
import io.github.jpbaking.smsgateway.data.Settings
import io.github.jpbaking.smsgateway.data.TunnelMode
import io.github.jpbaking.smsgateway.maintenance.CleanupWorker
import io.github.jpbaking.smsgateway.net.CellularAddresses
import io.github.jpbaking.smsgateway.service.Notifier
import io.github.jpbaking.smsgateway.server.EventStream
import io.github.jpbaking.smsgateway.service.GatewayService
import io.github.jpbaking.smsgateway.service.ServerState
import io.github.jpbaking.smsgateway.sms.SimRepository
import io.github.jpbaking.smsgateway.sms.SmsSender
import io.github.jpbaking.smsgateway.tunnel.CloudflaredTunnel
import io.github.jpbaking.smsgateway.updater.AppUpdater
import io.github.jpbaking.smsgateway.webhook.WebhookDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Holds the app-wide singletons. A DI framework would be overkill for this size of app.
 *
 * The transport-facing pieces (HTTP server today, a cloud relay client later) only talk to
 * [sender], [sims], [db] and [webhooks], so a second transport can be added next to the
 * HTTP server without touching the SMS code.
 */
class GatewayApp : Application(), BackupHost {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val backupAppTag: String = BackupAppTag.GATEWAY
    override val backupFilePrefix: String = "sms-gateway-backup"
    override lateinit var backupManager: BackupManager
        private set

    lateinit var db: AppDatabase
        private set
    lateinit var settings: Settings
        private set
    lateinit var apiKeys: ApiKeys
        private set
    lateinit var sims: SimRepository
        private set
    lateinit var webhooks: WebhookDispatcher
        private set
    lateinit var events: EventStream
        private set
    lateinit var sender: SmsSender
        private set
    lateinit var tunnel: CloudflaredTunnel
        private set
    lateinit var cellular: CellularAddresses
        private set
    lateinit var notifier: Notifier
        private set
    lateinit var updater: AppUpdater
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        db = AppDatabase.create(this)
        settings = Settings(this)
        retireQuickTunnel()
        events = EventStream(db.events(), settings)
        // A key that is disabled, revoked or regenerated loses its open event streams at once.
        apiKeys = ApiKeys(db.apiKeys(), settings, db.webhooks(), onAccessReduced = events::closeStreamsOf)
        scope.launch { apiKeys.migrateLegacyKey() }
        CleanupWorker.schedule(this)
        sims = SimRepository(this)
        webhooks = WebhookDispatcher(this, db.webhooks(), events, apiKeys)
        sender = SmsSender(this, db.messages(), webhooks)
        tunnel = CloudflaredTunnel(this, settings)
        cellular = CellularAddresses(this)
        notifier = Notifier(this)
        backupManager = BackupManager(context = this, host = this, scope = scope)
        updater = AppUpdater(
            context = this,
            currentVersion = BuildConfig.VERSION_NAME,
            apkAssetPrefix = AppUpdater.GATEWAY_APK_PREFIX,
            appName = "SMS Gateway",
            scope = scope,
        )
    }

    /**
     * Quick tunnels are switched off in this build. If one was in use, turn the tunnel off and
     * leave a notice for the Status screen, instead of failing to connect without a word.
     */
    private fun retireQuickTunnel() {
        if (BuildConfig.QUICK_TUNNEL_ENABLED || settings.tunnelMode != TunnelMode.QUICK) return
        if (settings.tunnelEnabled) {
            settings.tunnelEnabled = false
            settings.quickTunnelRemovedNotice = true
        }
        settings.tunnelMode = TunnelMode.TOKEN
    }

    override suspend fun exportBackupPayload(reason: String): BackupPayload =
        GatewayBackupCodec.export(this, reason)

    override suspend fun importBackupPayload(archive: ParsedBackupArchive) =
        GatewayBackupCodec.restore(this, archive)

    override fun beforeSelfUpdate() {
        settings.restartAfterUpdate = GatewayService.state.value is ServerState.Running
    }

    companion object {
        lateinit var instance: GatewayApp
            private set
    }
}
