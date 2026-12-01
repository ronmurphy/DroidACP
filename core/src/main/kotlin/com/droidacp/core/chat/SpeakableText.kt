package com.droidacp.core.chat

/**
 * An agent's message (Markdown) as words to read aloud: code blocks are skipped, as the user
 * asked, and the Markdown's marks go, so the voice doesn't read out asterisks, hashes or
 * addresses. Links keep their words, a bare address becomes "a link", a table's cells are read
 * row by row, and each line ends in a stop so the voice pauses between them.
 */
object SpeakableText {
    private val fence = Regex("^\\s*(```|~~~)")
    private val image = Regex("!\\[([^\\]]*)]\\([^)]*\\)")
    private val link = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val address = Regex("\\bhttps?://\\S+")
    private val heading = Regex("^\\s{0,3}#{1,6}\\s+")
    private val bullet = Regex("^\\s*(?:[-*+]|\\d{1,3}[.)])\\s+(?:\\[[ xX]]\\s+)?")
    private val quote = Regex("^\\s*(?:>\\s?)+")
    private val rule = Regex("^\\s*(?:[-*_]\\s*){3,}$")
    private val tableRule = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(?:\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")
    private val strong = Regex("(\\*\\*|__|~~)(.+?)\\1")
    private val emphasis = Regex("(?<![\\w*])\\*(?!\\s)([^*\\n]+?)(?<!\\s)\\*(?![\\w*])")
    private val tag = Regex("</?[a-zA-Z][^>]*>")
    private val endsSentence = Regex("[.!?:;…]$")

    fun of(markdown: String): String {
        val lines = mutableListOf<String>()
        var inCode = false
        for (raw in markdown.lines()) {
            if (fence.containsMatchIn(raw)) {
                inCode = !inCode
                continue
            }
            if (inCode) continue
            if (rule.matches(raw) || tableRule.matches(raw)) continue
            var line = raw
            line = heading.replace(line, "")
            line = quote.replace(line, "")
            line = bullet.replace(line, "")
            if (line.trimStart().startsWith("|")) {
                line = line.trim().trim('|').split('|').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
            }
            line = image.replace(line) { it.groupValues[1] }
            line = link.replace(line) { it.groupValues[1] }
            line = address.replace(line, "a link")
            line = strong.replace(line) { it.groupValues[2] }
            line = emphasis.replace(line) { it.groupValues[1] }
            line = tag.replace(line, "")
            line = line.replace("`", "").replace(Regex("\\s+"), " ").trim()
            if (line.isEmpty()) {
                if (lines.isNotEmpty() && lines.last().isNotEmpty()) lines += ""
                continue
            }
            // A pause between lines: a list item or a heading has no stop of its own.
            lines += if (endsSentence.containsMatchIn(line)) line else "$line."
        }
        return lines.joinToString("\n").trim()
    }

    /**
     * [text] in pieces of at most [max] characters, for a voice that takes only so much at
     * once: at paragraph breaks where it can, else at sentences, else at spaces.
     */
    fun chunks(text: String, max: Int): List<String> {
        require(max > 0)
        val out = mutableListOf<String>()
        var rest = text.trim()
        while (rest.length > max) {
            val window = rest.substring(0, max + 1)
            val cut = listOf(window.lastIndexOf("\n\n"), window.lastIndexOf('\n'), lastSentenceEnd(window), window.lastIndexOf(' '))
                .firstOrNull { it > max / 3 } ?: max
            out += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out.filter { it.isNotEmpty() }
    }

    private fun lastSentenceEnd(s: String): Int {
        val i = maxOf(s.lastIndexOf(". "), s.lastIndexOf("! "), s.lastIndexOf("? "))
        return if (i < 0) -1 else i + 1
    }
}
