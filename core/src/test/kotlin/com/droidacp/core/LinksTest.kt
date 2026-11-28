package com.droidacp.core

import com.droidacp.core.markdown.LinkTarget
import com.droidacp.core.markdown.Links
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tapping a link in an agent's message: what opens, and what's a file on the computer. */
class LinksTest {
    @Test
    fun webEmailAndAppLinksOpen() {
        for (url in listOf("https://github.com/ronmurphy/DroidACP", "http://localhost:8080/x", "mailto:someone@example.com", "geo:0,0?q=cats", "market://details?id=x")) {
            assertEquals(LinkTarget.Open(url), Links.target(url), url)
        }
        assertEquals(LinkTarget.Open("https://x.org"), Links.target(" <https://x.org> "), "trimmed, without <>")
    }

    @Test
    fun aFileLinkIsAFileOnTheComputer() {
        // The link that closed DroidACP on 2026-11-28 (Antigravity's picture).
        val url = "file:///home/brad/.gemini/antigravity-cli/brain/c04b1f54/tuxedo_cat_pixel_art_1795887907537.jpg"
        assertEquals(
            LinkTarget.ComputerFile("/home/brad/.gemini/antigravity-cli/brain/c04b1f54/tuxedo_cat_pixel_art_1795887907537.jpg", "tuxedo_cat_pixel_art_1795887907537.jpg"),
            Links.target(url),
        )
        assertEquals(LinkTarget.ComputerFile("/home/a b.png", "a b.png"), Links.target("file:///home/a%20b.png"), "decoded")
        assertEquals(LinkTarget.ComputerFile("/tmp/x.txt", "x.txt"), Links.target("FILE://localhost/tmp/x.txt"))
    }

    @Test
    fun pathsAreFilesOnTheComputer() {
        assertEquals(LinkTarget.ComputerFile("/home/brad/notes.md", "notes.md"), Links.target("/home/brad/notes.md"))
        assertEquals(LinkTarget.ComputerFile("~/Downloads/a.png", "a.png"), Links.target("~/Downloads/a.png"))
        assertEquals(LinkTarget.ComputerFile("src/Foo.kt:12", "Foo.kt"), Links.target("src/Foo.kt:12"), "a line number isn't a scheme")
        assertEquals(LinkTarget.ComputerFile("app/Main.kt:12:5", "Main.kt"), Links.target("app/Main.kt:12:5"))
        assertEquals(LinkTarget.ComputerFile("docs/README.md#install", "README.md"), Links.target("docs/README.md#install"))
        assertEquals(LinkTarget.ComputerFile("""C:\Users\me\a.txt""", "a.txt"), Links.target("""C:\Users\me\a.txt"""), "a drive letter isn't a scheme")
        assertEquals(LinkTarget.ComputerFile("app/src/", "src"), Links.target("app/src/"), "a folder")
        assertEquals(LinkTarget.ComputerFile("TASKLIST.md", "TASKLIST.md"), Links.target("TASKLIST.md"))
    }

    @Test
    fun thisPhonesDataAndScriptsDontOpen() {
        for (url in listOf("content://com.droidacp.pictures/x.png", "javascript:alert(1)", "data:text/html,hi", "intent:#Intent;end", "Intent://x")) {
            assertEquals(LinkTarget.CantOpen(url), Links.target(url), url)
        }
    }

    @Test
    fun emptyOrSamePageGoesNowhere() {
        assertEquals(LinkTarget.Nowhere, Links.target(""))
        assertEquals(LinkTarget.Nowhere, Links.target("  "))
        assertEquals(LinkTarget.Nowhere, Links.target("#what-s-new"))
    }
}
