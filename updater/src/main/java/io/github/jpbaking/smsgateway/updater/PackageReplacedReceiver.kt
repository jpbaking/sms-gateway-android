package io.github.jpbaking.smsgateway.updater

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Cleans up cached update APKs and persisted pending-update metadata after the app has been
 * replaced by a newer version (including after an unattended self-update).
 */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        UpdatePreferences(context).savePendingUpdate(null)
        ApkInstaller.clearCache(context)
    }
}
