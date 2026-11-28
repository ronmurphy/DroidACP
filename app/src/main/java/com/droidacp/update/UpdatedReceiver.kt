package com.droidacp.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.droidacp.BuildConfig
import com.droidacp.DroidAcpApp
import com.droidacp.service.AgentService
import com.droidacp.service.Notifications

/**
 * Runs in the new version once Android has replaced DroidACP, however it was installed.
 * Android stops the app to do it, and doesn't let it open itself again from here, so:
 * - the downloaded update is deleted from Downloads;
 * - after an update from "Check for updates", a notification says so, and a tap opens the last chat;
 * - the tablet's relay connects again, as after a reboot (plan D15), if it was on.
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Updater.cleanUp(context)
        if (Updater.takeUpdatingTo(context) != null) Notifications.showUpdated(context, BuildConfig.VERSION_NAME)
        if (DroidAcpApp.get(context).connectAfterBoot()) AgentService.start(context)
    }
}
