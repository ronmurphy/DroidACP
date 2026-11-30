package com.droidacp.core.acp

import com.droidacp.core.rpc.arr
import com.droidacp.core.rpc.bool
import com.droidacp.core.rpc.long
import com.droidacp.core.rpc.obj
import com.droidacp.core.rpc.objects
import com.droidacp.core.rpc.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What PlasmaLLM's blast_radius found after a turn (its `docs/blast-radius.md`): the places a
 * turn's changes may have broken, which PlasmaLLM's window shows as a card. The phone shows the
 * same card, in both views. It comes as `_plasmallm/blast` (protocol 24), or is read from the
 * message PlasmaLLM sends the agent about it ([fromMessage]), which is all an older PlasmaLLM
 * sends, and all a reopened chat has.
 */
data class BlastReport(
    val findings: List<BlastFinding>,
    /** What the report says after its findings: "(and 3 more: …)", "(rust-analyzer showed …)", "Changed: 6 files. …". */
    val notes: List<String> = emptyList(),
    /** Whether the agent was told ([TOLD]), or why not: [ME], [ONCE] or [KNOWN]. */
    val told: String = TOLD,
    /** PlasmaLLM's id for the card, so one sent twice shows once; null for one read from the message. */
    val id: String? = null,
    /** Read from the message to the agent, not sent as a card: PlasmaLLM may not take "Not a problem" for it. */
    val fromMessage: Boolean = false,
) {
    /** The list as PlasmaLLM writes it ("blast radius has found:", a line each, the notes), for copying. */
    val text: String get() = (listOf(HEADING) + findings.map { it.text } + notes).joinToString("\n")

    /** The card's heading: "blast radius found 2 things your changes may have broken". */
    val title: String
        get() = if (findings.size == 1) {
            "blast radius found 1 thing your changes may have broken"
        } else {
            "blast radius found ${findings.size} things your changes may have broken"
        }

    /** Under the heading: whether the agent heard of it, in PlasmaLLM's words. */
    val toldText: String
        get() = when (told) {
            ME -> "Only shown to you, as set in Plasma LLM's Settings → Tools."
            KNOWN -> "Not told to the agent: it heard of these before in this chat."
            ONCE -> "Not told to the agent: it already heard from blast radius since your last message."
            else -> "Plasma LLM told the agent, below."
        }

    companion object {
        const val TOLD = "told"
        const val ME = "me"
        const val ONCE = "once"
        const val KNOWN = "known"

        private const val HEADING = "blast radius has found:"

        /** How PlasmaLLM's message to the agent about it starts (its `src/agentblast.cpp`). */
        const val MESSAGE_PREFIX = "[From Plasma LLM] Plasma LLM checks what each of your turns changed (blast_radius)"

        /** The words PlasmaLLM puts after the list, to the agent. */
        private const val MESSAGE_END = "Check each one and fix"

        /** Whether [text] is that message. */
        fun isMessage(text: String): Boolean = text.startsWith(MESSAGE_PREFIX)

        /**
         * `_plasmallm/blast`'s params (protocol 24). Null without findings: the phone shows only
         * cards with something on them. The notes are the report's lines after its findings.
         */
        fun parse(params: JsonObject): BlastReport? {
            val findings = params.objects("findings").mapNotNull(BlastFinding::parse)
            if (findings.isEmpty()) return null
            val lines = params.str("text").orEmpty().lines()
            return BlastReport(
                findings = findings,
                notes = lines.drop(1 + findings.size).filter { it.isNotBlank() },
                told = params.str("told")?.ifEmpty { null } ?: TOLD,
                id = params.str("id")?.ifEmpty { null },
            )
        }

        // "src/main.rs > alpha > 12 - alpha() was removed from src/lib.rs; still called here (by name)":
        // the place, then the reason, then how it was checked in the last brackets.
        private val FINDING = Regex("""^- (.+?) > (.+?) > (\d+) - (.+) \(([^()]+)\)$""")

        /**
         * The report in PlasmaLLM's message to the agent, which lists the findings in the user's
         * format (`- file > name > line - reason (how)`), then its notes. Null if [text] isn't
         * that message, or has no finding this can read.
         */
        fun fromMessage(text: String): BlastReport? {
            if (!isMessage(text)) return null
            val body = text.substringBefore(MESSAGE_END).lines().map { it.trim() }
            val start = body.indexOfFirst { it.startsWith("blast radius has found") }
            if (start < 0) return null
            val findings = mutableListOf<BlastFinding>()
            val notes = mutableListOf<String>()
            for (line in body.drop(start + 1)) {
                val m = FINDING.matchEntire(line)
                when {
                    m != null -> {
                        val (rel, name, number, reason, how) = m.destructured
                        findings += BlastFinding(rel, number.toInt(), name, reason, how, BlastFinding.keyOf(rel, name, reason))
                    }
                    line.startsWith("(") || line.startsWith("Changed: ") -> notes += line
                }
            }
            if (findings.isEmpty()) return null
            return BlastReport(findings, notes, TOLD, fromMessage = true)
        }
    }
}

/**
 * One place blast_radius found: [rel] (the file, from the project folder) at [line], [name]
 * (the definition, or the import as written), why ([reason]) and how it was checked ([how]:
 * "by name", which may be wrong, or a language server's name). [key] is PlasmaLLM's for "Not a
 * problem", which is kept per project folder. [code]: the lines around it, for the phone,
 * which can't open the laptop's files.
 */
data class BlastFinding(
    val rel: String,
    val line: Int,
    val name: String,
    val reason: String,
    val how: String,
    val key: String,
    val notAProblem: Boolean = false,
    val code: BlastCode? = null,
) {
    /** "src/main.rs > alpha > 12" */
    val place: String get() = "$rel > $name > $line"

    /** The line as PlasmaLLM writes it. */
    val text: String get() = "$place - $reason ($how)"

    companion object {
        /** PlasmaLLM's key for a finding (its `Blast::Finding::key`): the file, the name and the reason, not the line. */
        fun keyOf(rel: String, name: String, reason: String): String = "$rel\n$name\n$reason"

        fun parse(o: JsonObject): BlastFinding? {
            val rel = o.str("rel")?.ifEmpty { null } ?: return null
            val name = o.str("name").orEmpty()
            val reason = o.str("reason").orEmpty()
            return BlastFinding(
                rel = rel,
                line = o.long("line")?.toInt() ?: 0,
                name = name,
                reason = reason,
                how = o.str("how")?.ifEmpty { null } ?: "by name",
                key = o.str("key")?.ifEmpty { null } ?: keyOf(rel, name, reason),
                notAProblem = o.bool("notAProblem") ?: false,
                code = o.obj("code")?.let(BlastCode::parse),
            )
        }
    }
}

/** A few lines of the file around a finding, [first] being the first one's number (from 1). */
data class BlastCode(val first: Int, val lines: List<String>) {
    companion object {
        /** At most this many lines, each cut to [MAX_CHARS], whatever PlasmaLLM sends. */
        private const val MAX_LINES = 9
        private const val MAX_CHARS = 300

        fun parse(o: JsonObject): BlastCode? {
            val lines = o.arr("lines")?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                ?.take(MAX_LINES)?.map { it.take(MAX_CHARS) }
            if (lines.isNullOrEmpty()) return null
            return BlastCode(o.long("first")?.toInt()?.coerceAtLeast(1) ?: 1, lines)
        }
    }
}

/** "Not a problem" for [key], or taken back, in [cwd] (`_plasmallm/blast_marked`, protocol 24). */
data class BlastMark(val sessionId: String, val cwd: String, val key: String, val notAProblem: Boolean)
