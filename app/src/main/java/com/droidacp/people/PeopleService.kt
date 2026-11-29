package com.droidacp.people

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.RemoteCallbackList
import android.os.RemoteException
import android.util.Log
import com.droidacp.DroidAcpApp
import com.droidacp.core.people.DesktopPerson
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import java.security.MessageDigest

/**
 * The people link: TabDesk's desktop shows a big Pixel Person for the chat open here, as
 * TabDesk's `docs/people-link.md` (version 1) describes it. TabDesk calls [IPeopleService.watch]
 * and gets the whole state ([DesktopPerson]) at once and after every change, at most one every
 * 250 ms, the newest when they're up.
 *
 * Only TabDesk's own release build may watch: its package, and the certificate it's signed
 * with ([isTabDesk]), checked from Android, never from anything sent. It shows only what
 * DroidACP shows on its own screen, and can't change anything here.
 *
 * TabDesk binds without BIND_AUTO_CREATE, so it never starts DroidACP; DroidACP binds this
 * service to itself instead ([keepUp]), so it's there whenever DroidACP's process is.
 */
class PeopleService : Service() {
    private val watchers = object : RemoteCallbackList<IPeopleCallback>() {
        override fun onCallbackDied(callback: IPeopleCallback?) {
            watching.value = registeredCallbackCount > 0
        }
    }

    // Someone watches: the state is worked out only then.
    private val watching = MutableStateFlow(false)
    private var sender: Job? = null

    // The last state sent to every watcher.
    @Volatile
    private var last: String? = null

    private val binder = object : IPeopleService.Stub() {
        override fun watch(callback: IPeopleCallback?) {
            val uid = Binder.getCallingUid()
            if (!isTabDesk(this@PeopleService, uid)) throw SecurityException("Only TabDesk's own build can see DroidACP's chat")
            if (callback == null) return
            watchers.register(callback)
            watching.value = true
            send(callback, current())
        }

        override fun unwatch(callback: IPeopleCallback?) {
            if (callback == null) return
            watchers.unregister(callback)
            watching.value = watchers.registeredCallbackCount > 0
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        val app = DroidAcpApp.get(this)
        sender = app.appScope.launch {
            watching
                .flatMapLatest { on ->
                    if (on) combine(app.controller.state, app.view.showOnTabDesk) { state, sharing -> DesktopPerson.json(state, sharing) } else emptyFlow()
                }
                .distinctUntilChanged()
                .conflate()
                .collect { json ->
                    if (json != last) {
                        last = json
                        broadcast(json)
                        delay(SPACING_MS)
                    }
                }
        }
    }

    override fun onDestroy() {
        sender?.cancel()
        watchers.kill()
        super.onDestroy()
    }

    private fun current(): String {
        val app = DroidAcpApp.get(this)
        return DesktopPerson.json(app.controller.state.value, app.view.showOnTabDesk.value)
    }

    @Synchronized
    private fun broadcast(json: String) {
        val n = watchers.beginBroadcast()
        try {
            for (i in 0 until n) send(watchers.getBroadcastItem(i), json)
        } finally {
            watchers.finishBroadcast()
        }
    }

    private fun send(callback: IPeopleCallback, json: String) {
        try {
            callback.onChanged(json)
        } catch (e: RemoteException) {
            // Its process died: RemoteCallbackList drops it by itself.
            Log.i(TAG, "TabDesk's desktop didn't take the state", e)
        }
    }

    companion object {
        private const val TAG = "PeopleService"
        private const val SPACING_MS = 250L

        const val TABDESK = "dev.tabdesk"

        /** TabDesk's release key (its v3 signing lineage), the SHA-256 of its certificate. */
        private const val TABDESK_CERT = "7c63cc45e5e6b1ab21fa6174902439a38285a172ec7fbf6eb46e9f57a1f560ff"

        /** Whether [uid] is TabDesk's own release build: that package alone, signed with its key. */
        fun isTabDesk(context: Context, uid: Int): Boolean {
            val pm = context.packageManager
            if (pm.getPackagesForUid(uid)?.toList() != listOf(TABDESK)) return false
            val cert = TABDESK_CERT.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.hasSigningCertificate(uid, cert, PackageManager.CERT_INPUT_SHA256)
            } else {
                // Android 8.0 and 8.1: the certificate it's signed with now, without the lineage.
                @Suppress("DEPRECATION")
                val signatures = try {
                    pm.getPackageInfo(TABDESK, PackageManager.GET_SIGNATURES).signatures
                } catch (e: PackageManager.NameNotFoundException) {
                    null
                }
                val sha = MessageDigest.getInstance("SHA-256")
                signatures?.any { sha.digest(it.toByteArray()).contentEquals(cert) } == true
            }
        }

        /**
         * Binds the service to DroidACP itself for as long as its process lives, so TabDesk's
         * binding (which never starts DroidACP) finds it. From the Application's onCreate.
         */
        fun keepUp(context: Context) {
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {}
                override fun onServiceDisconnected(name: ComponentName?) {}
            }
            try {
                context.bindService(Intent(context, PeopleService::class.java), connection, Context.BIND_AUTO_CREATE)
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not start the people link", e)
            }
        }
    }
}
