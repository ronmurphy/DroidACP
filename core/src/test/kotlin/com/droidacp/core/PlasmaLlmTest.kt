package com.droidacp.core

import com.droidacp.core.acp.ModelSwitch
import com.droidacp.core.acp.OpenElsewhere
import com.droidacp.core.acp.OpenElsewhereChoice
import com.droidacp.core.acp.PlasmaChat
import com.droidacp.core.acp.PlasmaEvent
import com.droidacp.core.acp.PlasmaHello
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.acp.PlasmaPerson
import com.droidacp.core.acp.PlasmaTab
import com.droidacp.core.acp.Transport
import com.droidacp.core.acp.TransportListener
import com.droidacp.core.chat.AgentController
import com.droidacp.core.chat.AgentEvent
import com.droidacp.core.chat.ChatDigest
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.Profile
import com.droidacp.core.chat.ProfileKind
import com.droidacp.core.rpc.long
import com.droidacp.core.rpc.obj
import com.droidacp.core.rpc.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * DroidACP as PlasmaLLM's companion, against a fake PlasmaLLM that follows
 * `docs/companion-protocol.md` (version 1) in PlasmaLLM's repository: the join,
 * following the computer's chat, turns sent from the computer, permission prompts
 * answered elsewhere, and the error reasons.
 */
class PlasmaLlmTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hosts = CopyOnWriteArrayList<FakePlasmaLlm>()
    private val host: FakePlasmaLlm get() = hosts.last()

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        hosts.forEach { it.shutdownExecutor() }
    }

    private val plasmaProfile = Profile(name = "laptop", kind = ProfileKind.PlasmaLlm, url = "my-laptop", cwd = "")

    private fun controller(configure: FakePlasmaLlm.() -> Unit = {}) =
        AgentController(scope, "test") { _, listener -> FakePlasmaLlm(listener).apply(configure).also { hosts += it } }

    private suspend fun AgentController.waitFor(what: String, check: (ChatState) -> Boolean): ChatState =
        try {
            withTimeout(5_000) { state.first(check) }
        } catch (e: Exception) {
            throw AssertionError("Timed out waiting for $what; state: ${state.value}", e)
        }

    private suspend fun AgentController.joined(sessionId: String) =
        waitFor("chat $sessionId") { it.canChat && it.sessionId == sessionId }

    // --- addresses ---

    @Test
    fun computerNamesBecomeWebSocketAddresses() {
        assertEquals("ws://my-laptop:8766", PlasmaLlm.url("my-laptop"))
        assertEquals("ws://my-laptop:9000", PlasmaLlm.url(" my-laptop:9000 "))
        assertEquals("ws://100.101.102.103:8766", PlasmaLlm.url("100.101.102.103"))
        assertEquals("ws://[fd7a:115c::1]:8766", PlasmaLlm.url("fd7a:115c::1"))
        assertEquals("ws://[fd7a:115c::1]:9000", PlasmaLlm.url("[fd7a:115c::1]:9000"))
        assertEquals("wss://laptop.tail1234.ts.net:443", PlasmaLlm.url("wss://laptop.tail1234.ts.net:443"))
        assertEquals("ws://my-laptop:8766", plasmaProfile.connectUrl)
        assertTrue(plasmaProfile.validate().isEmpty(), "an empty folder is fine for PlasmaLLM")
        assertTrue(plasmaProfile.copy(url = "").validate().isNotEmpty())
        assertTrue(plasmaProfile.copy(cwd = "relative/path").validate().isNotEmpty())
    }

    // --- joining ---

    @Test
    fun declaresItselfAndJoinsTheChatOpenOnTheComputer() = runBlocking {
        val c = controller { history["chat-a"] = listOf(userChunk("hello", "plasmallm-1"), agentChunk("hi there")) }
        // A saved last session is ignored: the phone shows what the computer has open.
        c.connect(plasmaProfile, resumeSessionId = "old-phone-chat")
        val s = c.joined("chat-a")

        assertEquals(PlasmaLlm.PROTOCOL.toLong(), host.initParams?.obj("_meta")?.obj("plasmallm")?.long("protocol"))
        val load = host.requests.single { it.first == "session/load" }.second
        assertEquals("chat-a", load.str("sessionId"))
        assertEquals("/home/me/project", load.str("cwd"), "loads with the chat's own folder")
        assertTrue(host.requests.none { it.first == "session/new" })
        assertEquals("Open chat", s.sessionTitle)
        assertEquals(listOf("hello", "hi there"), c.waitFor("history") { it.items.size == 2 }.items.map { it.text() })
        assertEquals("0.9", s.plasmaLlm?.version)
    }

    @Test
    fun startNewMakesANewChatOnTheComputer() = runBlocking {
        val c = controller()
        c.connect(plasmaProfile.copy(cwd = "/home/me/other"), startNew = true)
        c.joined("new-1")
        val new = host.requests.single { it.first == "session/new" }.second
        assertEquals("/home/me/other", new.str("cwd"))
        assertTrue(host.requests.none { it.first == "session/load" })
    }

    @Test
    fun aBridgeProfileStaysPlainAcp() = runBlocking {
        val c = controller()
        c.connect(Profile(name = "bridge", url = "ws://x:8765", cwd = "/home/me/project"))
        c.joined("new-1")
        assertNull(host.initParams?.obj("_meta"), "only PlasmaLLM profiles declare themselves")
        assertNull(c.state.value.plasmaLlm)
    }

    @Test
    fun somethingElseOnThePortIsTreatedAsPlainAcp() = runBlocking {
        val c = controller { isPlasma = false }
        c.connect(plasmaProfile.copy(cwd = "/home/me/project"))
        val s = c.joined("new-1")
        assertNull(s.plasmaLlm)
        assertTrue(s.items.any { it is ChatItem.Note && "not as PlasmaLLM" in it.text })
    }

    // --- following the computer ---

    @Test
    fun followsWhenTheComputerOpensAnotherChat() = runBlocking {
        val c = controller { history["chat-b"] = listOf(agentChunk("from chat b")) }
        c.connect(plasmaProfile)
        c.joined("chat-a")

        host.notify(PlasmaLlm.STATE, chatState("", "/home/me/project")) // switching: ignored
        host.notify(PlasmaLlm.STATE, chatState("chat-b", "/home/me/other", title = "Chat B"))
        val s = c.joined("chat-b")
        assertEquals("/home/me/other", host.requests.last { it.first == "session/load" }.second.str("cwd"))
        // The history, then why the chat changed.
        val shown = c.waitFor("chat b's history and the note") { st -> st.items.any { it is ChatItem.Note } }.items
        assertEquals(listOf("from chat b", "The computer is on “Chat B” now, so this screen moved there too."), shown.map { it.text() })
        assertEquals("Chat B", s.sessionTitle)
        assertEquals("/home/me/other", s.plasmaLlm?.chat?.cwd, "the folder shown is the new chat's")
        assertEquals(2, host.requests.count { it.first == "session/load" }, "no load for the empty state")
    }

    @Test
    fun backAfterADroppedConnectionSaysTheComputerMovedOn() = runBlocking {
        // The second connection finds the computer on another chat.
        val c = controller { if (hosts.size == 2) open = "chat-b" }
        c.connect(plasmaProfile)
        c.joined("chat-a")

        // Same chat after a drop: nothing to say.
        host.close()
        c.waitFor("the drop") { !it.isConnected }
        c.reconnect()
        assertFalse(c.joined("chat-a").saysMoved())

        host.close()
        c.waitFor("the second drop") { !it.isConnected }
        c.reconnect()
        c.joined("chat-b")
        val moved = c.waitFor("the note") { it.saysMoved() }
        assertEquals("The computer is on “Open chat” now, so this screen moved there too.", moved.items.last().text())
    }

    @Test
    fun aPromptToALeftChatFollowsTheOpenOne() = runBlocking {
        val c = controller { promptError = { notOpenChat("chat-c") } }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        assertTrue(c.sendPrompt("are you there?"))
        val s = c.joined("chat-c")
        val notes = c.waitFor("the note") { st -> st.items.any { it is ChatItem.Note } }.items.filterIsInstance<ChatItem.Note>()
        assertTrue(notes.any { "wasn't sent" in it.text }, "notes: $notes")
        assertFalse(s.busy)
    }

    @Test
    fun aFailedOpenFollowsTheChatPlasmaLlmStartedInstead() = runBlocking {
        val c = controller { failLoads += "chat-gone" }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        c.openPastSession("chat-gone")
        c.joined("new-1")
        assertTrue(host.requests.none { it.first == "session/new" }, "no new chat of our own: PlasmaLLM made one")
    }

    @Test
    fun aChatThatsGoneLeavesThePhoneOnTheComputersChat() = runBlocking {
        val c = controller {
            goneChats += "chat-gone"
            history["chat-a"] = listOf(agentChunk("still chat a"))
            history["chat-b"] = listOf(agentChunk("from chat b"))
        }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        c.openPastSession("chat-gone")

        // PlasmaLLM stayed on chat-a, so the phone shows it again, saying why.
        val back = c.waitFor("chat a again, with the note") { st ->
            st.canChat && st.sessionId == "chat-a" && st.items.any { it is ChatItem.Note && "no longer exists" in it.text }
        }
        assertTrue(back.items.any { it.text() == "still chat a" })
        assertFalse(back.saysMoved(), "the phone asked to leave; the computer didn't move")
        assertEquals(1, host.requests.count { it.first == "session/load" && it.second.str("sessionId") == "chat-gone" }, "the gone chat isn't asked for again")
        assertTrue(host.requests.none { it.first == "session/new" })

        // And it still follows the computer afterwards.
        host.notify(PlasmaLlm.STATE, chatState("chat-b", "/home/me/project"))
        assertEquals("chat-b", c.joined("chat-b").sessionId)
    }

    // --- a chat open in another Claude (open_elsewhere) ---

    private suspend fun AgentController.askedAboutElsewhere(what: String, check: (OpenElsewhere) -> Boolean = { true }) =
        waitFor("chat a again, asking about $what") { st ->
            st.canChat && st.sessionId == "chat-a" && st.openElsewhere?.let(check) == true
        }.openElsewhere!!

    private fun loadsOf(sessionId: String) = host.requests.filter { it.first == "session/load" && it.second.str("sessionId") == sessionId }.map { it.second }

    private fun JsonObject.choice() = obj("_meta")?.obj("plasmallm")?.str("openElsewhere")

    @Test
    fun aChatOpenInAnotherClaudeAsksFirstAndCanCloseThatOne() = runBlocking {
        val c = controller {
            elsewhere["chat-b"] = "idle"
            history["chat-a"] = listOf(agentChunk("still chat a"))
            history["chat-b"] = listOf(agentChunk("from chat b"))
        }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        c.openPastSession("chat-b", "/home/me/other")

        // PlasmaLLM stayed on chat-a: the phone shows it again, and asks.
        val asked = c.askedAboutElsewhere("the idle Claude")
        assertEquals(OpenElsewhere("chat-b", "/home/me/other", "DroidACP", false, "3", true, false), asked)
        assertEquals("“DroidACP” has this chat open in tmux window 3, and it's idle. The Claude app can reach it too.", asked.summary)
        assertTrue(c.state.value.items.any { it.text() == "still chat a" })
        assertTrue(host.requests.none { it.first == "session/new" })

        // Cancel: nothing more is asked for.
        c.answerOpenElsewhere(null)
        assertNull(c.state.value.openElsewhere)
        delay(100)
        assertEquals(1, loadsOf("chat-b").size)
        assertEquals("chat-a", c.state.value.sessionId)

        // Asked again, the user has PlasmaLLM close the other Claude first.
        c.openPastSession("chat-b", "/home/me/other")
        c.askedAboutElsewhere("the idle Claude again")
        c.answerOpenElsewhere(OpenElsewhereChoice.CLOSE)
        val b = c.joined("chat-b")
        assertTrue(b.items.any { it.text() == "from chat b" })
        assertNull(b.openElsewhere)
        delay(100)
        assertFalse(c.state.value.saysMoved(), "the phone opened it itself")
        assertEquals(listOf(null, null, "close"), loadsOf("chat-b").map { it.choice() })
        assertEquals("/home/me/other", loadsOf("chat-b").last().str("cwd"))
    }

    @Test
    fun aBusyClaudeIsWaitedForAndAFailedCloseCanStillOpenTheChatHere() = runBlocking {
        val c = controller {
            elsewhere["chat-b"] = "busy"
            closeWorks = false
            history["chat-a"] = listOf(agentChunk("still chat a"))
        }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        c.openPastSession("chat-b")
        val busy = c.askedAboutElsewhere("the busy Claude") { it.busy }
        assertTrue("working right now" in busy.summary)

        // It finished: asking again (no choice yet) gets the idle question.
        host.elsewhere["chat-b"] = "idle"
        c.answerOpenElsewhere(OpenElsewhereChoice.RETRY)
        c.askedAboutElsewhere("the idle Claude") { !it.busy && !it.closeFailed }

        // Closing it fails: still on chat-a, saying so.
        c.answerOpenElsewhere(OpenElsewhereChoice.CLOSE)
        val failed = c.askedAboutElsewhere("the failed close") { it.closeFailed }
        assertEquals("“DroidACP” (in tmux window 3) didn't close. Close it there (/exit), then try again.", failed.summary)

        // Open it here anyway.
        c.answerOpenElsewhere(OpenElsewhereChoice.ANYWAY)
        c.joined("chat-b")
        assertEquals(listOf(null, null, "close", "anyway"), loadsOf("chat-b").map { it.choice() })
        assertTrue(host.requests.none { it.first == "session/new" })
    }

    // --- turns sent from the computer ---

    @Test
    fun showsATurnSentFromTheComputer() = runBlocking {
        val c = controller()
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val finished = async(start = CoroutineStart.UNDISPATCHED) { c.events.first { it is AgentEvent.TurnFinished } }

        host.notify(PlasmaLlm.STATE, chatState("chat-a", "/home/me/project", busy = true))
        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        host.update("chat-a", userChunk("typed on the laptop", "plasmallm-2"))
        host.update("chat-a", agentChunk("answer"))
        val busy = c.waitFor("the remote turn") { it.busy && it.items.size == 2 }
        assertTrue(busy.remoteTurn)
        assertFalse(c.sendPrompt("me too"), "PlasmaLLM takes one prompt at a time")

        host.notify(PlasmaLlm.STATE, chatState("chat-a", "/home/me/project"))
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "end_turn"))
        val done = c.waitFor("the end of the turn") { !it.busy }
        assertFalse(done.remoteTurn)
        assertEquals(listOf("typed on the laptop", "answer"), done.items.map { it.text() })
        assertEquals("answer", (withTimeout(5_000) { finished.await() } as AgentEvent.TurnFinished).lastText)
    }

    @Test
    fun twoPromptsInARowStayTwoMessages() = runBlocking {
        val c = controller { history["chat-a"] = listOf(userChunk("first", "plasmallm-1"), userChunk("second", "plasmallm-2")) }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val s = c.waitFor("history") { it.items.size == 2 }
        assertEquals(listOf("first", "second"), s.items.map { it.text() })
    }

    @Test
    fun aTabBroughtToTheFrontMidTurnIsJoinedMidTurn() = runBlocking {
        val c = controller { history["chat-b"] = listOf(agentChunk("b so far")) }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        c.waitFor("a's turn") { it.busy && it.remoteTurn }

        // The user brings tab B to the front, mid-turn too. For the phone, A's turn ends (it goes
        // on in its tab); then the state names B as busy, before any "started" for it.
        val events = scope.eventsOf(c)
        host.runningTurn = true
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "cancelled", stillRunning = true))
        host.notify(PlasmaLlm.STATE, chatState("chat-b", "/home/me/b", title = "Tab B", busy = true))

        // B is loaded, and its "started" and question come then, as when joining any chat.
        val b = c.waitFor("chat b, running") { it.sessionId == "chat-b" && it.canChat && it.busy && it.remoteTurn }
        host.askPermission("chat-b", "tool-1")
        val asked = c.waitFor("b's question") { it.permissions.isNotEmpty() }
        assertEquals("chat-b", asked.sessionId)
        assertTrue(asked.items.any { it.text() == "b so far" })
        assertTrue(asked.items.none { it.text() == "Stopped." }, "A's end stays with A")
        assertEquals("/home/me/b", host.requests.last { it.first == "session/load" }.second.str("cwd"))
        assertTrue(b.remoteTurn)

        // A didn't stop or finish: it goes on in its tab, and the note says so.
        val note = c.waitFor("the note") { it.saysMoved() }.items.first { it.text().contains("so this screen moved") }.text()
        assertEquals("The computer is on “Tab B” now, so this screen moved there too. “Open chat” is still working in its tab.", note)
        assertTrue(events.none { it is AgentEvent.TurnFinished }, "events: $events")
    }

    // --- which chats the tabs have (protocol 8) ---

    @Test
    fun knowsWhichChatsPlasmaLlmsOtherTabsHave() = runBlocking {
        val c = controller()
        c.connect(plasmaProfile)
        c.joined("chat-a")
        assertNull(c.state.value.plasmaLlm?.tabs, "none until PlasmaLLM says")

        host.notify(
            PlasmaLlm.STATE,
            chatState(
                "chat-a", "/home/me/project", busy = true,
                tabs = listOf(
                    tab("chat-a", "/home/me/project", "Open chat", busy = true, front = true),
                    tab("chat-b", "/home/me/b", "Tab B", busy = true),
                    tab("", "/home/me/c"), // a tab still starting its chat
                ),
            ),
        )
        val s = c.waitFor("the tabs") { it.plasmaLlm?.tabs != null }
        assertEquals(listOf("chat-b"), s.otherTabs.map { it.sessionId })
        assertEquals("Tab B", s.tabWith("chat-b")?.title)
        assertTrue(s.tabWith("chat-b")!!.busy)
        assertNull(s.tabWith("chat-a"), "this chat isn't another tab")
        assertFalse(s.switchStopsWork("chat-b"), "chat b only comes to the front")
        assertTrue(s.switchStopsWork("chat-x"), "any other chat replaces this one")
    }

    @Test
    fun aChatBeingOpenedShowsItsTabsTitleUntilItsHistoryIsIn() = runBlocking {
        val c = controller { history["chat-b"] = listOf(userChunk("hello", "plasmallm-1"), agentChunk("hi there")) }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        host.notify(
            PlasmaLlm.STATE,
            chatState("chat-a", "/home/me/project", tabs = listOf(tab("chat-a", "/home/me/project", "Open chat", front = true), tab("chat-b", "/home/me/b", "Tab B"))),
        )
        c.waitFor("the tabs") { it.plasmaLlm?.tabs != null }

        // The history is in, but the load hasn't answered: still opening (the screen shows
        // "Opening the chat…", not the list), under the tab's title.
        host.holdLoads = true
        c.openPastSession("chat-b", "/home/me/b")
        val opening = c.waitFor("chat b's history") { it.sessionId == "chat-b" && it.items.size == 2 }
        assertTrue(opening.replaying)
        assertEquals("Tab B", opening.sessionTitle)

        host.answerLoad()
        val open = c.waitFor("chat b open") { it.sessionId == "chat-b" && !it.replaying && it.canChat }
        assertEquals(listOf("hello", "hi there"), open.items.map { it.text() })
    }

    @Test
    fun onlyASwitchThatReplacesAWorkingChatIsAskedAbout() {
        val tabs = listOf(
            PlasmaTab("chat-a", "/p", "A", busy = true, front = true),
            PlasmaTab("chat-b", "/b", "B", busy = false, front = false),
        )
        fun state(busy: Boolean, protocol: Int = 8, tabs: List<PlasmaTab>? = null, plasma: Boolean = true) = ChatState(
            sessionId = "chat-a",
            busy = busy,
            plasmaLlm = if (plasma) PlasmaHello(protocol, null, PlasmaChat("chat-a", "/p", "A", busy), tabs = tabs) else null,
        )

        // Idle: nothing to stop.
        val idle = state(busy = false, tabs = tabs.map { it.copy(busy = false) })
        assertFalse(idle.switchStopsWork("chat-x"))
        assertFalse(idle.switchStopsWork(null))

        // Working, with the tabs known: only a chat no tab has, or a new one, replaces this one.
        val working = state(busy = true, tabs = tabs)
        assertFalse(working.switchStopsWork("chat-b"))
        assertTrue(working.switchStopsWork("chat-x"))
        assertTrue(working.switchStopsWork(null))

        // The front tab is working before this phone heard its turn start: still asked.
        val heardLate = state(busy = false, tabs = tabs)
        assertTrue(heardLate.switchStopsWork("chat-x"))
        assertFalse(heardLate.switchStopsWork("chat-b"))

        // An older PlasmaLLM (no tabs), or another agent: any switch mid-turn may stop it.
        assertTrue(state(busy = true, protocol = 7).switchStopsWork("chat-b"))
        assertTrue(state(busy = true, plasma = false).switchStopsWork("chat-b"))
    }

    @Test
    fun readsTheTabsOnlyWhenPlasmaLlmSendsThem() {
        val old = PlasmaEvent.parse(PlasmaLlm.STATE, chatState("chat-a", "/p")) as PlasmaEvent.State
        assertNull(old.tabs)
        val new = PlasmaEvent.parse(
            PlasmaLlm.STATE,
            chatState("chat-a", "/p", tabs = listOf(tab("chat-a", "/p", front = true), tab("chat-b", "/b", " ", busy = true))),
        ) as PlasmaEvent.State
        assertEquals(
            listOf(PlasmaTab("chat-a", "/p", null, busy = false, front = true), PlasmaTab("chat-b", "/b", null, busy = true, front = false)),
            new.tabs,
        )
    }

    @Test
    fun readsTheLookEachAgentChose() {
        val bald = buildJsonObject {
            put("skin", "dark")
            put("hair", "bald")
            put("accessories", buildJsonArray { add(JsonPrimitive("glasses")); add(JsonPrimitive(3)); add(JsonPrimitive("scarf")) })
            put("letter", "")
        }
        val curly = buildJsonObject {
            put("skin", "light")
            put("hair", "curly")
            put("haircolor", "auburn")
            put("accessories", buildJsonArray { add(JsonPrimitive("scarf")) })
            put("letter", "D")
            put("shirt", "green")
            put("bottom", "skirt")
            put("bottomcolor", "denim")
        }
        val state = PlasmaEvent.parse(
            PlasmaLlm.STATE,
            chatState("chat-a", "/p", tabs = listOf(
                tab("chat-a", "/p", front = true, person = curly),
                tab("chat-b", "/b", person = bald),
                tab("chat-c", "/c"),
            )),
        ) as PlasmaEvent.State
        assertEquals(
            listOf(
                PlasmaPerson("light", "curly", "auburn", listOf("scarf"), 'D', "green", "skirt", "denim"),
                PlasmaPerson("dark", "bald", null, listOf("glasses", "scarf"), null),
                null,
            ),
            state.tabs?.map { it.person },
        )
    }

    @Test
    fun ourPromptInATabLeftBehindIsntStoppedOrFinished() = runBlocking {
        val c = controller { holdPrompts = true }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val events = scope.eventsOf(c)
        assertTrue(c.sendPrompt("keep going"))
        host.waitForRequests("session/prompt", 1)

        // Tab B comes to the front: our prompt is answered "cancelled", still running.
        host.answerPrompt(buildJsonObject {
            put("stopReason", "cancelled")
            putJsonObject("_meta") { putJsonObject("plasmallm") { put("stillRunning", true) } }
        })
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "cancelled", stillRunning = true))
        host.notify(PlasmaLlm.STATE, chatState("chat-b", "/home/me/b", title = "Tab B"))

        val b = c.waitFor("chat b, with the note") { it.sessionId == "chat-b" && it.saysMoved() }
        assertTrue(b.items.last().text().endsWith("“Open chat” is still working in its tab."), "items: ${b.items}")
        assertFalse(b.busy)
        delay(200)
        assertTrue(c.state.value.items.none { it.text() == "Stopped." })
        assertTrue(events.none { it is AgentEvent.TurnFinished }, "events: $events")
    }

    @Test
    fun aMessageFromTheClaudeAppDuringOurTurnIsShown() = runBlocking {
        val c = controller { holdPrompts = true }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        assertTrue(c.sendPrompt("look at the build"))
        host.waitForRequests("session/prompt", 1)

        // PlasmaLLM never sends a device its own prompt; this one was typed in the Claude app.
        host.update("chat-a", agentChunk("Looking…", "msg-1"))
        host.update("chat-a", userChunk("and the tests too", "app-uuid-1"))
        host.update("chat-a", agentChunk("Both pass.", "msg-2"))
        host.answerPrompt(buildJsonObject { put("stopReason", "end_turn") })

        val done = c.waitFor("the end of our turn") { !it.busy && it.items.size == 4 }
        assertEquals(listOf("look at the build", "Looking…", "and the tests too", "Both pass."), done.items.map { it.text() })
    }

    @Test
    fun aTurnFromTheClaudeAppShowsAsRunningHere() = runBlocking {
        val c = controller { history["chat-a"] = listOf(agentChunk("earlier answer", "msg-0")) }
        c.connect(plasmaProfile)
        c.joined("chat-a")

        // Protocol 5: a message typed in the Claude app, then one Claude starts on its own.
        host.notify(PlasmaLlm.STATE, chatState("chat-a", "/home/me/project", busy = true))
        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        host.update("chat-a", userChunk("from the Claude app", "app-uuid-2"))
        host.update("chat-a", agentChunk("answer one", "msg-3"))
        val running = c.waitFor("the app's turn") { it.busy && it.remoteTurn && it.items.size == 3 }
        assertFalse(c.sendPrompt("me too"), "no second prompt into a busy chat")
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "end_turn"))
        c.waitFor("its end") { !it.busy }

        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        host.update("chat-a", agentChunk("a background task finished", "msg-4"))
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "end_turn"))
        val done = c.waitFor("Claude's own turn") { !it.busy && it.items.size == 4 }
        assertEquals(
            listOf("earlier answer", "from the Claude app", "answer one", "a background task finished"),
            done.items.map { it.text() },
        )
        assertEquals(3, running.items.size)
    }

    @Test
    fun messagesTypedInTheClaudeAppAreMarkedLiveAndInTheHistory() = runBlocking {
        val c = controller {
            history["chat-a"] = listOf(
                userChunk("typed on the laptop", "uuid-1"),
                agentChunk("ok", "msg-1"),
                userChunk("from my phone's Claude app", "uuid-2", remote = true),
                userImage("uuid-2", remote = true),
                agentChunk("got it", "msg-2"),
            )
        }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val loaded = c.waitFor("the history") { it.items.size == 4 }.items.filterIsInstance<ChatItem.User>()
        assertEquals(listOf(false, true), loaded.map { it.remote })
        assertEquals(1, loaded[1].attachments.size, "the picture joins its message")

        // Live: a picture-only message, marked, then a prompt from the laptop, not marked.
        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        host.update("chat-a", userImage("uuid-3", remote = true))
        host.update("chat-a", userChunk("and from the laptop", "plasmallm-7"))
        val live = c.waitFor("the live messages") { it.items.size == 6 }.items.filterIsInstance<ChatItem.User>()
        assertEquals(listOf(false, true, true, false), live.map { it.remote })
    }

    @Test
    fun theRemoteControlSwitchsAnswerIsANoteNotAReply() = runBlocking {
        val c = controller { history["chat-a"] = listOf(agentChunk("the last answer", "msg-1")) }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val events = scope.eventsOf(c)

        // PlasmaLLM's switch sends /remote-control; the answer has its own messageId.
        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        host.update("chat-a", agentChunk("\nRemote Control is active. ", "plasmallm-remote-control-1"))
        host.update("chat-a", agentChunk("Open it at https://claude.ai/code/x", "plasmallm-remote-control-1"))
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "end_turn"))
        val done = c.waitFor("the note") { !it.busy && it.items.size == 2 }
        assertEquals(listOf("the last answer", "\nRemote Control is active. Open it at https://claude.ai/code/x"), done.items.map { it.text() })
        assertTrue(done.items[1] is ChatItem.Note)

        // Turned off later: a second note, not added to the first.
        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        host.update("chat-a", agentChunk("Remote Control is off.", "plasmallm-remote-control-2"))
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "end_turn"))
        c.waitFor("the second note") { !it.busy && it.items.size == 3 }
        delay(100)
        assertTrue(events.none { it is AgentEvent.TurnFinished }, "no \"finished\" for a switch: $events")

        // A real turn still says finished.
        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        host.update("chat-a", agentChunk("a real answer", "msg-2"))
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "end_turn"))
        withTimeout(5_000) { while (events.none { it is AgentEvent.TurnFinished }) delay(10) }
    }

    @Test
    fun blastRadiusCardsComeAndTheirFindingsCanBeMarked() = runBlocking {
        val c = controller { protocol = PlasmaLlm.BLAST }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val key = "src/a.py\nload\nload() was removed from src/b.py; still called here"
        val card = buildJsonObject {
            put("sessionId", "chat-a")
            put("id", "plasmallm-blast-1")
            put("told", "told")
            put("text", "blast radius has found:\nsrc/a.py > load > 3 - load() was removed from src/b.py; still called here (by name)\nChanged: 1 file.")
            putJsonArray("findings") {
                add(buildJsonObject {
                    put("rel", "src/a.py"); put("line", 3); put("name", "load")
                    put("reason", "load() was removed from src/b.py; still called here"); put("how", "by name"); put("key", key)
                })
            }
        }
        // Another chat's card isn't this one's.
        host.notify(PlasmaLlm.BLAST_METHOD, buildJsonObject { card.forEach { (k, v) -> put(k, if (k == "sessionId") JsonPrimitive("chat-b") else v) } })
        host.notify(PlasmaLlm.BLAST_METHOD, card)
        val shown = c.waitFor("the card") { s -> s.items.any { it is ChatItem.Blast } }
        assertEquals(1, shown.items.count { it is ChatItem.Blast })
        assertEquals("Changed: 1 file.", (shown.items.single { it is ChatItem.Blast } as ChatItem.Blast).report.notes.single())

        // Marked here: the card changes at once, and PlasmaLLM is asked.
        assertNull(c.blastNotAProblem(key, true))
        assertEquals(true, c.state.value.blastMarks[key])
        val asked = host.waitForRequests(PlasmaLlm.BLAST_NOT_A_PROBLEM, 1).single()
        assertEquals(listOf("chat-a", key, "true"), listOf(asked.str("sessionId"), asked.str("key"), asked["notAProblem"].toString()))

        // Taken back on the computer, in the same folder.
        host.notify(PlasmaLlm.BLAST_MARKED, buildJsonObject { put("sessionId", "chat-z"); put("cwd", "/home/me/project/"); put("key", key); put("notAProblem", false) })
        c.waitFor("the mark from the computer") { it.blastMarks[key] == false }
        // Another folder's mark isn't this chat's.
        host.notify(PlasmaLlm.BLAST_MARKED, buildJsonObject { put("sessionId", "chat-z"); put("cwd", "/home/me/other"); put("key", "other"); put("notAProblem", true) })

        // Refused: the card goes back, and the user is told why.
        host.blastError = RpcError(-32602, "No such chat.", null)
        assertEquals("No such chat.", c.blastNotAProblem(key, true))
        assertEquals(false, c.state.value.blastMarks[key])
        assertNull(c.state.value.blastMarks["other"])
    }

    @Test
    fun aSuggestedSwitchOfModelIsShownAndAnswered() = runBlocking {
        val c = controller { protocol = PlasmaLlm.MODEL_SWITCH }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val events = scope.eventsOf(c)
        fun card(state: String, session: String = "chat-a") = buildJsonObject {
            put("sessionId", session); put("key", "switch-1"); put("agent", "Claude"); put("model", "claude-sonnet-5-5")
            put("target", "Sonnet 5.5"); put("current", "Opus 5.5"); put("why", "Routine edits."); put("tokens", 122000); put("state", state)
        }
        // Another chat's card isn't this one's, and isn't notified.
        host.notify(PlasmaLlm.MODEL_SWITCH_METHOD, card("ask", "chat-b"))
        host.notify(PlasmaLlm.MODEL_SWITCH_METHOD, card("ask"))
        c.waitFor("the card") { s -> s.items.any { it is ChatItem.Switch } }
        withTimeout(5_000) { while (events.none { it is AgentEvent.SwitchAsked }) delay(10) }
        assertEquals(1, events.count { it is AgentEvent.SwitchAsked })

        // Answered: PlasmaLLM is asked; its new state takes the notification away.
        assertNull(c.answerSwitch("switch-1", ModelSwitch.LATER))
        val asked = host.waitForRequests(PlasmaLlm.MODEL_SWITCH_ANSWER, 1).single()
        assertEquals(listOf("chat-a", "switch-1", "later"), listOf(asked.str("sessionId"), asked.str("key"), asked.str("choice")))
        host.notify(PlasmaLlm.MODEL_SWITCH_METHOD, card("waiting"))
        c.waitFor("waiting") { s -> (s.items.single { it is ChatItem.Switch } as ChatItem.Switch).card.cancellable }
        withTimeout(5_000) { while (events.none { it == AgentEvent.SwitchSettled("switch-1") }) delay(10) }
        assertEquals(1, c.state.value.items.count { it is ChatItem.Switch })

        // Answered already (in the window): quiet. Refused otherwise: the user is told why.
        host.switchError = RpcError(-32602, "Already answered.", buildJsonObject { putJsonObject("plasmallm") { put("reason", "not_pending") } })
        assertNull(c.answerSwitch("switch-1", ModelSwitch.KEEP))
        host.switchError = RpcError(-32602, "No such chat.", null)
        assertEquals("No such chat.", c.answerSwitch("switch-1", ModelSwitch.KEEP))
    }

    @Test
    fun anOlderPlasmaLlmTakesNoMarks() = runBlocking {
        val c = controller { protocol = PlasmaLlm.STEERING }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        assertTrue(c.blastNotAProblem("k", true)!!.contains("Update PlasmaLLM"))
        assertTrue(host.requests.none { it.first == PlasmaLlm.BLAST_NOT_A_PROBLEM })
        assertTrue(c.state.value.blastMarks.isEmpty())
    }

    @Test
    fun notesBetweenAgentsAreKeptButNotShownOrNotified() = runBlocking {
        val note = "[Note from PlasmaLLM] PlasmaLLM delivered these notes.\n\nThe protocol doc changed."
        val c = controller { history["chat-a"] = listOf(userChunk(note, "uuid-n1"), agentChunk("Noted.", "msg-n1")) }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val loaded = c.waitFor("the history") { it.items.size == 2 }.items
        assertTrue((loaded[0] as ChatItem.User).agentNote, "a note in the history is hidden too")
        assertTrue(ChatDigest.rows(c.state.value.items).none { note in it.text }, "and left out of the widget")
        val events = scope.eventsOf(c)

        // Delivered live: a turn by PlasmaLLM, no "finished" for it.
        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        host.update("chat-a", userChunk("[Notes from PlasmaLLM, TabDesk] Two notes.", "uuid-n2"))
        host.update("chat-a", agentChunk("Both read.", "msg-n2"))
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "end_turn"))
        val after = c.waitFor("the note's turn") { !it.busy && it.items.size == 4 }
        assertEquals(listOf(true, true), after.items.filterIsInstance<ChatItem.User>().map { it.agentNote })
        assertEquals("Both read.", after.items.last().text(), "the agent's answer still shows")
        delay(100)
        assertTrue(events.none { it is AgentEvent.TurnFinished }, "events: $events")

        // A message from the user is never taken for a note.
        host.notify(PlasmaLlm.TURN, turn("chat-a", "started"))
        host.update("chat-a", userChunk("a [Note from me] inside", "uuid-u"))
        host.notify(PlasmaLlm.TURN, turn("chat-a", "ended", "end_turn"))
        val last = c.waitFor("the user's message") { !it.busy && it.items.size == 5 }.items.last() as ChatItem.User
        assertFalse(last.agentNote)
    }

    @Test
    fun aRealStopStillSaysStopped() = runBlocking {
        val c = controller { holdPrompts = true }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val events = scope.eventsOf(c)
        assertTrue(c.sendPrompt("stop me"))
        host.waitForRequests("session/prompt", 1)
        host.answerPrompt(buildJsonObject { put("stopReason", "cancelled") })
        c.waitFor("stopped") { st -> !st.busy && st.items.any { it.text() == "Stopped." } }
        withTimeout(5_000) { while (events.none { it is AgentEvent.TurnFinished }) delay(10) }
    }

    @Test
    fun joiningMidTurnShowsItAsRunning() = runBlocking {
        val c = controller { runningTurn = true }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        assertTrue(c.waitFor("busy") { it.busy }.remoteTurn)
    }

    // --- permissions ---

    @Test
    fun aPromptAnsweredOnTheComputerCloses() = runBlocking {
        val c = controller()
        c.connect(plasmaProfile)
        c.joined("chat-a")
        host.askPermission("chat-a", "tool-1")
        c.waitFor("the permission prompt") { it.permissions.isNotEmpty() }

        host.notify(PlasmaLlm.PERMISSION_RESOLVED, buildJsonObject { put("sessionId", "chat-a"); put("toolCallId", "tool-1") })
        c.waitFor("the prompt to close") { it.permissions.isEmpty() }
        val reply = withTimeout(5_000) { host.permissionReply.await() }
        assertEquals("cancelled", reply.obj("outcome")?.str("outcome"), "answered so the request doesn't hang; PlasmaLLM ignores it")
    }

    @Test
    fun cancelTheTurnOnAnApprovalStopsTheTurn() = runBlocking {
        // The turn was sent from the laptop; the phone joined it and gets its approval.
        val c = controller { runningTurn = true }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        c.waitFor("busy") { it.busy }
        host.askPermission("chat-a", "tool-1")
        val asked = c.waitFor("the permission prompt") { it.permissions.isNotEmpty() }.permissions.single()

        c.cancelTurnFromApproval(asked.requestId)
        // PlasmaLLM ignores a device's "cancelled" alone; session/cancel is what stops the turn.
        assertEquals("chat-a", host.waitForRequests("session/cancel", 1).single().str("sessionId"))
        assertEquals("cancelled", withTimeout(5_000) { host.permissionReply.await() }.obj("outcome")?.str("outcome"))
        assertTrue(c.waitFor("the prompt to close") { it.permissions.isEmpty() }.cancelling)
    }

    @Test
    fun cancelTheTurnWithNoTurnHereStillAnswers() = runBlocking {
        val c = controller()
        c.connect(plasmaProfile)
        c.joined("chat-a")
        host.askPermission("chat-a", "tool-1")
        val asked = c.waitFor("the permission prompt") { it.permissions.isNotEmpty() }.permissions.single()

        c.cancelTurnFromApproval(asked.requestId)
        assertEquals("cancelled", withTimeout(5_000) { host.permissionReply.await() }.obj("outcome")?.str("outcome"))
        c.waitFor("the prompt to close") { it.permissions.isEmpty() }
        assertTrue(host.requests.none { it.first == "session/cancel" }, "nothing to stop")
    }

    // --- replies from a notification ---

    @Test
    fun aReplyGoesOnlyToTheChatTheNotificationCameFrom() = runBlocking {
        val c = controller()
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val finished = async(start = CoroutineStart.UNDISPATCHED) { c.events.first { it is AgentEvent.TurnFinished } }
        assertTrue(c.sendPrompt("first"))
        assertEquals("chat-a", (withTimeout(5_000) { finished.await() } as AgentEvent.TurnFinished).sessionId, "the notification knows its chat")
        c.waitFor("the turn to end") { !it.busy }

        // The laptop opens another chat before the reply is typed.
        host.notify(PlasmaLlm.STATE, chatState("chat-b", "/home/me/other"))
        c.joined("chat-b")
        assertEquals("PlasmaLLM has moved to another chat.", c.sendReply("chat-a", "second"))
        assertEquals(1, host.requests.count { it.first == "session/prompt" }, "nothing sent to the wrong chat")

        assertNull(c.sendReply("chat-b", "  to chat b  "))
        val prompt = c.waitFor("the reply") { it.items.any { item -> item is ChatItem.User && item.text == "to chat b" } }
        assertEquals("chat-b", prompt.sessionId)
        // The chat shows the message before PlasmaLLM has it: wait for the request itself.
        val sent = host.waitForRequests("session/prompt", 2)
        assertEquals("chat-b", sent.last().str("sessionId"))
    }

    @Test
    fun aReplyWhileATurnRunsIsntSent() = runBlocking {
        val c = controller { runningTurn = true }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        c.waitFor("busy") { it.busy }
        assertEquals("PlasmaLLM is already working on a message.", c.sendReply("chat-a", "hello"))
        assertTrue(host.requests.none { it.first == "session/prompt" })
    }

    @Test
    fun aMessagePlasmaLlmRefusedKeepsItsText() = runBlocking {
        val c = controller { promptError = { busy() } }
        c.connect(plasmaProfile)
        c.joined("chat-a")
        val failed = async(start = CoroutineStart.UNDISPATCHED) { c.events.first { it is AgentEvent.PromptFailed } }
        assertNull(c.sendReply("chat-a", "please look"))
        val event = withTimeout(5_000) { failed.await() } as AgentEvent.PromptFailed
        assertEquals("please look", event.unsent, "so it can go back in the message box")
        assertEquals("Your message wasn't sent: PlasmaLLM was already working on a message.", event.message)
        assertFalse(c.waitFor("the turn to end") { !it.busy }.busy)
    }

    // --- helpers ---

    private fun busy() = RpcError(
        -32603,
        "Plasma LLM is already working on a message",
        buildJsonObject { putJsonObject("plasmallm") { put("reason", "busy"); put("sessionId", "chat-a") } },
    )

    private fun ChatItem.text(): String = when (this) {
        is ChatItem.User -> text
        is ChatItem.Agent -> text
        is ChatItem.Note -> text
        else -> toString()
    }

    private fun ChatState.saysMoved() = items.any { it is ChatItem.Note && "so this screen moved" in it.text }

    private fun chatState(sessionId: String, cwd: String, title: String? = null, busy: Boolean = false, tabs: List<JsonObject>? = null) =
        buildJsonObject {
            put("sessionId", sessionId)
            put("cwd", cwd)
            if (title != null) put("title", title)
            put("busy", busy)
            if (tabs != null) put("tabs", buildJsonArray { tabs.forEach { add(it) } })
        }

    private fun tab(sessionId: String, cwd: String, title: String? = null, busy: Boolean = false, front: Boolean = false, person: JsonObject? = null) = buildJsonObject {
        put("sessionId", sessionId)
        put("cwd", cwd)
        if (title != null) put("title", title)
        put("busy", busy)
        put("front", front)
        if (person != null) put("person", person)
    }

    private fun turn(sessionId: String, state: String, stopReason: String? = null, stillRunning: Boolean = false) = buildJsonObject {
        put("sessionId", sessionId)
        put("state", state)
        if (stopReason != null) put("stopReason", stopReason)
        if (stillRunning) put("stillRunning", true)
    }

    /** Everything [c] reports from now on. */
    private fun CoroutineScope.eventsOf(c: AgentController): List<AgentEvent> =
        CopyOnWriteArrayList<AgentEvent>().also { list -> launch(start = CoroutineStart.UNDISPATCHED) { c.events.collect { list += it } } }

    private fun notOpenChat(open: String) = RpcError(
        -32602,
        "Plasma LLM has another chat open now",
        buildJsonObject { putJsonObject("plasmallm") { put("reason", "not_open_chat"); put("sessionId", open) } },
    )
}

private fun userChunk(text: String, messageId: String, remote: Boolean = false, steered: Boolean = false) = buildJsonObject {
    put("sessionUpdate", "user_message_chunk")
    put("messageId", messageId)
    putJsonObject("content") { put("type", "text"); put("text", text) }
    if (remote || steered) {
        putJsonObject("_meta") {
            putJsonObject("plasmallm") {
                if (remote) put("remote", true)
                if (steered) put("steered", true)
            }
        }
    }
}

private fun userImage(messageId: String, remote: Boolean) = buildJsonObject {
    put("sessionUpdate", "user_message_chunk")
    put("messageId", messageId)
    putJsonObject("content") { put("type", "image"); put("mimeType", "image/png"); put("data", "iVBORw0KGgo=") }
    if (remote) putJsonObject("_meta") { putJsonObject("plasmallm") { put("remote", true) } }
}

private fun agentChunk(text: String, messageId: String? = null) = buildJsonObject {
    put("sessionUpdate", "agent_message_chunk")
    if (messageId != null) put("messageId", messageId)
    putJsonObject("content") { put("type", "text"); put("text", text) }
}

class RpcError(val code: Int, val message: String, val data: JsonElement?)

/**
 * Just enough of PlasmaLLM's phone access, as its spec describes it: answers in
 * order on one thread, like a WebSocket would deliver them.
 */
class FakePlasmaLlm(private val listener: TransportListener) : Transport {
    private val executor = Executors.newSingleThreadExecutor()
    val requests = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    var initParams: JsonObject? = null
    var isPlasma = true
    var runningTurn = false
    val history = mutableMapOf<String, List<JsonObject>>()
    val failLoads = mutableSetOf<String>()

    /** Chats the agent no longer lists: PlasmaLLM refuses them with `not_found` and stays put. */
    val goneChats = mutableSetOf<String>()

    /** Prompts wait for [answerPrompt] instead of ending at once. */
    @Volatile
    var holdPrompts = false
    private val heldPrompts = CopyOnWriteArrayList<JsonElement?>()

    /** Answer the oldest held prompt with [result]. */
    fun answerPrompt(result: JsonObject) = executor.execute { reply(heldPrompts.removeAt(0), result) }

    /** A load sends its history, then waits for [answerLoad] (a slow connection, say). */
    @Volatile
    var holdLoads = false
    private val heldLoads = CopyOnWriteArrayList<JsonElement?>()

    /** Answer the oldest held load. */
    fun answerLoad() = executor.execute { finishLoad(heldLoads.removeAt(0)) }

    /** Chats another Claude has open, and its status ("idle" or "busy"): refused with `open_elsewhere`. */
    val elsewhere = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile
    var closeWorks = true
    var promptError: (() -> RpcError)? = null

    /** `_plasmallm/blast_not_a_problem` fails with this (protocol 24). */
    @Volatile
    var blastError: RpcError? = null

    /** `_plasmallm/model_switch_answer` fails with this (protocol 30). */
    @Volatile
    var switchError: RpcError? = null
    val permissionReply = kotlinx.coroutines.CompletableDeferred<JsonObject>()
    private var newChats = 0
    private var nextId = 1000L
    private var permissionId: Long? = null
    var open = "chat-a"
    private var openCwd = "/home/me/project"

    /** The companion protocol this PlasmaLLM speaks; from 2 it takes a tablet. */
    @Volatile
    var protocol = 1

    /** `_session/steering`'s answer (protocol 23): its outcome, or this error. */
    @Volatile
    var steerOutcome = "injected"

    @Volatile
    var steerError: RpcError? = null

    /** Run as each `_session/steering` is answered, after the answer (to send what follows it). */
    @Volatile
    var afterSteer: (JsonObject) -> Unit = {}

    /** As Claude's adapter reached directly (with [isPlasma] false): it takes steering. */
    @Volatile
    var steeringSupported = false

    /** The laptop's "Let the agent use a connected tablet" (protocol 2). */
    @Volatile
    var tabletTools = true

    /** The tabs `initialize` lists (protocol 8 on), as `_plasmallm/state` has them; none if null. */
    var helloTabs: List<JsonObject>? = null

    /** Answers to requests this fake sent (mcp/message), by id. */
    private val answers = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<JsonObject>>()

    /** The companion said protocol 2 or later, and this PlasmaLLM speaks it: it may offer a tablet. */
    private val takesTablet: Boolean
        get() = protocol >= 2 && (initParams?.obj("_meta")?.obj("plasmallm")?.long("protocol") ?: 0) >= 2

    /** Send PlasmaLLM's `mcp/message` (JSON-RPC id [id]); completes with the whole answer (result or error). */
    fun mcpMessage(id: Long, params: JsonObject): kotlinx.coroutines.CompletableDeferred<JsonObject> {
        val answer = kotlinx.coroutines.CompletableDeferred<JsonObject>()
        answers[id.toString()] = answer
        deliver(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", "mcp/message")
            put("params", params)
        })
        return answer
    }

    /** `$/cancel_request` for the request sent with JSON-RPC id [id]. */
    fun cancelRequest(id: Long) = notify("\$/cancel_request", buildJsonObject { put("requestId", id) })

    /** The `mcpServers` of each session/new, load and resume, in order. */
    fun declarations(): List<Pair<String, kotlinx.serialization.json.JsonArray?>> =
        requests.filter { it.first in listOf("session/new", "session/load", "session/resume") }
            .map { it.first to (it.second["mcpServers"] as? kotlinx.serialization.json.JsonArray) }

    fun shutdownExecutor() = executor.shutdownNow()

    /** The params of the first [count] requests named [method], once that many have arrived. */
    suspend fun waitForRequests(method: String, count: Int): List<JsonObject> = withTimeout(5_000) {
        var got = requests.filter { it.first == method }
        while (got.size < count) {
            delay(10)
            got = requests.filter { it.first == method }
        }
        got.take(count).map { it.second }
    }

    /** The connection fails instead of opening (the laptop asleep, say). */
    @Volatile
    var refuse = false

    /** Answers `initialize`, then closes the connection on `session/load` (restarting, say). */
    @Volatile
    var closeOnLoad = false

    /** The connection is refused for good (a rejected token), so trying again can't help. */
    @Volatile
    var refuseForGood = false

    /** PlasmaLLM is busy (HTTP 503: Tailscale didn't answer in time), so trying again soon may work. */
    @Volatile
    var busy = false

    override fun connect() {
        executor.execute {
            when {
                refuseForGood -> listener.onClosed("rejected (HTTP 403)", com.droidacp.core.acp.ConnectionRefusedException("rejected (HTTP 403)"))
                busy -> listener.onClosed("Try again.", com.droidacp.core.acp.ServiceUnavailableException("Try again."))
                refuse -> listener.onClosed("refused", null)
                else -> listener.onOpen()
            }
        }
    }

    override fun close() {
        executor.execute { listener.onClosed("closed", null) }
    }

    override fun send(text: String): Boolean {
        val msg = Json.parseToJsonElement(text) as JsonObject
        executor.execute { handle(msg) }
        return true
    }

    fun notify(method: String, params: JsonObject) = deliver(buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", method)
        put("params", params)
    })

    fun update(sessionId: String, update: JsonObject) = notify("session/update", buildJsonObject {
        put("sessionId", sessionId)
        put("update", update)
    })

    fun askPermission(sessionId: String, toolCallId: String) {
        val id = nextId++
        permissionId = id
        deliver(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", "session/request_permission")
            putJsonObject("params") {
                put("sessionId", sessionId)
                putJsonObject("toolCall") { put("toolCallId", toolCallId); put("title", "Edit file") }
                put("options", buildJsonArray {
                    add(buildJsonObject { put("optionId", "allow"); put("name", "Allow"); put("kind", "allow_once") })
                })
            }
        })
    }

    private fun deliver(msg: JsonObject) = executor.execute { listener.onMessage(msg.toString()) }

    private fun handle(msg: JsonObject) {
        val method = msg.str("method")
        val id = msg["id"]
        if (method == null) {
            // A reply to our permission request, or to an mcp/message.
            if ((id as? JsonPrimitive)?.content == permissionId?.toString()) msg.obj("result")?.let { permissionReply.complete(it) }
            (id as? JsonPrimitive)?.content?.let { answers.remove(it) }?.complete(msg)
            return
        }
        val params = msg.obj("params") ?: JsonObject(emptyMap())
        requests += method to params
        when (method) {
            "initialize" -> {
                initParams = params
                reply(id, buildJsonObject {
                    put("protocolVersion", 1)
                    putJsonObject("agentInfo") { put("name", "claude-agent-acp") }
                    putJsonObject("agentCapabilities") {
                        put("loadSession", true)
                        putJsonObject("sessionCapabilities") { putJsonObject("list") {} }
                        if (isPlasma && takesTablet) putJsonObject("mcpCapabilities") { put("acp", true) }
                    }
                    put("authMethods", buildJsonArray {})
                    if (!isPlasma && steeringSupported) putJsonObject("_meta") { putJsonObject("steering") { put("supported", true) } }
                    if (isPlasma) {
                        putJsonObject("_meta") {
                            putJsonObject("plasmallm") {
                                put("protocol", protocol)
                                put("version", "0.9")
                                if (takesTablet) put("tabletTools", tabletTools)
                                put("sessionId", open)
                                put("cwd", openCwd)
                                put("title", "Open chat")
                                put("busy", runningTurn)
                                helloTabs?.let { tabs -> put("tabs", buildJsonArray { tabs.forEach { add(it) } }) }
                            }
                        }
                    }
                })
            }
            "session/load" -> {
                val sessionId = params.str("sessionId") ?: ""
                if (closeOnLoad) {
                    close()
                    return
                }
                if (sessionId in goneChats) {
                    error(id, RpcError(-32602, "That chat no longer exists", buildJsonObject {
                        putJsonObject("plasmallm") { put("reason", "not_found"); put("sessionId", sessionId) }
                    }))
                    return
                }
                val other = elsewhere[sessionId]
                if (other != null) {
                    val choice = params.obj("_meta")?.obj("plasmallm")?.str("openElsewhere")
                    val refusal = when {
                        other == "busy" || choice == null -> "open_elsewhere"
                        choice == "close" && !closeWorks -> "close_failed"
                        else -> null
                    }
                    if (refusal != null) {
                        error(id, RpcError(if (refusal == "close_failed") -32603 else -32602, "That chat is open in another Claude", buildJsonObject {
                            putJsonObject("plasmallm") {
                                put("reason", refusal)
                                put("sessionId", open)
                                put("requested", sessionId)
                                putJsonObject("elsewhere") {
                                    put("name", "DroidACP")
                                    put("status", other)
                                    put("tmuxWindow", "3")
                                    put("remoteControl", true)
                                }
                            }
                        }))
                        return
                    }
                    if (choice == "close") elsewhere.remove(sessionId)
                }
                if (sessionId in failLoads) {
                    open = "new-${++newChats}"
                    state()
                    error(id, RpcError(-32603, "Couldn't open that chat", buildJsonObject {
                        putJsonObject("plasmallm") { put("reason", "open_failed"); put("sessionId", open) }
                    }))
                    return
                }
                open = sessionId
                openCwd = params.str("cwd")?.ifEmpty { null } ?: openCwd
                history[sessionId].orEmpty().forEach { update(sessionId, it) }
                if (holdLoads) heldLoads += id else finishLoad(id)
            }
            "session/resume" -> {
                // Only declaring the tablet: never opens another chat (protocol 2).
                val declareOnly = params.obj("_meta")?.obj("plasmallm")?.get("declareOnly")?.toString() == "true"
                if (declareOnly && params.str("sessionId") != open) {
                    error(id, RpcError(-32602, "Plasma LLM has another chat open now.", buildJsonObject {
                        putJsonObject("plasmallm") { put("reason", "not_open_chat"); put("sessionId", open) }
                    }))
                } else {
                    reply(id, JsonObject(emptyMap()))
                }
            }
            "session/new" -> {
                open = "new-${++newChats}"
                reply(id, buildJsonObject { put("sessionId", open) })
                if (isPlasma) state()
            }
            "session/prompt" -> {
                val e = promptError
                if (e != null) {
                    open = (e().data as? JsonObject)?.obj("plasmallm")?.str("sessionId") ?: open
                    state()
                    error(id, e())
                } else if (holdPrompts) {
                    heldPrompts += id
                } else {
                    reply(id, buildJsonObject { put("stopReason", "end_turn") })
                }
            }
            PlasmaLlm.BLAST_NOT_A_PROBLEM -> {
                val e = blastError
                if (e != null) error(id, e) else reply(id, JsonObject(emptyMap()))
            }
            PlasmaLlm.MODEL_SWITCH_ANSWER -> {
                val e = switchError
                if (e != null) error(id, e) else reply(id, JsonObject(emptyMap()))
            }
            "_session/steering" -> {
                val e = steerError
                if (e != null) error(id, e) else reply(id, buildJsonObject { put("outcome", steerOutcome) })
                afterSteer(params)
            }
            else -> reply(id, JsonObject(emptyMap()))
        }
    }

    /** After a load's history: its answer, then the turn running in it, then the state, as PlasmaLLM sends them. */
    private fun finishLoad(id: JsonElement?) {
        reply(id, JsonObject(emptyMap()))
        if (runningTurn) notify(PlasmaLlm.TURN, buildJsonObject { put("sessionId", open); put("state", "started") })
        state()
    }

    fun state() = notify(PlasmaLlm.STATE, buildJsonObject {
        put("sessionId", open)
        put("cwd", openCwd)
        put("busy", runningTurn)
        if (takesTablet) put("tabletTools", tabletTools)
    })

    private fun reply(id: JsonElement?, result: JsonObject) = deliver(buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonPrimitive(0))
        put("result", result)
    })

    private fun error(id: JsonElement?, e: RpcError) = deliver(buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonPrimitive(0))
        putJsonObject("error") {
            put("code", e.code)
            put("message", e.message)
            if (e.data != null) put("data", e.data)
        }
    })
}
