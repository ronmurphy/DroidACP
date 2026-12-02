package com.droidacp.core

import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.chat.AgentController
import com.droidacp.core.chat.AgentEvent
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.Profile
import com.droidacp.core.chat.ProfileKind
import com.droidacp.core.rpc.arr
import com.droidacp.core.rpc.obj
import com.droidacp.core.rpc.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A message while the agent works (companion protocol 23, and ACP's steering with Claude's
 * adapter reached directly): into the running turn, kept for its end, or sent as a prompt,
 * as the answer says; and such messages shown as sent while it worked.
 */
class SteeringTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hosts = CopyOnWriteArrayList<FakePlasmaLlm>()
    private val host: FakePlasmaLlm get() = hosts.last()

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        hosts.forEach { it.shutdownExecutor() }
    }

    private val plasmaProfile = Profile(name = "laptop", kind = ProfileKind.PlasmaLlm, url = "my-laptop", cwd = "")
    private val bridgeProfile = Profile(name = "claude", kind = ProfileKind.Bridge, url = "ws://my-laptop:8765", cwd = "/home/me/project")

    private fun controller(protocol: Int = PlasmaLlm.STEERING, configure: FakePlasmaLlm.() -> Unit = {}) =
        AgentController(scope, "test", waitingGraceMs = 300) { _, listener ->
            FakePlasmaLlm(listener).apply {
                this.protocol = protocol
                configure()
            }.also { hosts += it }
        }

    private suspend fun AgentController.waitFor(what: String, check: (ChatState) -> Boolean): ChatState =
        try {
            withTimeout(5_000) { state.first(check) }
        } catch (e: Exception) {
            throw AssertionError("Timed out waiting for $what; state: ${state.value}", e)
        }

    /** Our own turn, held open by the fake PlasmaLLM until it's answered. */
    private suspend fun AgentController.working(): ChatState {
        waitFor("the chat") { it.canChat && it.sessionId == "chat-a" }
        assertTrue(sendPrompt("look at the build"))
        host.waitForRequests("session/prompt", 1)
        return waitFor("our turn") { it.busy }
    }

    private fun ChatState.users() = items.filterIsInstance<ChatItem.User>()

    private fun promptText(params: JsonObject) = params.arr("prompt")?.joinToString("") { (it as JsonObject).str("text") ?: "" }

    private fun CoroutineScope.eventsOf(c: AgentController): List<AgentEvent> =
        CopyOnWriteArrayList<AgentEvent>().also { list -> launch(start = CoroutineStart.UNDISPATCHED) { c.events.collect { list += it } } }

    private fun turn(state: String, by: String? = null) = buildJsonObject {
        put("sessionId", "chat-a")
        put("state", state)
        if (by != null) put("by", by)
        if (state == "ended") put("stopReason", "end_turn")
    }

    private fun user(text: String, messageId: String, steered: Boolean = false) = buildJsonObject {
        put("sessionUpdate", "user_message_chunk")
        put("messageId", messageId)
        putJsonObject("content") { put("type", "text"); put("text", text) }
        if (steered) putJsonObject("_meta") { putJsonObject("plasmallm") { put("steered", true) } }
    }

    private fun agent(text: String, messageId: String) = buildJsonObject {
        put("sessionUpdate", "agent_message_chunk")
        put("messageId", messageId)
        putJsonObject("content") { put("type", "text"); put("text", text) }
    }

    @Test
    fun aMessageWhileItWorksGoesIntoTheTurn() = runBlocking {
        val c = controller { holdPrompts = true }
        c.connect(plasmaProfile)
        assertTrue(c.working().canSteer)

        assertTrue(c.sendPrompt("and the docs"), "Send works while the agent works")
        val sent = host.waitForRequests("_session/steering", 1).single()
        assertEquals("chat-a", sent.str("sessionId"))
        assertEquals("and the docs", promptText(sent))
        assertNull(sent["_meta"], "PlasmaLLM's own method, as ACP's, with nothing added")
        host.update("chat-a", agent("Checked them too.", "msg-2"))
        host.answerPrompt(buildJsonObject { put("stopReason", "end_turn") })

        val done = c.waitFor("the end of the turn") { !it.busy && it.items.size == 3 }
        val (first, second) = done.users()
        assertFalse(first.steered)
        assertTrue(second.steered && !second.waiting, "shown as sent while it worked")
        assertEquals("and the docs", second.text)
        assertEquals(1, host.requests.count { it.first == "session/prompt" }, "no second prompt")
    }

    @Test
    fun anOlderPlasmaLlmTakesNoMessageWhileItWorks() = runBlocking {
        val c = controller(protocol = PlasmaLlm.HISTORY) { holdPrompts = true }
        c.connect(plasmaProfile)
        val s = c.working()
        assertFalse(s.canSteer)
        assertFalse(c.sendPrompt("and the docs"))
        delay(100)
        assertTrue(host.requests.none { it.first == "_session/steering" })
        assertEquals(1, c.state.value.users().size)
    }

    @Test
    fun aMessageThatWaitsIsReplacedByThePromptItGoesAs() = runBlocking {
        val c = controller {
            holdPrompts = true
            steerOutcome = "waiting"
        }
        c.connect(plasmaProfile)
        c.working()
        assertTrue(c.sendPrompt("and the docs"))
        val waiting = c.waitFor("the message waiting") { it.users().lastOrNull()?.waiting == true }
        assertFalse(waiting.users().last().steered, "it didn't go into the turn")

        // The turn ends, and PlasmaLLM sends the kept message as a prompt, to every device, the
        // sender too; its "ended" before our prompt's answer, which comes last here.
        host.notify(PlasmaLlm.TURN, turn("ended"))
        host.notify(PlasmaLlm.TURN, turn("started", by = "user"))
        host.update("chat-a", user("and the docs", "plasmallm-9"))
        host.answerPrompt(buildJsonObject { put("stopReason", "end_turn") })
        val next = c.waitFor("the kept message's turn") { s -> s.busy && s.remoteTurn && s.users().any { it.messageId == "plasmallm-9" } }
        assertEquals(listOf("look at the build", "and the docs"), next.users().map { it.text }, "the prompt replaced the waiting bubble")
        assertTrue(next.users().none { it.waiting || it.steered })
        assertTrue(next.turnSentHere, "this screen's message, not \"sent from another screen\"")

        host.update("chat-a", agent("The docs are fine.", "msg-3"))
        host.notify(PlasmaLlm.TURN, turn("ended"))
        val done = c.waitFor("its end") { !it.busy && it.items.size == 3 }
        assertEquals(2, done.users().size)
        assertTrue(done.items.none { it is ChatItem.Note }, "nothing went wrong: ${done.items}")
    }

    @Test
    fun aKeptMessagesTurnIsThisScreensAfterLeavingAndComingBack() = runBlocking {
        val c = controller {
            holdPrompts = true
            steerOutcome = "waiting"
        }
        c.connect(plasmaProfile)
        c.working()
        assertTrue(c.sendPrompt("and the docs"))
        c.waitFor("the message waiting") { it.users().lastOrNull()?.waiting == true }

        // This screen leaves the chat mid-turn: our prompt is answered, the turn goes on in its tab.
        host.answerPrompt(buildJsonObject {
            put("stopReason", "cancelled")
            putJsonObject("_meta") { putJsonObject("plasmallm") { put("stillRunning", true) } }
        })
        c.waitFor("our prompt answered") { !it.busy }
        // Back in the chat: joining brings the running turn's start again. Still our own prompt's
        // turn, and not yet the kept message's.
        host.notify(PlasmaLlm.TURN, turn("started", by = "user"))
        val back = c.waitFor("the turn joined") { it.busy && it.remoteTurn }
        assertTrue(back.turnSentHere, "our own turn, left running")
        host.notify(PlasmaLlm.TURN, turn("ended"))
        c.waitFor("its end") { !it.busy }

        // Then the kept message goes, as the next turn.
        host.notify(PlasmaLlm.TURN, turn("started", by = "user"))
        host.update("chat-a", user("and the docs", "plasmallm-9"))
        val kept = c.waitFor("the kept message's turn") { s -> s.busy && s.users().any { it.messageId == "plasmallm-9" } }
        assertTrue(kept.turnSentHere, "this screen's message, not \"sent from another screen\"")
        host.notify(PlasmaLlm.TURN, turn("ended"))
        c.waitFor("its end") { !it.busy }

        // And one from the computer after it is another screen's.
        host.notify(PlasmaLlm.TURN, turn("started", by = "user"))
        assertFalse(c.waitFor("the computer's turn") { it.busy && it.remoteTurn }.turnSentHere)
    }

    @Test
    fun aWaitingMessageTakenOffOnTheComputerGoesBackToTheBox() = runBlocking {
        val c = controller {
            holdPrompts = true
            steerOutcome = "waiting"
        }
        val events = scope.eventsOf(c)
        c.connect(plasmaProfile)
        c.working()
        assertTrue(c.sendPrompt("and the docs"))
        c.waitFor("the message waiting") { it.users().lastOrNull()?.waiting == true }

        // Dropped on the computer: the turn ends, and no prompt follows.
        host.notify(PlasmaLlm.TURN, turn("ended"))
        host.answerPrompt(buildJsonObject { put("stopReason", "end_turn") })
        val after = c.waitFor("the waiting message gone") { s -> !s.busy && s.users().none { it.waiting } && s.items.any { it is ChatItem.Note } }
        assertEquals(listOf("look at the build"), after.users().map { it.text })
        val note = after.items.filterIsInstance<ChatItem.Note>().single()
        assertTrue("wasn't sent" in note.text && "taken off on the computer" in note.text, note.text)
        withTimeout(2_000) { while (events.none { it is AgentEvent.PromptFailed }) delay(10) }
        assertEquals("and the docs", events.filterIsInstance<AgentEvent.PromptFailed>().single().unsent, "back in the message box")

        // Forgotten: the next turn from the computer is another screen's.
        host.notify(PlasmaLlm.TURN, turn("started", by = "user"))
        val next = c.waitFor("the computer's turn") { it.busy && it.remoteTurn }
        assertFalse(next.turnSentHere)
    }

    @Test
    fun aMessageAsTheTurnEndsStartsTheNext() = runBlocking {
        val c = controller {
            holdPrompts = true
            steerOutcome = "started"
        }
        c.connect(plasmaProfile)
        c.working()
        // The turn ended on the way: PlasmaLLM sends the message as a new turn's prompt.
        host.afterSteer = {
            host.answerPrompt(buildJsonObject { put("stopReason", "end_turn") })
            host.notify(PlasmaLlm.TURN, turn("ended"))
            host.notify(PlasmaLlm.TURN, turn("started", by = "user"))
        }
        assertTrue(c.sendPrompt("and the docs"))
        val next = c.waitFor("the new turn") { s -> s.busy && s.remoteTurn && s.users().lastOrNull()?.steered == false }
        assertEquals(listOf("look at the build", "and the docs"), next.users().map { it.text })

        host.update("chat-a", agent("The docs are fine.", "msg-3"))
        host.notify(PlasmaLlm.TURN, turn("ended"))
        val done = c.waitFor("its end") { !it.busy && it.items.size == 3 }
        assertTrue(done.users().none { it.steered || it.waiting })
        assertEquals(1, host.requests.count { it.first == "session/prompt" }, "PlasmaLLM sent it; no prompt from here")
    }

    @Test
    fun withNoTurnRunningItGoesAsAnOrdinaryMessage() = runBlocking {
        val c = controller { steerOutcome = "promptRequired" }
        c.connect(plasmaProfile)
        c.waitFor("the chat") { it.canChat && it.sessionId == "chat-a" }
        // A turn from the computer, whose end is late here.
        host.notify(PlasmaLlm.TURN, turn("started", by = "user"))
        c.waitFor("the computer's turn") { it.busy && it.remoteTurn }
        host.afterSteer = { host.notify(PlasmaLlm.TURN, turn("ended")) }

        assertTrue(c.sendPrompt("and the docs"))
        val prompt = host.waitForRequests("session/prompt", 1).single()
        assertEquals("and the docs", promptText(prompt))
        val done = c.waitFor("its turn's end") { s -> !s.busy && s.users().size == 1 }
        val message = done.users().single()
        assertEquals("and the docs", message.text)
        assertFalse(message.steered || message.waiting)
    }

    @Test
    fun anErrorPutsTheMessageBackInTheBox() = runBlocking {
        val c = controller {
            holdPrompts = true
            steerError = RpcError(-32602, "Plasma LLM has another chat open now", buildJsonObject { putJsonObject("plasmallm") { put("reason", "not_open_chat"); put("sessionId", "chat-b") } })
        }
        val events = scope.eventsOf(c)
        c.connect(plasmaProfile)
        c.working()
        assertTrue(c.sendPrompt("and the docs"))
        val after = c.waitFor("the note") { s -> s.items.any { it is ChatItem.Note } }
        assertEquals(listOf("look at the build"), after.users().map { it.text })
        assertTrue("wasn't sent" in after.items.filterIsInstance<ChatItem.Note>().single().text)
        withTimeout(2_000) { while (events.none { it is AgentEvent.PromptFailed }) delay(10) }
        assertEquals("and the docs", events.filterIsInstance<AgentEvent.PromptFailed>().single().unsent)
    }

    @Test
    fun messagesSentWhileItWorkedShowLiveAndInTheHistory() = runBlocking {
        val c = controller {
            history["chat-a"] = listOf(user("fix the build", "plasmallm-1"), agent("Looking.", "msg-1"), user("and the docs", "plasmallm-2", steered = true))
        }
        c.connect(plasmaProfile)
        val opened = c.waitFor("the chat") { it.canChat && it.sessionId == "chat-a" && it.users().size == 2 }
        assertEquals(listOf(false, true), opened.users().map { it.steered }, "marked in the history")

        // Live, from the computer or another device, during a turn from there.
        host.notify(PlasmaLlm.TURN, turn("started", by = "user"))
        host.update("chat-a", user("now the tests", "plasmallm-3"))
        host.update("chat-a", agent("On it.", "msg-2"))
        host.update("chat-a", user("and lint", "plasmallm-4", steered = true))
        val live = c.waitFor("the message sent while it worked") { it.users().size == 4 }
        assertEquals(listOf(false, true, false, true), live.users().map { it.steered })
    }

    @Test
    fun aStopTypedWhileItWorksHaltsAsTheButtonDoes() = runBlocking {
        val c = controller { holdPrompts = true }
        c.connect(plasmaProfile)
        val s = c.working()
        assertTrue(s.canHalt && s.canSteer)
        assertTrue(c.sendPrompt("🛑 leave the tablet alone"))
        c.waitFor("halting") { it.halting }
        host.waitForRequests("session/cancel", 1)
        host.answerPrompt(buildJsonObject { put("stopReason", "cancelled") })
        // Then the user's own words go, as the next message.
        val next = host.waitForRequests("session/prompt", 2).last()
        assertEquals("🛑 leave the tablet alone", promptText(next))
        assertTrue(host.requests.none { it.first == "_session/steering" }, "not into the turn: the turn stopped")
    }

    // --- Claude's adapter, reached directly ---

    @Test
    fun claudesAdapterTakesAMessageIntoItsTurnDirectly() = runBlocking {
        val c = controller {
            isPlasma = false
            steeringSupported = true
            holdPrompts = true
        }
        c.connect(bridgeProfile)
        c.waitFor("the session") { it.canChat }
        val sessionId = c.state.value.sessionId!!
        assertTrue(c.sendPrompt("look at the build"))
        host.waitForRequests("session/prompt", 1)
        assertTrue(c.waitFor("its turn") { it.busy }.canSteer)

        assertTrue(c.sendPrompt("and the docs"))
        val sent = host.waitForRequests("_session/steering", 1).single()
        assertEquals(sessionId, sent.str("sessionId"))
        assertEquals("and the docs", promptText(sent))
        assertEquals("promptRequired", sent.obj("_meta")?.obj("steering")?.str("idleBehavior"), "it never starts a turn of its own")
        host.answerPrompt(buildJsonObject { put("stopReason", "end_turn") })
        val done = c.waitFor("the end of the turn") { !it.busy }
        assertEquals(listOf(false, true), done.users().map { it.steered })
    }

    @Test
    fun anAgentWithoutSteeringWaitsAsBefore() = runBlocking {
        val c = controller {
            isPlasma = false
            holdPrompts = true
        }
        c.connect(bridgeProfile)
        c.waitFor("the session") { it.canChat }
        assertTrue(c.sendPrompt("look at the build"))
        host.waitForRequests("session/prompt", 1)
        assertFalse(c.waitFor("its turn") { it.busy }.canSteer)
        assertFalse(c.sendPrompt("and the docs"))
    }
}
