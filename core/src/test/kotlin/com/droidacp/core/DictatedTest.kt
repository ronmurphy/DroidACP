package com.droidacp.core

import com.droidacp.core.chat.Dictated
import kotlin.test.Test
import kotlin.test.assertEquals

/** The microphone's words added to the message box: a capital where a sentence starts. */
class DictatedTest {
    @Test
    fun aMessageStartsWithACapital() {
        assertEquals("Okay this is a test", Dictated.join("", "okay this is a test"))
        assertEquals("Okay this is a test.", Dictated.join("  ", "Okay this is a test."), "already formatted")
    }

    @Test
    fun partsFollowWhatsThere() {
        assertEquals("Okay this is a test and more", Dictated.join("Okay this is a test", "and more"))
        assertEquals("It works. Then this", Dictated.join("It works.", "then this"))
        assertEquals("Really? Yes", Dictated.join("Really? ", "yes"))
        assertEquals("Look at ChatView.kt then", Dictated.join("Look at ChatView.kt", "then"), "only a stop at the end starts a sentence")
        assertEquals("First line\nSecond", Dictated.join("First line\n", "second"))
        assertEquals("As it was", Dictated.join("As it was", "   "))
    }
}
