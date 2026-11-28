package com.droidacp.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import com.droidacp.BuildConfig
import com.droidacp.core.update.Release
import com.droidacp.core.update.Releases
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/** Where "Check for updates" is up to; [Idle] shows nothing. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    /** Nothing newer: [newest] is GitHub's newest release (a test build may be ahead of it). */
    data class Latest(val version: String, val newest: String) : UpdateState

    /** [notes]: what's new since this copy, newest first (empty if GitHub didn't say). */
    data class Available(val release: Release, val notes: List<String>) : UpdateState

    /** This copy is signed with another key (a debug build), so a release can't replace it. */
    data class CantUpdateItself(val release: Release) : UpdateState

    /** Android's "Install unknown apps" is off for DroidACP: switched on in Settings, then the update goes on. */
    data class NeedsPermission(val release: Release) : UpdateState
    data class Downloading(val release: Release, val done: Long, val total: Long) : UpdateState

    /** Handed to Android, which closes DroidACP to replace it. */
    data class Installing(val release: Release) : UpdateState
    data class Failed(val message: String, val release: Release?) : UpdateState
}

/**
 * "Check for updates" in the ⋮ menu: asks GitHub for DroidACP's newest release, and if it's
 * newer, downloads its APK, checks it (GitHub's SHA-256, the package, the version and the
 * signing key), and installs it with Android's package installer. Android then stops DroidACP
 * to replace it; [UpdatedReceiver] runs in the new version.
 *
 * Built after TabDesk's updater (Updates.kt), with what its agent learned on the user's tablet.
 */
class Updater(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var job: Job? = null

    // What's new, kept for offering the same release again after a cancel.
    private val lastNotes = ConcurrentHashMap<String, List<String>>()

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    fun check() {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        _state.value = UpdateState.Checking
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            deleteDownloads()
            val result = try {
                val release = Releases.parseLatest(get(Releases.LATEST_URL))
                    ?: throw UpdateException("GitHub's answer didn't name a release.")
                when {
                    !Releases.isNewer(release.version, currentVersion) -> UpdateState.Latest(currentVersion, release.version)
                    !signedForReleases() -> UpdateState.CantUpdateItself(release)
                    else -> UpdateState.Available(release, whatsNew(release))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateState.Failed(reason(e), null)
            }
            // Not if "Cancel" was tapped meanwhile.
            _state.update { if (it is UpdateState.Checking) result else it }
        }
    }

    /** "Update": asks for Android's permission if it's still needed, then downloads and installs. */
    fun update(release: Release) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.NeedsPermission(release)
            return
        }
        job?.cancel()
        _state.value = UpdateState.Downloading(release, 0, release.apk?.size ?: 0)
        job = scope.launch(Dispatchers.IO) {
            try {
                val apk = download(release)
                verify(apk, release)
                // Not if "Cancel" was tapped meanwhile.
                if (!whileDownloading(UpdateState.Installing(release))) return@launch
                install(apk, release)
            } catch (e: CancellationException) {
                deleteDownloads()
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update failed", e)
                deleteDownloads()
                forgetUpdatingTo(context)
                // A download stopped by "Cancel" isn't a failure to tell.
                if (isActive) _state.value = UpdateState.Failed(reason(e), release)
            }
        }
    }

    /** Opens Android's "Install unknown apps" page for DroidACP. */
    fun openPermissionSettings(from: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        if (from !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            from.startActivity(intent)
        } catch (e: Exception) {
            _state.value = UpdateState.Failed("This device has no \"Install unknown apps\" page to open.", (state.value as? UpdateState.NeedsPermission)?.release)
        }
    }

    /** Back in DroidACP (from Settings, perhaps): go on with the update once it's allowed. */
    fun resumed() {
        val waiting = _state.value as? UpdateState.NeedsPermission ?: return
        if (context.packageManager.canRequestPackageInstalls()) update(waiting.release)
    }

    /** "Not now", "Close" or "Cancel". An install already handed to Android goes on. */
    fun dismiss() {
        if (_state.value is UpdateState.Installing) {
            _state.value = UpdateState.Idle
            return
        }
        job?.cancel()
        job = null
        _state.value = UpdateState.Idle
        scope.launch(Dispatchers.IO) { deleteDownloads() }
    }

    /** From [UpdateReceiver]: Android's answer to the install. */
    internal fun installAnswered(status: Int, message: String?) {
        val release = (_state.value as? UpdateState.Installing)?.release
        when (status) {
            // Android asked the user and is waiting: its own dialog says the rest.
            PackageInstaller.STATUS_PENDING_USER_ACTION -> return
            // Seldom seen: Android stops DroidACP to replace it.
            PackageInstaller.STATUS_SUCCESS -> _state.value = UpdateState.Idle
            else -> {
                forgetUpdatingTo(context)
                _state.value = if (status == PackageInstaller.STATUS_FAILURE_ABORTED && release != null) {
                    // "Cancel" in Android's dialog: offer it again.
                    UpdateState.Available(release, lastNotes[release.version].orEmpty())
                } else {
                    UpdateState.Failed(installFailure(status, message), release)
                }
            }
        }
        if (status != PackageInstaller.STATUS_SUCCESS) scope.launch(Dispatchers.IO) { deleteDownloads() }
    }

    private fun whatsNew(release: Release): List<String> = try {
        Releases.whatsNew(get(Releases.compareUrl(Releases.tagOf(currentVersion), release.tag)))
    } catch (e: Exception) {
        // A test build's version has no tag; the update is offered all the same.
        emptyList()
    }.also { lastNotes[release.version] = it }

    private fun get(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "DroidACP/$currentVersion")
            .build()
        http.newCall(request).execute().use { response ->
            when {
                response.code == 403 || response.code == 429 -> throw UpdateException("GitHub is busy (too many checks from this network). Try again in an hour.")
                response.code == 404 -> throw UpdateException("GitHub has no release of DroidACP yet.")
                !response.isSuccessful -> throw UpdateException("GitHub answered ${response.code}.")
            }
            return response.body?.string().orEmpty()
        }
    }

    private suspend fun download(release: Release): File {
        val asset = release.apk ?: throw UpdateException("Version ${release.version} has no APK on GitHub yet. Its build may still be uploading it: try again in a few minutes.")
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        val file = File(dir, "DroidACP-${release.version}.apk")
        val request = Request.Builder().url(asset.url).header("User-Agent", "DroidACP/$currentVersion").build()
        val sha = MessageDigest.getInstance("SHA-256")
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw UpdateException("The download failed: GitHub answered ${response.code}.")
            val body = response.body ?: throw UpdateException("The download came back empty.")
            val total = body.contentLength().takeIf { it > 0 } ?: asset.size
            var done = 0L
            var shown = 0L
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        sha.update(buffer, 0, n)
                        done += n
                        if (done - shown >= 64 * 1024 || done == total) {
                            shown = done
                            whileDownloading(UpdateState.Downloading(release, done, total))
                        }
                    }
                }
            }
        }
        val digest = sha.digest().joinToString("") { "%02x".format(it) }
        if (asset.sha256 != null && digest != asset.sha256) {
            throw UpdateException("The download doesn't match the release on GitHub (its SHA-256 differs), so it wasn't installed. Try again.")
        }
        return file
    }

    /** Moves on to [next] only while still downloading (not after "Cancel"); true if it did. */
    private fun whileDownloading(next: UpdateState): Boolean {
        var moved = false
        _state.update { if (it is UpdateState.Downloading) next.also { moved = true } else it.also { moved = false } }
        return moved
    }

    /** The APK must be DroidACP, newer than this copy, and signed with the same key. */
    private fun verify(apk: File, release: Release) {
        val pm = context.packageManager
        val archive = archiveInfo(pm, apk) ?: throw UpdateException("The download isn't an app Android can read. Try again.")
        if (archive.packageName != context.packageName) throw UpdateException("The download isn't DroidACP (it's ${archive.packageName}), so it wasn't installed.")
        val installed = installedInfo(pm)
        if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) {
            throw UpdateException("Version ${archive.versionName ?: release.version} isn't newer than this copy (${installed.versionName}).")
        }
        val theirs = signers(archive)
        val ours = signers(installed)
        // Android checks this as well; this says why in words. An APK whose signers can't be read is left to Android.
        if (theirs != null && ours != null && theirs != ours) {
            throw UpdateException("The download is signed with another key than this copy of DroidACP, so Android won't install it over it.")
        }
    }

    private fun install(apk: File, release: Release) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // DroidACP updating itself, with UPDATE_PACKAGES_WITHOUT_USER_ACTION: Android 12+ needn't
            // ask. If it does ask (or Play Protect wants a scan), UpdateReceiver opens its dialog.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("DroidACP.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // Saved with commit(), not apply(): Android may stop the process before apply() writes.
                rememberUpdatingTo(context, release.version)
                val intent = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION)
                // Mutable: Android adds the result to it.
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** True if this copy is signed with the release key, so a release can replace it. */
    private fun signedForReleases(): Boolean {
        val ours = signers(installedInfo(context.packageManager)) ?: return true
        return Releases.RELEASE_CERT_SHA256 in ours
    }

    private fun deleteDownloads() {
        File(context.cacheDir, DIR).listFiles()?.forEach { it.delete() }
    }

    private fun reason(e: Exception): String = when (e) {
        is UpdateException -> e.message.orEmpty()
        is IOException -> "Couldn't reach GitHub: ${e.message ?: e.javaClass.simpleName}. Check the connection and try again."
        else -> "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
    }

    private fun installFailure(status: Int, message: String?): String = when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> "The update was cancelled."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked the update."
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Android wouldn't replace this copy (a conflict with what's installed)."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Android says the update doesn't fit this copy (it may be signed with another key)."
        PackageInstaller.STATUS_FAILURE_INVALID -> "Android says the download isn't a valid app. Try again."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough storage space for the update."
        else -> "Android couldn't install the update."
    } + (message?.takeIf { it.isNotBlank() }?.let { "\n\n($it)" } ?: "")

    private class UpdateException(message: String) : Exception(message)

    companion object {
        private const val TAG = "Updater"
        private const val DIR = "update"
        private const val PREFS = "update"
        private const val KEY_UPDATING_TO = "updatingTo"

        @Suppress("DEPRECATION")
        private fun archiveInfo(pm: PackageManager, apk: File): PackageInfo? {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            return pm.getPackageArchiveInfo(apk.path, flags)?.also {
                // Older Androids read an archive's signatures only with these set.
                it.applicationInfo?.sourceDir = apk.path
                it.applicationInfo?.publicSourceDir = apk.path
            }
        }

        @Suppress("DEPRECATION")
        private fun installedInfo(pm: PackageManager): PackageInfo {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            return pm.getPackageInfo(BuildConfig.APPLICATION_ID, flags)
        }

        /** The SHA-256s of the certificates the APK is signed with (not past ones); null if Android didn't say. */
        @Suppress("DEPRECATION")
        private fun signers(info: PackageInfo): Set<String>? {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else info.signatures
            val sha = MessageDigest.getInstance("SHA-256")
            return signatures?.map { s -> sha.digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }?.toSet()?.takeIf { it.isNotEmpty() }
        }

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        // commit(), not apply(): Android stops the process to replace it, maybe before apply() writes.
        @SuppressLint("ApplySharedPref")
        private fun rememberUpdatingTo(context: Context, version: String) {
            prefs(context).edit().putString(KEY_UPDATING_TO, version).commit()
        }

        @SuppressLint("ApplySharedPref")
        private fun forgetUpdatingTo(context: Context) {
            prefs(context).edit().remove(KEY_UPDATING_TO).commit()
        }

        /** The version DroidACP was updating itself to, if it was; forgotten once read. */
        fun takeUpdatingTo(context: Context): String? {
            val version = prefs(context).getString(KEY_UPDATING_TO, null) ?: return null
            forgetUpdatingTo(context)
            return version
        }

        /** After an update: the downloaded APK isn't needed. */
        fun cleanUp(context: Context) {
            File(context.cacheDir, DIR).listFiles()?.forEach { it.delete() }
        }
    }
}
