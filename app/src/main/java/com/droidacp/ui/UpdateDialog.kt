package com.droidacp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droidacp.core.update.Release
import com.droidacp.core.update.Releases
import com.droidacp.update.UpdateState
import java.util.Locale

/** What an update would interrupt: the agent at work, if one is. */
data class UpdateContext(
    val current: String,
    /** The connected agent's name while it's working, else null. */
    val workingAgent: String?,
    /** The agent runs on the computer (PlasmaLLM), so its chat goes on while DroidACP updates. */
    val onComputer: Boolean,
    /** A notification can say when the update is done (Android 13+ asks for that). */
    val canNotify: Boolean,
    /** Where a downloaded update is, in words. */
    val downloadPlace: (Release) -> String = { "Download/DroidACP-${it.version}.apk" },
)

/** "Check for updates" from the ⋮ menu, from checking to handing the APK to Android. */
@Composable
fun UpdateDialog(
    state: UpdateState,
    info: UpdateContext,
    onUpdate: (Release) -> Unit,
    /** False if no app could open the Download folder. */
    onOpenDownloads: () -> Boolean,
    onCheckAgain: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (state is UpdateState.Idle) return
    val uri = LocalUriHandler.current
    val openPage: (String) -> Unit = { url -> runCatching { uri.openUri(url) } }
    when (state) {
        UpdateState.Idle -> {}

        UpdateState.Checking -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Checking for updates") },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text("Asking GitHub for DroidACP's newest release…")
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )

        is UpdateState.Latest -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("DroidACP is up to date") },
            text = {
                Text(
                    if (state.version == state.newest) "You have ${state.version}, the newest release."
                    else "You have ${state.version}. The newest release on GitHub is ${state.newest}.",
                )
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )

        is UpdateState.Available -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("DroidACP ${state.release.version} is out") },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val size = state.release.apk?.size?.takeIf { it > 0 }?.let { " The download is ${megabytes(it)}." }.orEmpty()
                    Text("You have ${info.current}.$size")
                    if (state.notes.isNotEmpty()) {
                        Text("What's new", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (note in state.notes) Text("• ${note.replaceFirstChar { it.titlecase(Locale.getDefault()) }}")
                        }
                    }
                    Text(closingNote(info), style = MaterialTheme.typography.bodySmall)
                    if (info.workingAgent != null) {
                        val going = if (info.onComputer) "Its chat on the computer goes on, and DroidACP joins it again when you open it." else "Updating now disconnects it, which may stop what it's doing."
                        Text("${info.workingAgent} is working. $going", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { onUpdate(state.release) }) { Text("Update") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
        )

        is UpdateState.CantUpdateItself -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("DroidACP ${state.release.version} is out") },
            text = {
                Text(
                    "This copy (${info.current}) is a test build, signed with the development key, so Android won't let a release " +
                        "replace it. To use the releases, uninstall this copy, which removes its saved agents, then install from GitHub.",
                )
            },
            confirmButton = { TextButton(onClick = { openPage(state.release.pageUrl); onDismiss() }) { Text("Open on GitHub") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )

        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading ${state.release.version}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val fraction = if (state.total > 0) (state.done.toFloat() / state.total).coerceIn(0f, 1f) else null
                    val words = if (state.total > 0) "${megabytes(state.done)} of ${megabytes(state.total)}" else megabytes(state.done)
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = words })
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = words })
                    }
                    Text(words, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )

        is UpdateState.Downloaded -> {
            var noFolder by remember(state) { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("DroidACP ${state.release.version} is downloaded") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "It matches the release on GitHub. To install it, tap Open Download folder, then " +
                                "DroidACP-${state.release.version}.apk. Android asks \"Update this app?\" (the first time, it may ask " +
                                "you to let the Files app install apps), and Play Protect may scan it first.",
                        )
                        Text(
                            "Open it from the Download folder: from the download's notification or Android's Downloads list, " +
                                "Android won't install it, because DroidACP doesn't have permission to install apps.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (noFolder) {
                            Text(
                                "No app here opens the folder. Open your files app and find ${info.downloadPlace(state.release)}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Text(closingNote(info), style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = { TextButton(onClick = { if (!onOpenDownloads()) noFolder = true }) { Text("Open Download folder") } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Later") } },
            )
        }

        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(if (state.release != null) "DroidACP wasn't updated" else "Couldn't check for updates") },
            text = { Text(state.message) },
            confirmButton = {
                if (state.release != null) {
                    TextButton(onClick = { onUpdate(state.release) }) { Text("Try again") }
                } else {
                    TextButton(onClick = onCheckAgain) { Text("Try again") }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { openPage(state.release?.pageUrl ?: Releases.PAGE_URL); onDismiss() }) { Text("Open on GitHub") }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            },
        )
    }
}

private fun closingNote(info: UpdateContext): String =
    "DroidACP closes while Android replaces it. " +
        if (info.canNotify) "A notification says when it's done: tap it to open your chat again." else "Open it again from your home screen afterwards."

private fun megabytes(bytes: Long): String = String.format(Locale.getDefault(), "%.1f MB", bytes / 1_048_576.0)
