package io.github.jpbaking.smsgateway.companion

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.jpbaking.smsgateway.backup.BackupAppTag
import io.github.jpbaking.smsgateway.backup.BackupHost
import io.github.jpbaking.smsgateway.backup.BackupManager
import io.github.jpbaking.smsgateway.backup.BackupPayload
import io.github.jpbaking.smsgateway.backup.ParsedBackupArchive
import io.github.jpbaking.smsgateway.companion.contacts.Contacts
import io.github.jpbaking.smsgateway.companion.data.CompanionBackupCodec
import io.github.jpbaking.smsgateway.companion.data.ReadState
import io.github.jpbaking.smsgateway.companion.data.Settings
import io.github.jpbaking.smsgateway.companion.sync.GatewaySync
import io.github.jpbaking.smsgateway.updater.AppUpdater
import kotlinx.coroutines.launch

class CompanionApp : Application(), BackupHost {
    override val backupAppTag: String = BackupAppTag.COMPANION
    override val backupFilePrefix: String = "gateway-sms-companion-backup"
    override lateinit var backupManager: BackupManager
        private set

    lateinit var settings: Settings
        private set
    lateinit var readState: ReadState
        private set
    lateinit var contacts: Contacts
        private set
    lateinit var sync: GatewaySync
        private set
    lateinit var updater: AppUpdater
        private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        readState = ReadState(this)
        contacts = Contacts(this)
        sync = GatewaySync(settings.config, onFirstLoad = readState::setBaselineIfUnset)
        backupManager = BackupManager(context = this, host = this)
        updater = AppUpdater(
            context = this,
            currentVersion = BuildConfig.VERSION_NAME,
            apkAssetPrefix = AppUpdater.COMPANION_APK_PREFIX,
            appName = "Gateway SMS",
        )

        // The gateway connection lives only while the app is on screen (no background service).
        // ProcessLifecycleOwner waits a moment before reporting "stopped", so rotating the screen
        // or switching between this app's screens doesn't drop the connection.
        val process = ProcessLifecycleOwner.get()
        process.lifecycleScope.launch {
            process.repeatOnLifecycle(Lifecycle.State.STARTED) {
                contacts.onPermissionMaybeChanged()
                updater.refreshFromDisk()
                sync.runWhileVisible()
            }
        }
    }

    override suspend fun exportBackupPayload(reason: String): BackupPayload =
        CompanionBackupCodec.export(this, reason)

    override suspend fun importBackupPayload(archive: ParsedBackupArchive) =
        CompanionBackupCodec.restore(this, archive)
}
