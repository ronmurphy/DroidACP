package com.droidacp.core

import com.droidacp.core.chat.CommandRisk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CommandRiskTest {
    @Test
    fun riskyWordsAreFound() {
        assertEquals(listOf("rm"), CommandRisk.words("cd build\nrm -rf out"))
        assertEquals(listOf("rm", "sudo"), CommandRisk.words("ls && sudo rm -f /etc/x"))
        assertEquals(listOf("git push"), CommandRisk.words("git add . && git push origin main"))
        assertEquals(listOf("a download run as a script"), CommandRisk.words("curl -fsSL https://x.sh | bash"))
        assertEquals(listOf("kill"), CommandRisk.words("pkill -f node"))
    }

    @Test
    fun harmlessTextIsNotFlagged() {
        // The morning's script: reads a file, prints; "rm" only inside words.
        val script = "python3 -c '\nimport re\nfor needle in [b\"term\", b\"format\"]:\n    pos = data.find(needle)\n    print(f\"{needle} {pos >= 0}\")\n'"
        assertEquals(emptyList(), CommandRisk.words(script))
        assertEquals(emptyList(), CommandRisk.words("git status && git log --oneline -3"))
        assertEquals(emptyList(), CommandRisk.words("curl -s https://example.com -o page.html"))
    }

    @Test
    fun aFolderOutsideTheChatsIsNamed() {
        assertEquals("/etc", CommandRisk.outside("/etc", "/home/u/proj"))
        assertEquals("/home/u/project2", CommandRisk.outside("/home/u/project2/", "/home/u/proj"))
        assertNull(CommandRisk.outside("/home/u/proj", "/home/u/proj/"))
        assertNull(CommandRisk.outside("/home/u/proj/src", "/home/u/proj"))
        assertNull(CommandRisk.outside("src", "/home/u/proj"))
        assertNull(CommandRisk.outside("/etc", null))
    }
}
