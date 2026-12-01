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

/** PlasmaLLM's warnings to the agent (its item 45), folded to a line as its window folds them. */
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
        // Should the wording change, the line still says what it is.
        assertEquals("Plasma LLM told the agent about its usage", PlasmaNote.title("[From Plasma LLM] This chat's context is nearly full."))
    }

    @Test
    fun evenInPieces() {
        val first = steered(plasma, context.take(25))
        assertNull((first.items.single() as ChatItem.User).plasmaNote)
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
}
