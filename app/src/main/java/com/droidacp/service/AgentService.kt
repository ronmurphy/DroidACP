package com.droidacp.service

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.droidacp.DroidAcpApp
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.ConnectionStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A foreground service that runs while an agent is connected.
 *
 * It doesn't do any work itself — the connection lives in [DroidAcpApp]. Its job is
 * to tell Android "this app is doing something the user cares about", which stops
 * the system from freezing the app (and dropping the WebSocket) when you switch to
 * another app in the middle of a long agent turn.
 *
 * It stops itself, when the connection is no longer wanted ([wanted]), and is never stopped
 * from outside. Android crashes an app whose service, started with startForegroundService(),
 * stops before it has called startForeground(). Stopping it from outside did just that when
 * a connection failed at once, e.g. reconnecting while PlasmaLLM restarts: the service was
 * started and stopped within 100 ms (the phone's crashes of 2026-11-26 to 28).
 */
class AgentService : Service() {
    private var watcher: Job? = null

    // The newest start Android gave this service. Stopping with it fails if a newer start is on
    // its way, whose startForeground() must still come first.
    @Volatile
    private var lastStartId = 0

    // Stopping: the connection's notification isn't posted again.
    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        stopping = false
        val app = DroidAcpApp.get(this)

        if (intent?.action == ACTION_DISCONNECT) {
            // From the notification's Disconnect (startService(), not startForegroundService()).
            app.controller.disconnect()
            stopIfUnwanted(startId)
            return START_NOT_STICKY
        }

        try {
            ServiceCompat.startForeground(this, Notifications.ID_ONGOING, Notifications.ongoing(this, app.controller.state.value), foregroundType())
        } catch (e: Exception) {
            // E.g. Android refused because the app was in the background. The
            // connection still works while the app is open.
            Log.w(TAG, "Could not start foreground service", e)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        // The connection may already have failed while this start was on its way.
        if (stopIfUnwanted(startId)) return START_NOT_STICKY

        if (watcher == null) {
            watcher = app.appScope.launch {
                launch {
                    app.controller.state
                        .map { it.agentName to Notifications.ongoingText(it) }
                        .distinctUntilChanged()
                        .collect { if (!stopping) Notifications.updateOngoing(this@AgentService, app.controller.state.value) }
                }
                app.controller.state
                    .map(::wanted)
                    .distinctUntilChanged()
                    .collect { live -> if (!live) stopIfUnwanted(lastStartId) }
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Stops the service if the connection isn't wanted; true if it did. Android refuses when a
     * newer start is on its way, and that start then keeps the service running.
     */
    private fun stopIfUnwanted(startId: Int): Boolean {
        if (wanted(DroidAcpApp.get(this).controller.state.value)) return false
        stopping = true
        if (stopSelfResult(startId)) return true
        stopping = false
        return false
    }

    // Android 15 limits some foreground service types to a few hours a day.
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        watcher?.cancel()
        watcher = null
        // Android removes a foreground service's notification with it, but one posted again just
        // before would stay, saying "Disconnected" with no service behind it.
        getSystemService(NotificationManager::class.java)?.cancel(Notifications.ID_ONGOING)
        super.onDestroy()
    }

    private fun foregroundType(): Int = when {
        // "remoteMessaging": exchanging messages with another device — closest match, and no daily time limit.
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        else -> 0
    }

    companion object {
        private const val TAG = "AgentService"
        const val ACTION_DISCONNECT = "com.droidacp.action.DISCONNECT"

        /** While connecting, connected, or waiting to connect again by itself (the tablet's relay). */
        fun wanted(state: ChatState): Boolean =
            state.status == ConnectionStatus.Connecting || state.status == ConnectionStatus.Connected || state.reconnecting

        /** When the connection is wanted; the service stops itself when it isn't. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, AgentService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Could not start service", e)
            }
        }
    }
}
