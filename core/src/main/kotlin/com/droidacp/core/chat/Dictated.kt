package com.droidacp.core.chat

/**
 * What the microphone heard, added to the message box's text. Android 13 and later can add
 * punctuation and capitals themselves (the recognizer is asked to); older ones give bare words,
 * so a part that starts the message, or follows the end of a sentence, starts with a capital
 * here either way. A part follows the text with a space, or straight after a line break.
 */
object Dictated {
    private val sentenceEnds = setOf('.', '!', '?', '…')

    fun join(before: String, heard: String): String {
        val part = heard.trim()
        if (part.isEmpty()) return before
        if (before.endsWith("\n")) return before + capitalized(part)
        val text = before.trimEnd()
        if (text.isEmpty()) return capitalized(part)
        return "$text " + if (text.last() in sentenceEnds) capitalized(part) else part
    }

    private fun capitalized(part: String) = part.replaceFirstChar { it.uppercaseChar() }
}
