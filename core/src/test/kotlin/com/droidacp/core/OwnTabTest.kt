package com.droidacp.core

import com.droidacp.core.acp.PlasmaChat
import com.droidacp.core.acp.PlasmaEvent
import com.droidacp.core.acp.PlasmaHello
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.acp.PlasmaTab
import com.droidacp.core.acp.SessionSetup
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.ConnectionStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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
}
