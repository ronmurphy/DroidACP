package com.droidacp.core

import com.droidacp.core.acp.ContentBlock
import com.droidacp.core.acp.PlasmaChat
import com.droidacp.core.acp.PlasmaHello
import com.droidacp.core.acp.PlasmaNote
import com.droidacp.core.acp.SessionUpdate
import com.droidacp.core.chat.ChatDigest
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.ChatView
import com.droidacp.core.chat.Transcript
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * PlasmaLLM's own messages to the agent, with its badge as its window shows them: its warnings
 * (its item 45) and the code map's answer (its item 56) folded to a line, a wake-up whole.
 */
class PlasmaNoteTest {
    // As PlasmaLLM's agentusage.cpp writes them, steered into the agent's turn.
    private val context = "[From Plasma LLM] This chat's context is at about 199k tokens, 80% of the way to 250k, where Plasma LLM " +
        "compacts it after a turn (the user's setting). Write down where you are now (what's done, what's next, e.g. in the " +
        "to-do list or a notes file), so nothing is lost when it's compacted; context_check tells you more. Sent automatically: " +
        "not the user's message or approval."
    private val plan = "[From Plasma LLM] The Claude plan's 5-hour session is at 81%, past 80%: finish the step you're on and " +
        "save where you are. Sent automatically: not the user's message or approval."

    private val plasma = ChatState(sessionId = "chat-a", plasmaLlm = PlasmaHello(24, null, PlasmaChat("chat-a", "/home/me/p", "", false)))

    private fun steered(state: ChatState, text: String, id: String = "plasmallm-steer-1") =
        Transcript.apply(state, SessionUpdate.UserMessageChunk(ContentBlock.Text(text), id, steered = true))

    @Test
    fun theWarningsAreKnownByHowTheyStart() {
        assertEquals(PlasmaNote.CONTEXT, PlasmaNote.of(context))
        assertEquals(PlasmaNote.PLAN, PlasmaNote.of(plan))
        assertNull(PlasmaNote.of("This chat's context is at about 199k tokens"), "the user's own words")
        assertNull(PlasmaNote.of("[From Plasma LLM] Plasma LLM checks what each of your turns changed (blast_radius)"), "blast_radius's has its own")
    }

    @Test
    fun aWarningFoldsInBothViewsAndOnTheWidget() {
        val state = steered(steered(plasma, context), plan, "plasmallm-steer-2")
        val (first, second) = state.items.map { it as ChatItem.User }
        assertEquals(PlasmaNote.CONTEXT, first.plasmaNote)
        assertEquals(PlasmaNote.PLAN, second.plasmaNote)
        for (developer in listOf(true, false)) assertEquals(state.items, ChatView.shown(state, developer))
        assertEquals(
            listOf(
                ChatDigest.Row(ChatDigest.Kind.Note, "Plasma LLM told the agent: this chat is 80% full"),
                ChatDigest.Row(ChatDigest.Kind.Note, "Plasma LLM told the agent: the plan's 5-hour session is at 81%"),
            ),
            ChatDigest.rows(state.items),
        )
    }

    @Test
    fun itsLineSaysTheNumbers() {
        // PlasmaLLM's choice D (2026-12-01): the facts, the chat's first, as its window shows them.
        assertEquals("Plasma LLM told the agent: this chat is 80% full", PlasmaNote.title(context))
        assertEquals("Plasma LLM told the agent: the plan's 5-hour session is at 81%", PlasmaNote.title(plan))
        // Both due at once: one message, the context's part first, the plan's after it.
        val both = context + " The Claude plan's week is at 85%, past 80%: finish the step you're on and save where you are."
        assertEquals(PlasmaNote.CONTEXT, PlasmaNote.of(both))
        assertEquals("Plasma LLM told the agent: this chat is 80% full · the plan's week is at 85%", PlasmaNote.title(both))
        val twoWindows = plan + " The Claude plan's week is at 90%, past 80%."
        assertEquals("Plasma LLM told the agent: the plan's 5-hour session is at 81% · the plan's week is at 90%", PlasmaNote.title(twoWindows))
        // Should the numbers' wording change, the line still says what it is.
        assertEquals("Plasma LLM told the agent about its usage", PlasmaNote.title("[From Plasma LLM] This chat's context is at about a lot of tokens."))
        // Should its start change, it's still the app's, shown whole.
        assertEquals("This chat's context is nearly full.", PlasmaNote.title("[From Plasma LLM] This chat's context is nearly full."))
    }

    // As PlasmaLLM's agentusage.cpp writes it (from 2026-12-28), when Linux stopped a program the agent started.
    private val memory = "Linux stopped a program started from this chat because memory ran out (exit code 137, \"Killed\"). You and " +
        "everything you start may use 12 GB together, and all agents 21 GB, so one mistake can't take down the computer and the " +
        "other tabs. Find out why it needed that much before you run it again: a size read wrongly, say, or too many programs at once."

    @Test
    fun aProgramStoppedForItsMemoryFoldsToo() {
        val alone = "[From Plasma LLM] $memory"
        assertEquals(PlasmaNote.MEMORY, PlasmaNote.of(alone))
        assertTrue(PlasmaNote.MEMORY.folded)
        assertEquals("Plasma LLM told the agent: a program ran out of memory and was stopped", PlasmaNote.title(alone))
        assertEquals(memory, PlasmaNote.MEMORY.body(alone))
        // Due with a warning, it's one message with the memory part last.
        val withContext = "$context $memory"
        assertEquals(PlasmaNote.CONTEXT, PlasmaNote.of(withContext))
        assertEquals("Plasma LLM told the agent: this chat is 80% full · a program ran out of memory and was stopped", PlasmaNote.title(withContext))
        val withPlan = "$plan $memory"
        assertEquals(PlasmaNote.PLAN, PlasmaNote.of(withPlan))
        assertEquals("Plasma LLM told the agent: the plan's 5-hour session is at 81% · a program ran out of memory and was stopped", PlasmaNote.title(withPlan))
        // Steered into the turn, it's the app's line, not the user's bubble.
        val state = steered(plasma, alone)
        assertEquals(PlasmaNote.MEMORY, (state.items.single() as ChatItem.User).plasmaNote)
        assertEquals(listOf(ChatDigest.Row(ChatDigest.Kind.Note, "Plasma LLM told the agent: a program ran out of memory and was stopped")), ChatDigest.rows(state.items))
    }

    @Test
    fun evenInPieces() {
        val start = steered(plasma, context.take(10))
        assertNull((start.items.single() as ChatItem.User).plasmaNote, "not yet known")
        // "[From Plasma LLM] " alone: one of its messages, a warning once it says so.
        val first = steered(start, context.drop(10).take(15))
        assertEquals(PlasmaNote.OTHER, (first.items.single() as ChatItem.User).plasmaNote)
        val both = steered(first, context.drop(25))
        val user = both.items.single() as ChatItem.User
        assertEquals(PlasmaNote.CONTEXT, user.plasmaNote)
        assertEquals(context, user.text)
        assertTrue(user.steered)
    }

    @Test
    fun notWithoutPlasmaLlm() {
        // Straight to an agent, it's whoever typed it.
        val direct = Transcript.apply(ChatState(sessionId = "s"), SessionUpdate.UserMessageChunk(ContentBlock.Text(context), "m"))
        assertNull((direct.items.single() as ChatItem.User).plasmaNote)
        // A message of the user's through PlasmaLLM stays theirs.
        val own = steered(plasma, "Please check the context")
        assertNull((own.items.single() as ChatItem.User).plasmaNote)
        assertFalse((own.items.single() as ChatItem.User).blastTold)
    }

    // As PlasmaLLM's agentsearchanswer.cpp writes it, steered into the turn.
    private fun searchAnswer(name: String, answer: String) =
        "[From Plasma LLM] You searched for $name again, so here is the code map's answer: $answer\n" +
            "Sent automatically: not the user's message or approval."

    @Test
    fun itsOtherMessagesAreKnownToo() {
        val answer = searchAnswer("save_store", "`save_store` (def) is defined at store.py:1-2 and used 3 times in 2 files: app.py, cli.py (by name).")
        assertEquals(PlasmaNote.SEARCH, PlasmaNote.of(answer))
        assertEquals(PlasmaNote.TOUR, PlasmaNote.of("[Welcome to Plasma LLM] This message was sent automatically, once, because you're new."))
        assertEquals(PlasmaNote.WAKE, PlasmaNote.of("Plasma LLM woke you, as you asked with wake_me (this message was sent automatically): 3 minutes passed."))
        assertEquals(PlasmaNote.RESTART, PlasmaNote.of("Plasma LLM restarted, as you asked with restart_app."))
        assertEquals(PlasmaNote.OTHER, PlasmaNote.of("[From Plasma LLM] Plasma LLM restarts at 3:00 for its update."))
        assertNull(PlasmaNote.of("Plasma LLM is great"), "the user's own words")
        for (note in PlasmaNote.entries) assertEquals(note in listOf(PlasmaNote.WAKE, PlasmaNote.RESTART, PlasmaNote.OTHER), !note.folded)
    }

    @Test
    fun theCodeMapsAnswerFoldsToItsFacts() {
        // As PlasmaLLM's window folds it (searchFacts in its utils.js).
        fun line(answer: String) = PlasmaNote.SEARCH.line(searchAnswer("x", answer))
        assertEquals(
            "code_map's answer: save_store · store.py:1 · 3 uses in 2 files",
            line("`save_store` (def) is defined at store.py:1-2 and used 3 times in 2 files: app.py, cli.py (by name)."),
        )
        assertEquals(
            "code_map's answer: saveStore · mock_agent.py:96 · 1 use in 1 file",
            line("`saveStore` (def) is defined at tests/mock_agent.py:96-120 and used 1 time in 1 file: a.py."),
        )
        assertEquals(
            "code_map's answer: briefAboutName · defined 2 times · 10 uses in 3 files",
            line("`briefAboutName` (fn) is defined 2 times: src/a.cpp:10-20, src/b.h:5 and used 10 times in 3 files: a.cpp, b.cpp, c.cpp."),
        )
        assertEquals("code_map's answer: hook · x.py:3 · named in 2 files", line("`hook` (def) is defined at x.py:3-4; never called but named in 2 files: a.py, b.py."))
        assertEquals("code_map's answer: lonely · x.py:3 · no other uses", line("`lonely` (def) is defined at x.py:3-4 and used nowhere else."))
        // Should the wording change, the line still says what it is.
        assertEquals("gave the agent the code map's answer", line("something else"))
    }

    @Test
    fun theBadgedLinesAndTheirWords() {
        val answer = searchAnswer("save_store", "`save_store` (def) is defined at store.py:1-2 and used 3 times in 2 files: app.py, cli.py (by name).")
        assertEquals("told the agent: this chat is 80% full", PlasmaNote.CONTEXT.line(context))
        assertEquals("gave the agent a short tour", PlasmaNote.TOUR.line("[Welcome to Plasma LLM] Hello."))
        assertNull(PlasmaNote.WAKE.line("Plasma LLM woke you, as you asked with wake_me: 3 minutes passed."), "shown whole")
        // Opened, its words without its start.
        assertTrue(PlasmaNote.SEARCH.body(answer).startsWith("You searched for save_store again"))
        assertEquals("Hello.", PlasmaNote.TOUR.body("[Welcome to Plasma LLM] Hello."))
        val wake = "Plasma LLM woke you, as you asked with wake_me (this message was sent automatically): 3 minutes passed."
        assertEquals(wake, PlasmaNote.WAKE.body(wake))
    }

    @Test
    fun aWakeUpIsNeverTheUsers() {
        // A new prompt of the app's, as the phone hears prompts typed on the computer.
        val wake = "Plasma LLM woke you, as you asked with wake_me (this message was sent automatically): 3 minutes passed."
        val answer = searchAnswer("save_store", "`save_store` (def) is defined at store.py:1-2 and used 3 times in 2 files: app.py, cli.py (by name).")
        val woke = Transcript.apply(plasma, SessionUpdate.UserMessageChunk(ContentBlock.Text(wake), "plasmallm-1"))
        val state = steered(woke, answer, "plasmallm-steer-3")
        val (first, second) = state.items.map { it as ChatItem.User }
        assertEquals(PlasmaNote.WAKE, first.plasmaNote)
        assertEquals(PlasmaNote.SEARCH, second.plasmaNote)
        assertEquals(
            listOf(
                ChatDigest.Row(ChatDigest.Kind.Note, wake),
                ChatDigest.Row(ChatDigest.Kind.Note, "Plasma LLM gave the agent code_map's answer: save_store · store.py:1 · 3 uses in 2 files"),
            ),
            ChatDigest.rows(state.items),
        )
    }
}
