package com.droidacp.core.acp

/**
 * The tabs a message goes to, shown as chips in the message box (`/msg` step 2, protocol 29).
 * The rules are the window's (plasmaLLM 6b496bf and faa80f3), so both apps work alike:
 *
 * - While "/msg …" is typed, a whole name followed by a space, comma or colon becomes a chip,
 *   longest names first; a colon ends the names and is dropped.
 * - Chips from the To button or a person's menu leave the text alone ([typed] false), so a
 *   message can start with a tab's name.
 * - Sending with chips sends "/msg a, b: message" ([message]), step 1's command, so PlasmaLLM
 *   needs nothing new; a command typed in full ("/msg …", "/all …") goes as typed.
 */
data class MsgChips(
    val tabs: List<String> = emptyList(),
    /** The chips came from typing "/msg …": more names typed become chips too. */
    val typed: Boolean = false,
    /** The message has begun: no more names are taken from the text. */
    val namesDone: Boolean = false,
) {
    fun isEmpty() = tabs.isEmpty()

    fun add(name: String) = copy(tabs = if (name in tabs) tabs else tabs + name, namesDone = false)

    /** A chip from the To button or a person's menu: the text is left as it is. */
    fun picked(name: String) = add(name).copy(typed = false)

    fun remove(name: String): MsgChips = (tabs - name).let { if (it.isEmpty()) MsgChips() else copy(tabs = it) }

    /** Only the tabs still there (one may have closed). */
    fun keepOnly(names: List<String>): MsgChips = if (tabs.all { it in names }) this else (tabs.filter { it in names }).let { if (it.isEmpty()) MsgChips() else copy(tabs = it) }

    /**
     * What typing [text] does: names typed after "/msg" become chips and leave the text.
     * Returns the chips and what's left of the text (the same text when nothing changed).
     */
    fun absorb(text: String, names: List<String>): Pair<MsgChips, String> {
        if (namesDone) return this to text
        val command = COMMAND.find(text)
        if (if (tabs.isEmpty()) command == null else !typed) return this to text
        var rest = if (tabs.isEmpty()) text.substring(command!!.value.length) else text
        val longestFirst = names.sortedByDescending { it.length }
        val found = mutableListOf<String>()
        while (true) {
            val trimmed = rest.trimStart { it.isWhitespace() || it == ',' }
            val name = longestFirst.firstOrNull {
                trimmed.startsWith(it, ignoreCase = true) && trimmed.length > it.length && trimmed[it.length].let { c -> c.isWhitespace() || c == ',' || c == ':' }
            } ?: break
            found += name
            rest = trimmed.substring(name.length)
        }
        // "/msg " and a name begun: the list offers them.
        if (found.isEmpty() && tabs.isEmpty()) return this to text
        var done = false
        val colon = COLON.find(rest)
        if (colon != null) {
            rest = rest.substring(colon.value.length)
            done = true
        } else if (found.isNotEmpty()) {
            rest = rest.trimStart { it.isWhitespace() || it == ',' }
        }
        if (WORD_BEGUN.containsMatchIn(rest)) done = true
        var chips = this
        for (name in found) chips = chips.add(name)
        if (found.isNotEmpty()) chips = chips.copy(typed = true)
        return chips.copy(namesDone = done) to rest
    }

    /**
     * The tabs the list offers while there are chips: only while names are typed after "/msg"
     * and one has been begun (never over the chat while the box is empty). Null: no list.
     */
    fun offered(text: String, names: List<String>): List<String>? {
        if (tabs.isEmpty() || !typed || namesDone || text.isEmpty() || text.any { it.isWhitespace() }) return null
        return names.filter { it !in tabs && it.startsWith(text, ignoreCase = true) }.ifEmpty { null }
    }

    /** [name] picked from the list: its chip, and the word begun taken out of [text]. */
    fun pick(text: String, name: String): Pair<MsgChips, String> =
        if (text.startsWith("/msg")) add(name).copy(typed = true) to ""
        else add(name) to text.replace(LAST_WORD, "")

    /**
     * What Send sends: "/msg a, b: text" with chips, [text] itself without them or when it's a
     * command typed in full; null when there are chips and nothing to say.
     */
    fun message(text: String): String? = when {
        tabs.isEmpty() || TYPED_COMMAND.containsMatchIn(text) -> text
        text.isBlank() -> null
        else -> "/msg ${tabs.joinToString(", ")}: $text"
    }

    /** For rememberSaveable: the chips, then whether they were typed and whether the names are done. */
    fun toSaved(): List<String> = listOf(typed.toString(), namesDone.toString()) + tabs

    companion object {
        private val COMMAND = Regex("""^/msg\s+""")
        private val COLON = Regex("""^[\s,]*:\s*""")
        private val WORD_BEGUN = Regex("""^\S+\s""")
        private val LAST_WORD = Regex("""[^\s,]*$""")
        private val TYPED_COMMAND = Regex("""^/(all|msg)(\s|$)""")

        fun fromSaved(saved: List<String>): MsgChips =
            if (saved.size < 2) MsgChips() else MsgChips(saved.drop(2), saved[0] == "true", saved[1] == "true")
    }
}
