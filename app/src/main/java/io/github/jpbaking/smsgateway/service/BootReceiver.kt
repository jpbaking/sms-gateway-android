package io.github.jpbaking.smsgateway.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.jpbaking.smsgateway.GatewayApp

/**
 * Restarts the server after a reboot or an app update, if auto-start is on. After an update the app
 * installed itself, also restarts it if it was running before.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as GatewayApp
        val resume = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && app.settings.restartAfterUpdate
        app.settings.restartAfterUpdate = false
        if (app.settings.autoStart || resume) GatewayService.start(context)
    }
}
