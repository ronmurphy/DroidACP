package com.droidacp.core.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** DroidACP's newest release on GitHub, as "Check for updates" sees it. */
data class Release(
    /** "0.1.112", without the tag's "v". */
    val version: String,
    /** "v0.1.112". */
    val tag: String,
    /** The release's page, for "Open on GitHub". */
    val pageUrl: String,
    /** The app itself; null while the build hasn't uploaded it yet. */
    val apk: Asset?,
)

data class Asset(
    val name: String,
    val url: String,
    val size: Long,
    /** Lowercase hex, from GitHub's `digest` ("sha256:…"). Older assets may not have one. */
    val sha256: String?,
)

/**
 * Reads GitHub's answers about DroidACP's releases. Each release is built and published by
 * the repo's own workflow, from `main` only, as `v0.1.<build>` with `DroidACP-0.1.<build>.apk`
 * (and a mapping file, which isn't the app). The network and the install are the app's.
 */
object Releases {
    const val REPO = "ronmurphy/DroidACP"
    const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"
    const val PAGE_URL = "https://github.com/$REPO/releases/latest"

    /**
     * The SHA-256 of the certificate releases are signed with (since 0.1.35). A copy signed
     * with anything else (a debug build's development key) can't be updated by a release:
     * Android refuses an update signed with another key.
     */
    const val RELEASE_CERT_SHA256 = "6e6fbe313cc8711fe35532c339e36f09fe078c7c0f07f5ca2451099fac60f381"

    /** The commits from one release to another, for "What's new". */
    fun compareUrl(fromTag: String, toTag: String) = "https://api.github.com/repos/$REPO/compare/$fromTag...$toTag"

    fun tagOf(version: String) = "v$version"

    private val json = Json { ignoreUnknownKeys = true }

    /** `releases/latest`'s answer; null if it isn't one. */
    fun parseLatest(body: String): Release? {
        val release = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val tag = release.string("tag_name") ?: return null
        val version = tag.removePrefix("v").removePrefix("V")
        if (versionParts(version) == null) return null
        val apk = (release["assets"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { it.string("name")?.endsWith(".apk", ignoreCase = true) == true }
            ?.let { asset ->
                val url = asset.string("browser_download_url") ?: return@let null
                Asset(
                    name = asset.string("name").orEmpty(),
                    url = url,
                    size = asset["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                    sha256 = asset.string("digest")
                        ?.takeIf { it.startsWith("sha256:", ignoreCase = true) }
                        ?.substringAfter(':')
                        ?.lowercase()
                        ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } },
                )
            }
        return Release(version, tag, release.string("html_url") ?: PAGE_URL, apk)
    }

    /**
     * True if [candidate] is a later version than [current], compared number by number
     * ("0.1.112" is later than "0.1.99"). A version that isn't numbers counts as older than any.
     */
    fun isNewer(candidate: String, current: String): Boolean {
        val new = versionParts(candidate) ?: return false
        val old = versionParts(current) ?: return true
        for (i in 0 until maxOf(new.size, old.size)) {
            val a = new.getOrElse(i) { 0 }
            val b = old.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** "0.1.112" → [0, 1, 112]; a suffix after the numbers ("0.1.1-debug") is left out. */
    private fun versionParts(version: String): List<Long>? {
        val numbers = version.trim().removePrefix("v").substringBefore('-').substringBefore('+').split('.')
        if (numbers.isEmpty() || numbers.any { it.isEmpty() || !it.all(Char::isDigit) || it.length > 18 }) return null
        return numbers.map { it.toLong() }
    }

    // "Merge branch more-clothes: shorts, skirts…", "Merge pull request #2: 🛑 Hold…"
    private val mergeSummary = Regex("^Merge (?:branch|pull request) (?:'[^']*'|\\S+)(?: into \\S+)?: (.+)$")
    private val skipCi = Regex("\\s*\\[(?:skip ci|ci skip)]\\s*", RegexOption.IGNORE_CASE)

    /**
     * What's new between two releases, newest first, from GitHub's `compare` answer. Each
     * change comes in on a branch, and its merge says what it does ("Merge branch x: what"), so
     * those are the list; without any, every commit's first line. Changes marked `[skip ci]`
     * change only the build or the docs, not the app, so they're left out.
     */
    fun whatsNew(compareBody: String, limit: Int = 8): List<String> {
        val root = runCatching { json.parseToJsonElement(compareBody).jsonObject }.getOrNull() ?: return emptyList()
        val subjects = (root["commits"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.get("commit") as? JsonObject }
            .mapNotNull { it.string("message")?.lineSequence()?.firstOrNull()?.trim() }
            .filter { it.isNotEmpty() && !skipCi.containsMatchIn(it) }
        val merges = subjects.mapNotNull { mergeSummary.find(it)?.groupValues?.get(1)?.trim() }
        val lines = merges.ifEmpty { subjects.filterNot { it.startsWith("Merge ") } }
        return lines.reversed().distinct().take(limit)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
}
