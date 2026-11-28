package com.droidacp.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.ui.platform.UriHandler
import com.droidacp.core.markdown.LinkTarget
import com.droidacp.core.markdown.Links

/**
 * Opens the links in agents' messages. Web, email and other apps' links open in the app for
 * them; a file on the computer (a path, `file://`) can't open on the phone, so a message says
 * so. No link closes DroidACP: Android's own handler throws when no app opens a link, and
 * Android closes an app that hands another a `file://` link (it did on 2026-11-28).
 */
class ChatLinks(private val context: Context) : UriHandler {
    override fun openUri(uri: String) {
        when (val target = Links.target(uri)) {
            is LinkTarget.Open -> open(target.url)
            is LinkTarget.ComputerFile -> say("“${target.name}” is a file on the computer, so it doesn't open here.")
            is LinkTarget.CantOpen -> say("DroidACP doesn't open this kind of link from a message.")
            LinkTarget.Nowhere -> {}
        }
    }

    private fun open(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: android.content.ActivityNotFoundException) {
            say("No app here opens this link.")
        } catch (e: RuntimeException) {
            Log.w("DroidACP", "Couldn't open a link from a message", e)
            say("Couldn't open this link.")
        }
    }

    private fun say(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}
