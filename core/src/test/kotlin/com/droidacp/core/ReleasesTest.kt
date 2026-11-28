package com.droidacp.core

import com.droidacp.core.update.Releases
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Check for updates": reading GitHub's answers about DroidACP's releases. */
class ReleasesTest {
    // GitHub's releases/latest for v0.1.112, cut down to what's read (assets in GitHub's order).
    private val latest = """
        {"tag_name":"v0.1.112","html_url":"https://github.com/ronmurphy/DroidACP/releases/tag/v0.1.112","draft":false,
         "assets":[
          {"name":"DroidACP-0.1.112-mapping.txt.gz","size":5104862,
           "digest":"sha256:7cfcbbbc5381f2dc64acb78abf6c8c20a30d60013d64c7f027e38dc5041bf8ba",
           "browser_download_url":"https://github.com/ronmurphy/DroidACP/releases/download/v0.1.112/DroidACP-0.1.112-mapping.txt.gz"},
          {"name":"DroidACP-0.1.112.apk","size":3351798,
           "digest":"sha256:666F15E972EBC409856A4EF64F10A7910AF07DCFA38344DCBA8A5A04C3D8BBB1",
           "browser_download_url":"https://github.com/ronmurphy/DroidACP/releases/download/v0.1.112/DroidACP-0.1.112.apk"}
         ]}
    """.trimIndent()

    @Test
    fun theLatestReleaseAndItsApk() {
        val release = Releases.parseLatest(latest)!!
        assertEquals("0.1.112", release.version)
        assertEquals("v0.1.112", release.tag)
        assertEquals("https://github.com/ronmurphy/DroidACP/releases/tag/v0.1.112", release.pageUrl)
        val apk = release.apk!!
        assertEquals("DroidACP-0.1.112.apk", apk.name, "the app, not the mapping file")
        assertEquals("https://github.com/ronmurphy/DroidACP/releases/download/v0.1.112/DroidACP-0.1.112.apk", apk.url)
        assertEquals(3351798, apk.size)
        assertEquals("666f15e972ebc409856a4ef64f10a7910af07dcfa38344dcba8a5a04c3d8bbb1", apk.sha256, "lowercase, without sha256:")
    }

    @Test
    fun aReleaseWithoutItsApkOrDigestYet() {
        val noApk = Releases.parseLatest("""{"tag_name":"v0.1.113","assets":[]}""")!!
        assertNull(noApk.apk, "the build hasn't uploaded it yet")
        assertEquals(Releases.PAGE_URL, noApk.pageUrl)
        val noDigest = Releases.parseLatest(
            """{"tag_name":"v0.1.113","assets":[{"name":"DroidACP-0.1.113.apk","size":1,"browser_download_url":"https://x/a.apk"}]}""",
        )!!
        assertNull(noDigest.apk!!.sha256, "older assets may have no digest")
        val oddDigest = Releases.parseLatest(
            """{"tag_name":"v0.1.113","assets":[{"name":"a.apk","digest":"md5:abc","browser_download_url":"https://x/a.apk"}]}""",
        )!!
        assertNull(oddDigest.apk!!.sha256)
    }

    @Test
    fun notAReleaseIsNull() {
        assertNull(Releases.parseLatest("""{"message":"Not Found","documentation_url":"https://docs.github.com"}"""))
        assertNull(Releases.parseLatest("""{"tag_name":"nightly"}"""), "not a version")
        assertNull(Releases.parseLatest("<html>rate limited</html>"))
    }

    @Test
    fun versionsCompareNumberByNumber() {
        assertTrue(Releases.isNewer("0.1.112", "0.1.110"))
        assertTrue(Releases.isNewer("0.1.112", "0.1.99"), "not as text")
        assertTrue(Releases.isNewer("0.2.0", "0.1.400"))
        assertTrue(Releases.isNewer("v0.1.2", "0.1.1"))
        assertTrue(Releases.isNewer("0.1.1.1", "0.1.1"))
        assertFalse(Releases.isNewer("0.1.110", "0.1.110"), "the same")
        assertFalse(Releases.isNewer("0.1.110", "0.1.112"), "older")
        assertFalse(Releases.isNewer("0.1", "0.1.0"))
        assertFalse(Releases.isNewer("nightly", "0.1.1"))
        assertTrue(Releases.isNewer("0.1.112", "0.1.1-debug"), "a suffix is left out")
        assertTrue(Releases.isNewer("0.1.112", "dev"), "a version that isn't numbers is older than any")
    }

    // GitHub's compare v0.1.110...v0.1.112, oldest first, as it sends them.
    private fun compare(vararg messages: String) =
        """{"status":"ahead","commits":[${messages.joinToString(",") { """{"sha":"x","commit":{"message":${quote(it)}}}""" }}]}"""

    private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    @Test
    fun whatsNewIsEachMergedBranchNewestFirst() {
        val body = compare(
            "CI: actions/setup-java v5 (v4 is deprecated)\n\nCo-Authored-By: Claude",
            "Merge branch setup-java-v5: CI on actions/setup-java v5 [skip ci]",
            "Read Antigravity's tool names like Claude's; report companion protocol 21\n\nMore words.",
            "Merge branch agent-tool-names: Antigravity's tool names, companion protocol 21",
            "Merge branch 'more-clothes' into main: shorts, skirts, dresses and holiday hats",
            "Merge pull request #2: 🛑 Hold, and 🛑 by message from any device",
        )
        assertEquals(
            listOf(
                "🛑 Hold, and 🛑 by message from any device",
                "shorts, skirts, dresses and holiday hats",
                "Antigravity's tool names, companion protocol 21",
            ),
            Releases.whatsNew(body),
            "the build-only change ([skip ci]) is left out",
        )
    }

    @Test
    fun withoutMergesEveryCommitsFirstLine() {
        val body = compare("Fix a flaky test\n\nDetails", "Merge branch 'x'", "Show the battery [skip ci]", "Tag releases as v0.1.N")
        assertEquals(listOf("Tag releases as v0.1.N", "Fix a flaky test"), Releases.whatsNew(body))
    }

    @Test
    fun aLongListIsCutAndABadAnswerIsEmpty() {
        val many = compare(*Array(20) { "Merge branch b$it: change $it" })
        val news = Releases.whatsNew(many, limit = 3)
        assertEquals(listOf("change 19", "change 18", "change 17"), news)
        assertEquals(emptyList(), Releases.whatsNew("""{"message":"Not Found"}"""))
        assertEquals(emptyList(), Releases.whatsNew("not json"))
    }

    @Test
    fun urls() {
        assertEquals("https://api.github.com/repos/ronmurphy/DroidACP/releases/latest", Releases.LATEST_URL)
        assertEquals(
            "https://api.github.com/repos/ronmurphy/DroidACP/compare/v0.1.110...v0.1.112",
            Releases.compareUrl(Releases.tagOf("0.1.110"), "v0.1.112"),
        )
    }
}
