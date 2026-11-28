package com.droidacp.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat
import com.droidacp.BuildConfig
import com.droidacp.DroidAcpApp
import com.droidacp.service.AgentService
import com.droidacp.service.Notifications

/**
 * Android's answer to [Updater]'s install. If Android wants the user to confirm, it sends its
 * own dialog, which is opened here (DroidACP is in front, since the user just tapped Update);
 * Android then answers again with how it went.
 */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            if (confirm != null) {
                try {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't open Android's install dialog", e)
                    DroidAcpApp.get(context).updater.installAnswered(PackageInstaller.STATUS_FAILURE, "Android's install dialog didn't open")
                    return
                }
            }
        }
        DroidAcpApp.get(context).updater.installAnswered(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }

    companion object {
        private const val TAG = "UpdateReceiver"
        const val ACTION = "com.droidacp.action.UPDATE_INSTALLED"
    }
}

/**
 * Runs in the new version once Android has replaced DroidACP, however it was installed.
 * Android stops the app to do it, and doesn't let it open itself again from here, so:
 * - the tablet's relay connects again, as after a reboot (plan D15), if it was on;
 * - after DroidACP's own update, a notification says so, and a tap opens the last chat.
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Updater.cleanUp(context)
        if (Updater.takeUpdatingTo(context) != null) Notifications.showUpdated(context, BuildConfig.VERSION_NAME)
        if (DroidAcpApp.get(context).connectAfterBoot()) AgentService.start(context)
    }
}
