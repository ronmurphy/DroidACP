package com.droidacp.core

import com.droidacp.core.acp.Implementation
import com.droidacp.core.acp.PlasmaChat
import com.droidacp.core.acp.PlasmaHello
import com.droidacp.core.acp.PlasmaPerson
import com.droidacp.core.acp.PlasmaTab
import com.droidacp.core.acp.ToolCall
import com.droidacp.core.acp.ToolLocation
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.ConnectionStatus
import com.droidacp.core.chat.Profile
import com.droidacp.core.chat.ProfileKind
import com.droidacp.core.people.DesktopPerson
import com.droidacp.core.people.PixelPeople
import com.droidacp.core.people.agentColorsKey
import com.droidacp.core.people.desktopPerson
import com.droidacp.core.people.stripPeople
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The open chat's person for TabDesk's desktop (TabDesk's docs/people-link.md, version 1). */
class DesktopPersonTest {
    private val people = PixelPeople.default
    private val claude = Implementation("@agentclientprotocol/claude-agent-acp", "Claude Agent", "1")
    private val plasma = Profile(name = "Laptop", kind = ProfileKind.PlasmaLlm, cwd = "")
    private val painting = ChatItem.Tool(1, ToolCall("t", "Write `tools/pixelpeople/sprites.txt`", "edit", "in_progress", locations = listOf(ToolLocation("/home/me/DroidACP/sprites.txt", null))))

    private val tabs = listOf(
        PlasmaTab("chat-a", "/home/me/DroidACP", "A", busy = true, front = true, tabId = "tab-1", person = PlasmaPerson("medium", "swoop", "teal", listOf("glasses"), 'D', null)),
        PlasmaTab("chat-b", "/home/me/tabLauncher", "B", busy = false, front = false, tabId = "tab-2"),
    )
    private val chat = ChatState(
        status = ConnectionStatus.Connected,
        profile = plasma,
        agent = claude,
        sessionId = "chat-a",
        busy = true,
        items = listOf(painting),
        plasmaLlm = PlasmaHello(19, null, PlasmaChat("chat-a", "/home/me/DroidACP", "A", true), tabs = tabs),
    )

    private fun parse(state: ChatState, sharing: Boolean = true): JsonObject = Json.parseToJsonElement(DesktopPerson.json(state, sharing)).jsonObject

    @Test
    fun aPlasmaLlmChatIsItsPersonInTheStrip() {
        assertEquals(
            """{"v":1,"sharing":true,"chat":"DroidACP","phase_id":"tab-1","agent":"Claude","colors":"claude",""" +
                """"person":{"skin":"medium","hair":"swoop","haircolor":"teal","letter":"D","bottom":"pants","bottomcolor":"navy","accessories":["glasses"]},""" +
                """"pose":"paint","words":"making art","detail":"Write `tools/pixelpeople/sprites.txt`","busy":true}""",
            DesktopPerson.json(chat),
        )
        // The same person as the strip's, drawn the same, and in step (the phase is the tab's).
        val front = chat.stripPeople().single { it.front }
        val desk = chat.desktopPerson()!!
        assertEquals(front.look, desk.look)
        assertEquals(front.pose, desk.pose)
        assertEquals(front.tabId, desk.tabId)
        assertTrue(people.render(front.pose, front.look).pixels.contentEquals(people.render(desk.pose, desk.look).pixels))
    }

    @Test
    fun aShirtOrLetterLeftOutMeansSomething() {
        // No shirt chosen: the agent's own colours. A tab with one: the shirt and the letter both sent.
        val person = parse(chat)["person"]!!.jsonObject
        assertFalse("shirt" in person)
        val purple = chat.copy(plasmaLlm = chat.plasmaLlm!!.copy(tabs = listOf(tabs[0].copy(person = PlasmaPerson("dark", "bob", "black", emptyList(), null, "purple")), tabs[1])))
        val p = parse(purple)["person"]!!.jsonObject
        assertEquals("\"purple\"", p["shirt"].toString())
        // A default look has its folder's letter; none chosen over it is no letter.
        assertFalse("letter" in p)
    }

    @Test
    fun noChatIsNullAndTheSwitchOffSaysSo() {
        assertEquals("""{"v":1,"sharing":true,"chat":null}""", DesktopPerson.json(ChatState()))
        assertEquals("""{"v":1,"sharing":true,"chat":null}""", DesktopPerson.json(ChatState(profile = plasma)), "an agent chosen, no chat opened yet")
        assertEquals("""{"v":1,"chat":null,"sharing":false}""", DesktopPerson.json(chat, sharing = false))
        assertEquals(DesktopPerson.NOT_SHARING, DesktopPerson.json(ChatState(), sharing = false))
    }

    @Test
    fun aChatThatStoppedIsAnEmptyChair() {
        val stopped = parse(chat.copy(status = ConnectionStatus.Disconnected, busy = false))
        assertEquals("\"DroidACP\"", stopped["chat"].toString())
        assertEquals("\"empty\"", stopped["pose"].toString())
        assertEquals("\"not running\"", stopped["words"].toString())
        assertEquals("false", stopped["busy"].toString())
        assertNull(stopped["detail"])
    }

    @Test
    fun startingAndFailingSaySo() {
        val connecting = parse(chat.copy(status = ConnectionStatus.Connecting, busy = false))
        assertEquals(listOf("\"think\"", "\"starting\""), listOf(connecting["pose"].toString(), connecting["words"].toString()))
        val again = parse(chat.copy(status = ConnectionStatus.Failed("refused"), reconnecting = true))
        assertEquals("\"starting\"", again["words"].toString())
        assertNull(again["detail"], "no tool runs while it reconnects")
        val failed = parse(chat.copy(status = ConnectionStatus.Failed("refused"), busy = false))
        assertEquals(listOf("\"oops\"", "\"something went wrong\""), listOf(failed["pose"].toString(), failed["words"].toString()))
        val switching = parse(chat.copy(busy = false, startingSession = true))
        assertEquals("\"starting\"", switching["words"].toString())
    }

    @Test
    fun anotherAgentIsNamedForItsFolderOrItself() {
        val bridge = ChatState(
            status = ConnectionStatus.Connected,
            profile = Profile(name = "Laptop bridge", kind = ProfileKind.Bridge, cwd = "/home/me/kognit"),
            agent = Implementation("gemini-cli", "Gemini CLI", "1"),
            sessionId = "s-1",
        )
        val b = parse(bridge)
        assertEquals("\"kognit\"", b["chat"].toString())
        assertEquals("\"s-1\"", b["phase_id"].toString(), "no tab: the session")
        assertEquals("\"Gemini\"", b["agent"].toString())
        assertEquals("\"gemini\"", b["colors"].toString())
        assertEquals("\"sleep\"", b["pose"].toString())
        assertEquals("\"K\"", b["person"]!!.jsonObject["letter"].toString())
        // The same look every time for the folder, as the strip's default looks are.
        assertEquals(bridge.desktopPerson()!!.look, bridge.copy(sessionId = "s-2").desktopPerson()!!.look)

        val local = parse(bridge.copy(profile = Profile(name = "Claude here", kind = ProfileKind.Local, cwd = "/data/agent-home"), agent = null))
        assertEquals("\"Claude here\"", local["chat"].toString())
        assertNull(local["agent"], "an agent that hasn't said its name")
        assertEquals("\"unknown\"", local["colors"].toString())
    }

    @Test
    fun theThemesAgentIsTheDesktopPersonsColours() {
        assertEquals("claude", chat.agentColorsKey())
        assertEquals(chat.desktopPerson()!!.look.agent, chat.agentColorsKey())
        assertNull(ChatState().agentColorsKey(), "no chat")
        assertNull(ChatState(status = ConnectionStatus.Connecting, profile = plasma).agentColorsKey(), "its agent isn't known yet")
        val gemini = chat.copy(plasmaLlm = chat.plasmaLlm!!.copy(tabs = listOf(tabs[0].copy(agentName = "gemini-cli"), tabs[1])))
        assertEquals("gemini", gemini.agentColorsKey())
        assertEquals("unknown", chat.copy(plasmaLlm = null, agent = Implementation("my-agent", null, null)).agentColorsKey())
    }
}
