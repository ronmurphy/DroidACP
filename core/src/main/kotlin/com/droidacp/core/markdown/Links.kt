package com.droidacp.core.markdown

/** What tapping a link in an agent's message does on the phone. */
sealed interface LinkTarget {
    /** A web page, an email address or another app's link: Android opens it, if an app here can. */
    data class Open(val url: String) : LinkTarget

    /**
     * A file on the computer the agent works on: a path (`/home/…`, `~/…`, `src/Foo.kt:12`,
     * `C:\…`) or a `file://` link. The phone can't open it, and handing a `file://` link to
     * another app makes Android close DroidACP.
     */
    data class ComputerFile(val path: String, val name: String) : LinkTarget

    /** A kind of link a message doesn't get to open here (another app's data, a script). */
    data class CantOpen(val url: String) : LinkTarget

    /** Nothing to open: empty, or a place in the same page (`#…`). */
    data object Nowhere : LinkTarget
}

object Links {
    // At least two letters, so "C:\…" is a path; no dots, so "Foo.kt:12" is too.
    private val scheme = Regex("^([A-Za-z][A-Za-z0-9+\\-]+):")
    private val lineSuffix = Regex(":\\d+(?::\\d+)?$")

    /** Links that name this phone's data or run something, which an agent's message doesn't get to open. */
    private val refused = setOf("content", "data", "javascript", "vbscript", "intent", "android-app")

    fun target(url: String): LinkTarget {
        val link = url.trim().removeSurrounding("<", ">").trim()
        if (link.isEmpty() || link.startsWith("#")) return LinkTarget.Nowhere
        val kind = scheme.find(link)?.groupValues?.get(1)?.lowercase()
        return when (kind) {
            null -> computerFile(link)
            "file" -> computerFile(fileUrlPath(link))
            in refused -> LinkTarget.CantOpen(link)
            else -> LinkTarget.Open(link)
        }
    }

    private fun computerFile(path: String): LinkTarget {
        val file = path.substringBefore('#').replace(lineSuffix, "").trimEnd('/', '\\')
        val name = file.substringAfterLast('/').substringAfterLast('\\')
        return LinkTarget.ComputerFile(path, name.ifEmpty { path })
    }

    /** "file:///home/x%20y.jpg" → "/home/x y.jpg". */
    private fun fileUrlPath(link: String): String =
        runCatching { java.net.URI(link).path }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: link.replaceFirst(Regex("^file:(//[^/]*)?", RegexOption.IGNORE_CASE), "")
}
