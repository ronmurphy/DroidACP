package com.droidacp.update

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import com.droidacp.BuildConfig
import com.droidacp.core.update.Release
import com.droidacp.core.update.Releases
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    data class Downloading(val release: Release, val done: Long, val total: Long) : UpdateState

    /** In Downloads and checked: the user opens it there, and Android's installer takes over. */
    data class Downloaded(val release: Release) : UpdateState
    data class Failed(val message: String, val release: Release?) : UpdateState
}

/**
 * "Check for updates" in the ⋮ menus: asks GitHub for DroidACP's newest release, and if it's
 * newer, downloads its APK with Android's download manager, into Downloads, and checks it
 * (GitHub's SHA-256, the package, the version and the signing key). The user then opens the
 * download, and Android's installer replaces DroidACP; [UpdatedReceiver] runs in the new version.
 *
 * DroidACP doesn't install it itself. With REQUEST_INSTALL_PACKAGES, which that needs, Play
 * Protect called DroidACP "harmful" (0.1.113, and a test build that always asked first); the
 * same build without that permission "looks safe". An app that can install what it downloads
 * looks like malware that does.
 *
 * Built after TabDesk's updater (Updates.kt), with what its agent learned on the user's tablet.
 */
class Updater(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var job: Job? = null

    // What's new, kept for offering the same release again.
    private val lastNotes = ConcurrentHashMap<String, List<String>>()

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private val downloads: DownloadManager? get() = context.getSystemService(DownloadManager::class.java)

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    fun check() {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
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

    /** "Update": downloads it into Downloads with Android's download manager, then checks it. */
    fun update(release: Release) {
        if (_state.value is UpdateState.Downloading) return
        val asset = release.apk
        if (asset == null) {
            _state.value = UpdateState.Failed("Version ${release.version} has no APK on GitHub yet. Its build may still be uploading it: try again in a few minutes.", release)
            return
        }
        job?.cancel()
        _state.value = UpdateState.Downloading(release, 0, asset.size)
        job = scope.launch(Dispatchers.IO) {
            // An earlier one, not installed: this one replaces it.
            removeDownloads(context)
            var id = -1L
            try {
                id = enqueue(release, asset.url)
                while (true) {
                    delay(400)
                    val progress = query(id) ?: throw UpdateException("The download was cancelled.")
                    when (progress.status) {
                        DownloadManager.STATUS_SUCCESSFUL -> break
                        DownloadManager.STATUS_FAILED -> throw UpdateException("The download failed (${downloadFailure(progress.reason)}). Try again.")
                        else -> whileDownloading(UpdateState.Downloading(release, progress.done, progress.total.takeIf { it > 0 } ?: asset.size))
                    }
                }
                verify(id, release)
                // Saved with commit(), not apply(): Android stops DroidACP to replace it, maybe before apply() writes.
                rememberUpdatingTo(context, release.version)
                // Not if "Cancel" was tapped meanwhile.
                whileDownloading(UpdateState.Downloaded(release))
            } catch (e: CancellationException) {
                removeDownloads(context)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update failed", e)
                removeDownloads(context)
                // A download stopped by "Cancel" isn't a failure to tell.
                if (isActive) _state.value = UpdateState.Failed(reason(e), release)
            }
        }
    }

    /**
     * The Download folder in the Files app, where the user taps the APK to install it. Not
     * Android's Downloads list: from there, Android drops the install (see [enqueue]).
     * False if no app opens it.
     */
    fun openDownloadFolder(from: Context): Boolean {
        val folder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "primary:${Environment.DIRECTORY_DOWNLOADS}"
        } else {
            "primary:Android/data/${context.packageName}/files/${Environment.DIRECTORY_DOWNLOADS}"
        }
        val uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", folder)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
        if (from !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            from.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "No app opens the Download folder", e)
            false
        }
    }

    /** Where the update is, in words, for when the folder can't be opened. */
    fun downloadPlace(release: Release): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "Download/DroidACP-${release.version}.apk"
        else "Android/data/${context.packageName}/files/Download/DroidACP-${release.version}.apk"

    /** "Not now", "Close" or "Cancel". A download in progress is cancelled; a finished one stays in Downloads. */
    fun dismiss() {
        job?.cancel()
        job = null
        _state.value = UpdateState.Idle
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

    private fun enqueue(release: Release, url: String): Long {
        val manager = downloads ?: throw UpdateException("This device has no download manager.")
        val name = "DroidACP-${release.version}.apk"
        val request = DownloadManager.Request(Uri.parse(url))
            .addRequestHeader("User-Agent", "DroidACP/$currentVersion")
            .setTitle("DroidACP ${release.version}")
            .setDescription("DroidACP's update from GitHub")
            .setMimeType(APK)
            // Progress only: tapping "Download complete" (or the file in Android's Downloads list)
            // hands the install to Android as DroidACP's, which has no permission to install,
            // so Android drops it. Opened from the Download folder, it installs.
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
        // Android 10+ needs no storage permission for Downloads; before, DroidACP's own folder does.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        } else {
            request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, name)
        }
        val id = manager.enqueue(request)
        rememberDownload(context, id)
        return id
    }

    private class Progress(val status: Int, val done: Long, val total: Long, val reason: Int)

    private fun query(id: Long): Progress? {
        val cursor = downloads?.query(DownloadManager.Query().setFilterById(id)) ?: return null
        cursor.use { c ->
            if (!c.moveToFirst()) return null
            return Progress(
                status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
            )
        }
    }

    /** Moves on to [next] only while still downloading (not after "Cancel"); true if it did. */
    private fun whileDownloading(next: UpdateState): Boolean {
        var moved = false
        _state.update { if (it is UpdateState.Downloading) next.also { moved = true } else it.also { moved = false } }
        return moved
    }

    /**
     * The download must match GitHub's SHA-256, be DroidACP, be newer than this copy, and be
     * signed with the same key. A copy in DroidACP's cache is checked, then deleted.
     */
    private fun verify(id: Long, release: Release) {
        val manager = downloads ?: throw UpdateException("This device has no download manager.")
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        val copy = File(dir, "check.apk")
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            ParcelFileDescriptor.AutoCloseInputStream(manager.openDownloadedFile(id)).use { input ->
                copy.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        sha.update(buffer, 0, n)
                    }
                }
            }
            val digest = sha.digest().joinToString("") { "%02x".format(it) }
            val expected = release.apk?.sha256
            if (expected != null && digest != expected) {
                throw UpdateException("The download doesn't match the release on GitHub (its SHA-256 differs), so it was deleted. Try again.")
            }
            val pm = context.packageManager
            val archive = archiveInfo(pm, copy) ?: throw UpdateException("The download isn't an app Android can read. Try again.")
            if (archive.packageName != context.packageName) throw UpdateException("The download isn't DroidACP (it's ${archive.packageName}), so it was deleted.")
            val installed = installedInfo(pm)
            if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) {
                throw UpdateException("Version ${archive.versionName ?: release.version} isn't newer than this copy (${installed.versionName}).")
            }
            val theirs = signers(archive)
            val ours = signers(installed)
            // Android checks this as well; this says why in words. An APK whose signers can't be read is left to Android.
            if (theirs != null && ours != null && theirs != ours) {
                throw UpdateException("The download is signed with another key than this copy of DroidACP, so Android wouldn't install it over it. It was deleted.")
            }
        } finally {
            copy.delete()
        }
    }

    /** True if this copy is signed with the release key, so a release can replace it. */
    private fun signedForReleases(): Boolean {
        val ours = signers(installedInfo(context.packageManager)) ?: return true
        return Releases.RELEASE_CERT_SHA256 in ours
    }

    private fun reason(e: Exception): String = when (e) {
        is UpdateException -> e.message.orEmpty()
        is IOException -> "Couldn't reach GitHub: ${e.message ?: e.javaClass.simpleName}. Check the connection and try again."
        else -> "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
    }

    private fun downloadFailure(reason: Int): String = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "not enough storage space"
        DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_CANNOT_RESUME -> "the connection broke off"
        DownloadManager.ERROR_TOO_MANY_REDIRECTS, DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "GitHub's answer was unexpected"
        DownloadManager.ERROR_FILE_ALREADY_EXISTS, DownloadManager.ERROR_FILE_ERROR -> "it couldn't be saved in Downloads"
        in 400..599 -> "GitHub answered $reason"
        else -> "error $reason"
    }

    private class UpdateException(message: String) : Exception(message)

    companion object {
        private const val TAG = "Updater"
        private const val DIR = "update"
        private const val APK = "application/vnd.android.package-archive"
        private const val PREFS = "update"
        private const val KEY_UPDATING_TO = "updatingTo"
        private const val KEY_DOWNLOADS = "downloads"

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

        /** The version DroidACP was updating itself to, if it was; forgotten once read. */
        @SuppressLint("ApplySharedPref")
        fun takeUpdatingTo(context: Context): String? {
            val version = prefs(context).getString(KEY_UPDATING_TO, null) ?: return null
            prefs(context).edit().remove(KEY_UPDATING_TO).commit()
            return version
        }

        @SuppressLint("ApplySharedPref")
        private fun rememberDownload(context: Context, id: Long) {
            val ids = prefs(context).getStringSet(KEY_DOWNLOADS, emptySet()).orEmpty() + id.toString()
            prefs(context).edit().putStringSet(KEY_DOWNLOADS, ids).commit()
        }

        /** Deletes DroidACP's downloaded updates, from Downloads too, and forgets them. */
        @SuppressLint("ApplySharedPref")
        private fun removeDownloads(context: Context) {
            val ids = prefs(context).getStringSet(KEY_DOWNLOADS, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }
            if (ids.isNotEmpty()) {
                runCatching { context.getSystemService(DownloadManager::class.java)?.remove(*ids.toLongArray()) }
                prefs(context).edit().remove(KEY_DOWNLOADS).commit()
            }
            File(context.cacheDir, DIR).listFiles()?.forEach { it.delete() }
        }

        /** After an update: the downloaded APK isn't needed, in Downloads or anywhere. */
        fun cleanUp(context: Context) = removeDownloads(context)
    }
}
