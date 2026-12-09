package com.droidacp.core.chat

/**
 * What the permission dialog warns about when it folds a long command: words that delete,
 * overwrite, publish or need root, so a risky line can't hide below "Show all", and a
 * working folder outside the chat's. The words are a hint, not a check: a command with
 * none of them can still do harm, and the dialog says so by showing it in full on a tap.
 */
object CommandRisk {
    private val WORDS = listOf(
        "rm" to Regex("""(^|[\s;&|(`'"])(sudo\s+)?rm\s"""),
        "sudo" to Regex("""\bsudo\b"""),
        "git push" to Regex("""\bgit\s+push\b"""),
        "git reset --hard" to Regex("""\bgit\s+reset\s+--hard\b"""),
        "git clean" to Regex("""\bgit\s+clean\b"""),
        "dd" to Regex("""(^|[\s;&|(])dd\s+\S*of="""),
        "mkfs" to Regex("""\bmkfs\b"""),
        "chmod" to Regex("""\bchmod\b"""),
        "chown" to Regex("""\bchown\b"""),
        "kill" to Regex("""\b(kill|pkill|killall)\s"""),
        "a download run as a script" to Regex("""\b(curl|wget)\b[^\n|]*\|\s*(sudo\s+)?(ba|z)?sh\b"""),
        "shutdown" to Regex("""\b(shutdown|reboot|poweroff)\b"""),
    )

    /** The risky words in [text], each once, in the order of the list above. */
    fun words(text: String): List<String> = WORDS.filter { (_, re) -> re.containsMatchIn(text) }.map { it.first }

    /** Names agents give a command's working folder. */
    val FOLDER_KEYS = listOf("Cwd", "cwd", "workdir", "working_directory")

    /**
     * [folder] when it is outside [chatFolder] (neither it nor below it), else null. Unknown
     * when either is missing or relative, so null: the dialog only warns when it's sure.
     */
    fun outside(folder: String?, chatFolder: String?): String? {
        val f = folder?.trim()?.trimEnd('/')?.ifEmpty { "/" } ?: return null
        val c = chatFolder?.trim()?.trimEnd('/')?.ifEmpty { "/" } ?: return null
        if (!f.startsWith("/") || !c.startsWith("/")) return null
        if (f == c || c == "/" || f.startsWith("$c/")) return null
        return f
    }
}
