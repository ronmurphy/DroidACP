package com.droidacp.core

import com.droidacp.core.acp.PlasmaChat
import com.droidacp.core.acp.PlasmaEvent
import com.droidacp.core.acp.PlasmaHello
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.acp.PlasmaTab
import com.droidacp.core.acp.SessionSetup
import com.droidacp.core.chat.AgentController
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.ConnectionStatus
import com.droidacp.core.chat.Profile
import com.droidacp.core.chat.ProfileKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.droidacp.core.rpc.str
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Each device follows its own PlasmaLLM tab (protocol 25, PlasmaLLM's docs/device-own-tab.md):
 * the laptop's front tab and the phone's chat no longer move each other.
 */
class OwnTabTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    // The laptop shows alpha (in front, working); this phone follows beta, a Codex tab.
    private val stateParams = json(
        """{"sessionId": "b-chat", "cwd": "/home/me/beta", "title": "Fix the build", "busy": false, "tabId": "t-b",
           "tabs": [{"tabId": "t-a", "sessionId": "a-chat", "cwd": "/home/me/alpha", "front": true, "busy": true, "devices": 0, "agentId": "claude"},
                    {"tabId": "t-b", "sessionId": "b-chat", "cwd": "/home/me/beta", "front": false, "busy": false, "devices": 1, "agentId": "codex-acp"},
                    {"tabId": "t-c", "sessionId": "c-chat", "cwd": "/home/me/gamma", "front": false, "busy": false, "devices": 0, "agentId": "claude"}]}""",
    )

    private fun state(protocol: Int): ChatState {
        val event = PlasmaEvent.parse(PlasmaLlm.STATE, stateParams) as PlasmaEvent.State
        return ChatState(
            status = ConnectionStatus.Connected,
            sessionId = "b-chat",
            plasmaLlm = PlasmaHello(protocol, null, event.chat, true, event.tabs),
        )
    }

    @Test
    fun theStateNamesThisDevicesTab() {
        val event = PlasmaEvent.parse(PlasmaLlm.STATE, stateParams) as PlasmaEvent.State
        assertEquals("t-b", event.chat.tabId)
        assertEquals(listOf(0, 1, 0), event.tabs!!.map { it.devices })
        // Before 25 neither is said.
        assertNull(PlasmaChat.parse(json("""{"sessionId": "a"}""")).tabId)
        assertNull(PlasmaTab.parseAll(json("""{"tabs": [{"sessionId": "a"}]}"""))!!.single().devices)
    }

    @Test
    fun turnsSayTheirTabAndPeoplesMessagesCome() {
        val turn = PlasmaEvent.parse(PlasmaLlm.TURN, json("""{"sessionId": "a-chat", "state": "started", "by": "user", "tabId": "t-a"}""")) as PlasmaEvent.Turn
        assertEquals("t-a", turn.tabId)
        assertTrue(turn.byUser)
        val ended = PlasmaEvent.parse(PlasmaLlm.TURN, json("""{"sessionId": "a-chat", "state": "ended", "stopReason": "end_turn", "tabId": "t-a"}""")) as PlasmaEvent.Turn
        assertEquals("t-a", ended.tabId)
        assertEquals(
            PlasmaEvent.PersonMessage("a-chat", "t-a", "🛑 stop"),
            PlasmaEvent.parse(PlasmaLlm.PERSON_MESSAGE, json("""{"sessionId": "a-chat", "tabId": "t-a", "text": "🛑 stop"}""")),
        )
        assertNull(PlasmaEvent.parse(PlasmaLlm.PERSON_MESSAGE, json("""{"sessionId": "a-chat", "text": " "}""")), "nothing to check")
    }

    @Test
    fun aLoadSaysWhenItOpenedANewTab() {
        assertTrue(SessionSetup.parse("x", json("""{"_meta": {"plasmallm": {"tabId": "t-d", "newTab": true}}}""")).newTab)
        assertFalse(SessionSetup.parse("x", json("""{"_meta": {"plasmallm": {"tabId": "t-b"}}}""")).newTab)
    }

    @Test
    fun fromProtocol25TheScreenFollowsItsOwnTab() {
        val s = state(PlasmaLlm.OWN_TAB)
        assertTrue(s.ownTabs)
        assertEquals("t-b", s.followedTab?.tabId)
        // session/list goes to its own tab's agent.
        assertEquals("codex-acp", s.followedAgentId)
        // The laptop's front tab is another tab like any other: opening its chat stops nothing.
        assertEquals(listOf("t-a", "t-c"), s.otherTabs.map { it.tabId })
        assertEquals("t-a", s.tabWith("a-chat")?.tabId)
    }

    @Test
    fun beforeItTheScreenFollowsTheFrontTab() {
        val s = state(PlasmaLlm.BLAST)
        assertFalse(s.ownTabs)
        assertEquals("t-a", s.followedTab?.tabId)
        assertEquals("claude", s.followedAgentId)
        assertEquals(listOf("t-c"), s.otherTabs.map { it.tabId }, "beta is the chat shown, alpha the one followed")
    }

    @Test
    fun nothingStopsOn25() {
        // The laptop's front tab works: before 25 a chat no tab has would replace its chat.
        assertTrue(state(PlasmaLlm.BLAST).switchStopsWork("new-chat"))
        assertFalse(state(PlasmaLlm.OWN_TAB).switchStopsWork("new-chat"))
        assertFalse(state(PlasmaLlm.OWN_TAB).copy(busy = true).switchStopsWork(null))
    }

    @Test
    fun aLoadNamesTheChatsAgentWhenItsTabRunsAnother() {
        val s = state(PlasmaLlm.OWN_TAB)
        // This screen follows Codex: Claude's chat (a bookmark from before 15 is Claude's) goes to a Claude tab.
        assertEquals(PlasmaLlm.CLAUDE, s.loadAgentFor("old-chat", null))
        assertEquals(PlasmaLlm.CLAUDE, s.loadAgentFor("old-chat", PlasmaLlm.CLAUDE))
        assertNull(s.loadAgentFor("old-chat", "codex-acp"), "the tab's own agent")
        assertNull(s.loadAgentFor("c-chat", PlasmaLlm.CLAUDE), "a tab has it: following that tab")
        assertNull(state(PlasmaLlm.BLAST).loadAgentFor("old-chat", "codex-acp"), "before 25 the front tab is brought forward instead")
    }

    // --- Connecting again by hand goes back to the chat it showed (the user's wish, 2026-12-02) ---

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hosts = CopyOnWriteArrayList<FakePlasmaLlm>()

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        hosts.forEach { it.shutdownExecutor() }
    }

    private val laptop = Profile(name = "laptop", kind = ProfileKind.PlasmaLlm, url = "my-laptop", cwd = "")

    /** The laptop shows chat-a in front; chat-b is in another tab. */
    private fun controller(protocol: Int) = AgentController(scope, "test") { _, listener ->
        FakePlasmaLlm(listener).apply {
            this.protocol = protocol
            helloTabs = listOf(
                json("""{"tabId": "t-a", "sessionId": "chat-a", "cwd": "/home/me/project", "front": true, "busy": false, "devices": 1}"""),
                json("""{"tabId": "t-b", "sessionId": "chat-b", "cwd": "/home/me/beta", "front": false, "busy": false, "devices": 0}"""),
            )
        }.also { hosts += it }
    }

    private suspend fun AgentController.opened(): ChatState = withTimeout(5_000) { state.first { it.canChat && it.sessionId != null } }

    private suspend fun loaded(): String? = hosts.last().waitForRequests("session/load", 1).first().str("sessionId")

    @Test
    fun connectingByHandGoesBackToTheLastChatWhenATabHasIt() = runBlocking {
        val c = controller(PlasmaLlm.OWN_TAB)
        c.connect(laptop, resumeSessionId = "chat-b", resumeCwd = "/home/me/beta")
        assertEquals("chat-b", loaded(), "its own tab's chat, not the laptop's front one")
        assertTrue(c.opened().items.none { it is ChatItem.Note }, "nothing to explain")
    }

    @Test
    fun aLastChatNoTabHasAnyMoreIsSaid() = runBlocking {
        val c = controller(PlasmaLlm.OWN_TAB)
        c.connect(laptop, resumeSessionId = "chat-closed")
        assertEquals("chat-a", loaded(), "the front tab's, as on a first connect")
        val note = withTimeout(5_000) { c.state.first { s -> s.items.any { it is ChatItem.Note } } }.items.filterIsInstance<ChatItem.Note>().single()
        assertTrue("isn't in a tab on the computer any more" in note.text, note.text)
    }

    @Test
    fun beforeProtocol25ConnectingJoinsTheFrontTab() = runBlocking {
        val c = controller(PlasmaLlm.BLAST)
        c.connect(laptop, resumeSessionId = "chat-b", resumeCwd = "/home/me/beta")
        assertEquals("chat-a", loaded())
        assertTrue(c.opened().items.none { it is ChatItem.Note })
    }
}
