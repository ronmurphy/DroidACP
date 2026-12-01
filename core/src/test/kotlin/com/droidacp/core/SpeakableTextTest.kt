package com.droidacp.core

import com.droidacp.core.chat.SpeakableText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the reader says for an agent's message: its words, without code or Markdown's marks. */
class SpeakableTextTest {
    @Test
    fun codeIsSkipped() {
        val message = """
            I renamed `load` to `reload`:

            ```kotlin
            fun reload(path: String) = path
            ```

            ~~~
            print("hello")
            ~~~

            That's all.
        """.trimIndent()
        assertEquals("I renamed load to reload:\n\nThat's all.", SpeakableText.of(message))
    }

    @Test
    fun markdownsMarksGo() {
        val message = """
            ## What changed

            - **The card** shows in *both* views
            - [The docs](https://example.com/docs) say why
            1. See https://github.com/ronmurphy/DroidACP/releases for it
            > A quote
            ---
            | File | Lines |
            |------|------:|
            | a.kt | 12 |
        """.trimIndent()
        assertEquals(
            listOf(
                "What changed.",
                "",
                "The card shows in both views.",
                "The docs say why.",
                "See a link for it.",
                "A quote.",
                "File, Lines.",
                "a.kt, 12.",
            ).joinToString("\n"),
            SpeakableText.of(message),
        )
    }

    @Test
    fun namesWithUnderscoresAndStarsStay() {
        assertEquals("Call snake_case_name with 2 * 3 * 4.", SpeakableText.of("Call snake_case_name with 2 * 3 * 4"))
        assertEquals("Only code here.", SpeakableText.of("Only code here.\n```\nx = 1\n```"))
        assertEquals("", SpeakableText.of("```\nx = 1\n```"))
    }

    @Test
    fun longTextComesInPieces() {
        val paragraph = "This is a sentence that goes on for a while. ".repeat(10).trim()
        val text = listOf(paragraph, paragraph, paragraph).joinToString("\n\n")
        val pieces = SpeakableText.chunks(text, 500)
        assertTrue(pieces.all { it.length <= 500 }, pieces.map { it.length }.toString())
        assertEquals(text.replace(Regex("\\s+"), " "), pieces.joinToString(" ").replace(Regex("\\s+"), " "))
        assertEquals(3, pieces.size, "one per paragraph")
        assertEquals(listOf("short"), SpeakableText.chunks("short", 500))
        // No break anywhere: cut at the limit.
        assertEquals(listOf("a".repeat(10), "a".repeat(5)), SpeakableText.chunks("a".repeat(15), 10))
    }
}
