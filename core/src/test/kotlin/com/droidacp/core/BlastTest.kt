package com.droidacp.core

import com.droidacp.core.acp.BlastFinding
import com.droidacp.core.acp.BlastReport
import com.droidacp.core.acp.ContentBlock
import com.droidacp.core.acp.PlasmaChat
import com.droidacp.core.acp.PlasmaEvent
import com.droidacp.core.acp.PlasmaHello
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.acp.SessionUpdate
import com.droidacp.core.chat.ChatDigest
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.ChatView
import com.droidacp.core.chat.Transcript
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** blast_radius's card on the phone (PlasmaLLM's docs/blast-radius.md), read from its message or sent as one. */
class BlastTest {
    // As PlasmaLLM's agentblast.cpp writes it (asMarkdown): the list, its notes, then the words to the agent.
    private val message = """
        [From Plasma LLM] Plasma LLM checks what each of your turns changed (blast_radius), and found what your last turn may have broken. Sent automatically: not the user's message or approval.

        blast radius has found:

        - src/main.rs > alpha > 12 - alpha() was removed from src/lib.rs; still called here (rust-analyzer)
        - src/view.cpp > load > 40 - load() takes 2 arguments now; given 1 (by name)
        - src/app.js > ./old > 3 - imports ./old.js, which was deleted (by name)

        (and 2 more: update_vision 2)

        Changed: 6 files. The most used of them: src/lsp/server.h (used by 9 files).

        Check each one and fix what's really broken; tell the user about any that's a false alarm. "By name" means it was found by matching names, so it may be wrong. You won't hear of these again in this chat, and the blast_radius tool checks again.
    """.trimIndent()

    private val plasma = ChatState(sessionId = "chat-a", plasmaLlm = PlasmaHello(23, null, PlasmaChat("chat-a", "/home/me/p", "", false)))

    @Test
    fun theMessageToTheAgentHasTheCard() {
        val report = BlastReport.fromMessage(message)!!
        assertEquals(
            listOf("src/main.rs > alpha > 12", "src/view.cpp > load > 40", "src/app.js > ./old > 3"),
            report.findings.map { it.place },
        )
        val first = report.findings[0]
        assertEquals("alpha() was removed from src/lib.rs; still called here", first.reason)
        assertEquals("rust-analyzer", first.how)
        assertEquals("src/main.rs\nalpha\nalpha() was removed from src/lib.rs; still called here", first.key, "PlasmaLLM's Finding::key")
        assertEquals(listOf("(and 2 more: update_vision 2)", "Changed: 6 files. The most used of them: src/lsp/server.h (used by 9 files)."), report.notes)
        assertEquals("blast radius found 3 things your changes may have broken", report.title)
        assertEquals(BlastReport.TOLD, report.told)
        assertTrue(report.fromMessage)
        // Copied, it's the list as PlasmaLLM's card copies it.
        assertEquals(
            "blast radius has found:\n" +
                "src/main.rs > alpha > 12 - alpha() was removed from src/lib.rs; still called here (rust-analyzer)\n" +
                "src/view.cpp > load > 40 - load() takes 2 arguments now; given 1 (by name)\n" +
                "src/app.js > ./old > 3 - imports ./old.js, which was deleted (by name)\n" +
                "(and 2 more: update_vision 2)\n" +
                "Changed: 6 files. The most used of them: src/lsp/server.h (used by 9 files).",
            report.text,
        )
    }

    @Test
    fun otherMessagesHaveNone() {
        assertNull(BlastReport.fromMessage("hello"))
        assertNull(BlastReport.fromMessage("Please look at [From Plasma LLM] Plasma LLM checks what each of your turns changed (blast_radius)"))
        assertNull(BlastReport.fromMessage(BlastReport.MESSAGE_PREFIX + ", and found what… \n\nblast radius has found:\n\nsomething else"), "no finding it can read")
        // A finding in a later wording it can't read is left out; one it can read still shows.
        val odd = BlastReport.fromMessage(message.replace("- src/view.cpp > load > 40", "* src/view.cpp at 40"))!!
        assertEquals(2, odd.findings.size)
    }

    @Test
    fun aCardSentByPlasmaLlm() {
        val params = Json.parseToJsonElement(
            """{"sessionId":"chat-a","id":"plasmallm-blast-1","told":"me",
               "text":"blast radius has found:\nsrc/a.py > load > 3 - load() was removed from src/b.py; still called here (by name)\nChanged: 1 file.",
               "findings":[{"rel":"src/a.py","line":3,"name":"load","reason":"load() was removed from src/b.py; still called here","how":"by name",
                 "key":"src/a.py\nload\nload() was removed from src/b.py; still called here","notAProblem":false,
                 "code":{"first":1,"lines":["import b","","b.load()"]}}]}""",
        ).jsonObject
        val event = PlasmaEvent.parse(PlasmaLlm.BLAST_METHOD, params) as PlasmaEvent.Blast
        assertEquals("chat-a", event.sessionId)
        assertFalse(event.earlier)
        val report = event.report
        assertEquals("plasmallm-blast-1", report.id)
        assertEquals(BlastReport.ME, report.told)
        assertEquals("Only shown to you, as set in Plasma LLM's Settings → Tools.", report.toldText)
        assertEquals(listOf("Changed: 1 file."), report.notes)
        assertEquals("blast radius found 1 thing your changes may have broken", report.title)
        val finding = report.findings.single()
        assertEquals(3, finding.line)
        assertEquals(listOf("import b", "", "b.load()"), finding.code?.lines)
        assertEquals(1, finding.code?.first)
        assertFalse(report.fromMessage)

        // From an earlier page of the history: marked in the params' _meta (PlasmaLLM's doc, version 24).
        val page = buildJsonObject {
            params.forEach { (k, v) -> put(k, v) }
            put("_meta", buildJsonObject { put("plasmallm", buildJsonObject { put("earlier", true) }) })
        }
        assertTrue((PlasmaEvent.parse(PlasmaLlm.BLAST_METHOD, page) as PlasmaEvent.Blast).earlier)

        // Nothing found, no card; a mark without a key, nothing.
        assertNull(PlasmaEvent.parse(PlasmaLlm.BLAST_METHOD, Json.parseToJsonElement("""{"sessionId":"chat-a","text":"No issues found for blast radius","findings":[]}""").jsonObject))
        assertNull(PlasmaEvent.parse(PlasmaLlm.BLAST_MARKED, Json.parseToJsonElement("""{"sessionId":"chat-a","notAProblem":true}""").jsonObject))
        val mark = PlasmaEvent.parse(PlasmaLlm.BLAST_MARKED, Json.parseToJsonElement("""{"sessionId":"chat-a","cwd":"/p","key":"k","notAProblem":false}""").jsonObject) as PlasmaEvent.BlastMarked
        assertEquals("k", mark.mark.key)
        assertFalse(mark.mark.notAProblem)
    }

    @Test
    fun theMessageIsMarkedEvenInPieces() {
        val whole = Transcript.apply(plasma, SessionUpdate.UserMessageChunk(ContentBlock.Text(message), "plasmallm-1"))
        assertTrue((whole.items.single() as ChatItem.User).blastTold)
        val first = Transcript.apply(plasma, SessionUpdate.UserMessageChunk(ContentBlock.Text(message.take(30)), "plasmallm-1"))
        assertFalse((first.items.single() as ChatItem.User).blastTold)
        val both = Transcript.apply(first, SessionUpdate.UserMessageChunk(ContentBlock.Text(message.drop(30)), "plasmallm-1"))
        assertTrue((both.items.single() as ChatItem.User).blastTold)
        // Not from PlasmaLLM, it's the user's own words.
        val direct = Transcript.apply(ChatState(sessionId = "s"), SessionUpdate.UserMessageChunk(ContentBlock.Text(message), "m"))
        assertFalse((direct.items.single() as ChatItem.User).blastTold)
    }

    @Test
    fun theCardShowsInBothViewsOnce() {
        val told = Transcript.apply(plasma, SessionUpdate.UserMessageChunk(ContentBlock.Text(message), "plasmallm-1"))
        val user = told.items.single()
        for (developer in listOf(true, false)) assertEquals(listOf(user), ChatView.shown(told, developer))
        // Only the message (protocol 23, or a reopened chat): its card comes from its list.
        assertEquals(setOf(user.key), ChatView.toldCards(told.items).keys)

        // A card PlasmaLLM sent first (24) with the same findings: the message only folds under it.
        val report = BlastReport.fromMessage(message)!!.copy(id = "b-1", fromMessage = false)
        val carded = Transcript.addBlast(plasma, report).let { Transcript.apply(it, SessionUpdate.UserMessageChunk(ContentBlock.Text(message), "plasmallm-2")) }
        for (developer in listOf(true, false)) assertEquals(2, ChatView.shown(carded, developer).size, "the card and the message")
        assertTrue(ChatView.toldCards(carded.items).isEmpty())
        assertEquals(carded, Transcript.addBlast(carded, report), "the same card twice is one")

        // A card of other findings, before: the message still has its own.
        val other = BlastReport(listOf(BlastFinding("x.py", 1, "f", "gone", "by name", BlastFinding.keyOf("x.py", "f", "gone"))), id = "b-0")
        val older = Transcript.addBlast(plasma, other).let { Transcript.apply(it, SessionUpdate.UserMessageChunk(ContentBlock.Text(message), "plasmallm-3")) }
        assertEquals(1, ChatView.toldCards(older.items).size)

        // The widget's lines: the card, and the message folded.
        val rows = ChatDigest.rows(carded.items).map { it.text }
        assertEquals(listOf(report.title, ChatDigest.BLAST_TOLD), rows)
    }
}
