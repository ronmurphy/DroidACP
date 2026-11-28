package com.droidacp.core

import com.droidacp.core.acp.HistoryPage
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.acp.Transport
import com.droidacp.core.acp.TransportListener
import com.droidacp.core.chat.AgentController
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.Profile
import com.droidacp.core.chat.ProfileKind
import com.droidacp.core.rpc.obj
import com.droidacp.core.rpc.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A chat opens with its last messages, and earlier pages come on "Load earlier" (PlasmaLLM's companion protocol 22). */
class ShorterHistoryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hosts = CopyOnWriteArrayList<FakeHistoryPlasma>()
    private val host: FakeHistoryPlasma get() = hosts.last()

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        hosts.forEach { it.shutdown() }
    }

    private val laptop = Profile(name = "laptop", kind = ProfileKind.PlasmaLlm, url = "my-laptop", cwd = "")

    private suspend fun connected(protocol: Int = 22, limit: Int? = 10, configure: FakeHistoryPlasma.() -> Unit = {}): AgentController {
        val c = AgentController(scope, "test") { _, listener ->
            FakeHistoryPlasma(listener).apply { this.protocol = protocol }.apply(configure).also { hosts += it }
        }
        c.historyLimit = limit
        c.connect(laptop)
        c.waitFor("the chat") { it.sessionId == "chat-a" && !it.startingSession && !it.replaying }
        return c
    }

    private suspend fun AgentController.waitFor(what: String, check: (ChatState) -> Boolean): ChatState =
        try {
            withTimeout(5_000) { state.first(check) }
        } catch (e: Exception) {
            throw AssertionError("Timed out waiting for $what; state: ${state.value.history}, ${questions(state.value)}", e)
        }

    private fun questions(s: ChatState) = s.items.filterIsInstance<ChatItem.User>().map { it.text }

    private fun asked(): JsonElement? = host.requests.last { it.first == "session/load" }.second.obj("_meta")?.obj("plasmallm")?.get("history")

    @Test
    fun aChatOpensWithItsLastMessagesAndTheLatestState() = runBlocking<Unit> {
        val c = connected(limit = 10)
        assertEquals(JsonPrimitive(10), asked(), "the choice goes with session/load")
        val s = c.state.value
        assertEquals((25..29).map { "q$it" }, questions(s), "the last five turns: ten messages")
        assertEquals(HistoryPage(earlier = 50, before = "c:25"), s.history)
        assertTrue(s.canLoadEarlier)
        assertEquals(listOf("new"), s.commands.map { it.name }, "the latest commands, from before the cut")
    }

    @Test
    fun earlierPagesGoAboveInOrderUntilTheFirstMessage() = runBlocking<Unit> {
        val c = connected(limit = 10)
        c.loadEarlier()
        val two = c.waitFor("the page before") { questions(it).size == 10 }
        assertEquals((20..29).map { "q$it" }, questions(two), "the earlier page goes above, in order")
        assertEquals(HistoryPage(earlier = 40, before = "c:20"), two.history)
        assertFalse(two.loadingEarlier)
        assertEquals(listOf("new"), two.commands.map { it.name }, "an earlier page's old state isn't applied")
        // Each turn: its question, tool call and answer, in place.
        val turn20 = two.items.dropWhile { it !is ChatItem.User }.take(3)
        assertEquals(listOf("q20", "t20", "a20"), turn20.map { label(it) })
        assertEquals(two.items.size, two.items.map { it.key }.toSet().size, "every key stays unique")

        repeat(4) { n ->
            c.loadEarlier()
            c.waitFor("page ${n + 3}") { questions(it).size == 15 + n * 5 }
        }
        val all = c.state.value
        assertEquals((0..29).map { "q$it" }, questions(all))
        assertEquals(HistoryPage(earlier = 0, before = null), all.history)
        assertFalse(all.canLoadEarlier, "nothing left to load")
        assertEquals(all.items.size, all.items.map { it.key }.toSet().size)
        assertEquals(all.items.map { it.key }.sorted(), all.items.map { it.key }, "keys go up the list")

        // The chat goes on below it.
        host.reply("a live one")
        val live = c.waitFor("the live reply") { s -> s.items.any { it is ChatItem.Agent && it.text == "a live one" } }
        assertTrue(live.items.last().let { it is ChatItem.Agent && it.text == "a live one" })
        assertEquals(live.items.size, live.items.map { it.key }.toSet().size)
    }

    @Test
    fun theEntireConversationAndAnOlderPlasmaLlm() = runBlocking<Unit> {
        val all = connected(limit = null)
        assertEquals(JsonPrimitive("all"), asked())
        assertEquals((0..29).map { "q$it" }, questions(all.state.value))
        assertNull(all.state.value.history, "it all came")

        val old = connected(protocol = 21, limit = 10)
        assertNull(asked(), "PlasmaLLM 21 isn't asked")
        assertEquals(30, questions(old.state.value).size)
        assertFalse(old.state.value.canLoadEarlier)
    }

    @Test
    fun aCursorPlasmaLlmNoLongerKnowsOpensTheChatAgain() = runBlocking<Unit> {
        val c = connected(limit = 10)
        host.forgetCursors = true
        val loads = host.requests.count { it.first == "session/load" }
        c.loadEarlier()
        val s = c.waitFor("the chat opened again") { st -> st.items.any { it is ChatItem.Note && "opened again" in it.text } }
        assertEquals(loads + 1, host.requests.count { it.first == "session/load" })
        assertEquals((25..29).map { "q$it" }, questions(s), "from its last messages")
        assertTrue(s.canLoadEarlier)
    }

    @Test
    fun theMetaAndTheAnswers() {
        assertEquals(
            """{"plasmallm":{"openElsewhere":"close","history":50}}""",
            PlasmaLlm.withHistory(PlasmaLlm.openElsewhereMeta("close"), 50).toString(),
            "what the load already asked stays",
        )
        assertEquals("""{"plasmallm":{"history":"all"}}""", PlasmaLlm.withHistory(null, null).toString())
        assertEquals("""{"plasmallm":{"history":100000}}""", PlasmaLlm.withHistory(null, 5_000_000).toString())
        fun parse(s: String) = HistoryPage.parse(Json.parseToJsonElement(s) as JsonObject)
        assertEquals(HistoryPage(110, "3:2214"), parse("""{"earlier":110,"before":"3:2214"}"""))
        assertEquals(HistoryPage(0, null), parse("""{"earlier":0}"""))
        assertEquals(HistoryPage(0, null, 1200), parse("""{"earlier":0,"total":1200}"""))
        assertEquals(HistoryPage(0, null), parse("""{"earlier":0,"before":"x"}"""), "no cursor when nothing's left")
        assertFalse(HistoryPage(5, null).more)
        assertNull(HistoryPage.fromLoad(Json.parseToJsonElement("""{"_meta":{"plasmallm":{"tabId":"t1"}}}""") as JsonObject))
    }

    private fun label(item: ChatItem) = when (item) {
        is ChatItem.User -> item.text
        is ChatItem.Agent -> item.text
        is ChatItem.Tool -> item.call.id
        else -> item.toString()
    }
}

/**
 * A PlasmaLLM with one chat of 30 turns (a question, a tool call, an answer), which sends a
 * device its last messages and earlier pages as protocol 22 does: pages of whole turns, the
 * latest state before the cut, each earlier update marked, and a cursor "c:<first turn>".
 */
class FakeHistoryPlasma(private val listener: TransportListener) : Transport {
    private val executor = Executors.newSingleThreadExecutor()
    val requests = CopyOnWriteArrayList<Pair<String, JsonObject>>()

    @Volatile
    var protocol = 22

    /** `_plasmallm/history` answers not_found, as after the computer opened another chat. */
    @Volatile
    var forgetCursors = false

    private val turns = 30
    private var pageTurns = 5

    fun shutdown() = executor.shutdownNow()

    override fun connect() = executor.execute { listener.onOpen() }

    override fun close() = executor.execute { listener.onClosed("closed", null) }

    override fun send(text: String): Boolean {
        val msg = Json.parseToJsonElement(text) as JsonObject
        executor.execute { handle(msg) }
        return true
    }

    /** A reply typed live in the chat, after it opened. */
    fun reply(text: String) = executor.execute { update(message("agent_message_chunk", text, "live")) }

    private fun handle(msg: JsonObject) {
        val method = msg.str("method") ?: return
        val id = msg["id"]
        val params = msg.obj("params") ?: JsonObject(emptyMap())
        requests += method to params
        when (method) {
            "initialize" -> reply(id, buildJsonObject {
                put("protocolVersion", 1)
                putJsonObject("agentInfo") { put("name", "claude-agent-acp") }
                putJsonObject("agentCapabilities") { put("loadSession", true) }
                put("authMethods", buildJsonArray {})
                putJsonObject("_meta") {
                    putJsonObject("plasmallm") {
                        put("protocol", protocol)
                        put("sessionId", "chat-a")
                        put("cwd", "/home/me/project")
                        put("busy", false)
                    }
                }
            })
            "session/load" -> load(id, params.obj("_meta")?.obj("plasmallm")?.get("history"))
            PlasmaLlm.HISTORY_METHOD -> {
                val before = params.str("before")?.removePrefix("c:")?.toIntOrNull()
                if (forgetCursors || params.str("sessionId") != "chat-a" || before == null || before !in 1..turns) {
                    error(id, "Plasma LLM doesn't know that place in the chat.", PlasmaLlm.Reason.NOT_FOUND)
                    return
                }
                val from = maxOf(0, before - pageTurns)
                // An old state on the way, which the device must not take for the current one.
                update(commands("ancient"), earlier = true)
                for (n in from until before) turn(n, earlier = true)
                reply(id, page(from))
            }
            else -> reply(id, JsonObject(emptyMap()))
        }
    }

    private fun load(id: JsonElement?, history: JsonElement?) {
        val limit = (history as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()
        val all = (history as? JsonPrimitive)?.takeIf { it.isString }?.content == "all"
        if (protocol < PlasmaLlm.HISTORY || limit == null) {
            // As before: the whole chat; "all" adds its total up front and in the answer.
            update(commands("old"), total = if (all && protocol >= PlasmaLlm.HISTORY) turns * 2 else null)
            for (n in 0 until turns) {
                turn(n)
                if (n == 15) update(commands("new"))
            }
            reply(id, if (all && protocol >= PlasmaLlm.HISTORY) loadAnswer(buildJsonObject { put("earlier", 0); put("total", turns * 2) }) else JsonObject(emptyMap()))
            return
        }
        pageTurns = maxOf(1, limit / 2)
        val from = maxOf(0, turns - pageTurns)
        // The latest state from before the cut, then whole turns.
        update(commands(if (from > 15) "new" else "old"))
        for (n in from until turns) {
            turn(n)
            if (n == 15) update(commands("new"))
        }
        reply(id, loadAnswer(page(from)))
    }

    private fun page(from: Int) = buildJsonObject {
        put("earlier", from * 2)
        if (from > 0) put("before", "c:$from")
    }

    private fun loadAnswer(history: JsonObject) = buildJsonObject {
        putJsonObject("_meta") { putJsonObject("plasmallm") { put("history", history); put("tabId", "t1") } }
    }

    private fun turn(n: Int, earlier: Boolean = false) {
        update(message("user_message_chunk", "q$n", "u$n"), earlier)
        update(buildJsonObject { put("sessionUpdate", "tool_call"); put("toolCallId", "t$n"); put("title", "Read $n"); put("status", "in_progress") }, earlier)
        update(buildJsonObject { put("sessionUpdate", "tool_call_update"); put("toolCallId", "t$n"); put("status", "completed") }, earlier)
        update(message("agent_message_chunk", "a$n", "a$n"), earlier)
    }

    private fun message(kind: String, text: String, messageId: String) = buildJsonObject {
        put("sessionUpdate", kind)
        putJsonObject("content") { put("type", "text"); put("text", text) }
        put("messageId", messageId)
    }

    private fun commands(name: String) = buildJsonObject {
        put("sessionUpdate", "available_commands_update")
        put("availableCommands", buildJsonArray { add(buildJsonObject { put("name", name); put("description", name) }) })
    }

    private fun update(update: JsonObject, earlier: Boolean = false, total: Int? = null) {
        val marked = if (!earlier && total == null) {
            update
        } else {
            JsonObject(
                update + ("_meta" to buildJsonObject {
                    putJsonObject("plasmallm") {
                        if (earlier) put("earlier", true)
                        if (total != null) putJsonObject("history") { put("total", total) }
                    }
                }),
            )
        }
        deliver(buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "session/update")
            put("params", buildJsonObject { put("sessionId", "chat-a"); put("update", marked) })
        })
    }

    private fun deliver(msg: JsonObject) = listener.onMessage(msg.toString())

    private fun reply(id: JsonElement?, result: JsonObject) = deliver(buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonPrimitive(0))
        put("result", result)
    })

    private fun error(id: JsonElement?, message: String, reason: String) = deliver(buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonPrimitive(0))
        putJsonObject("error") {
            put("code", -32602)
            put("message", message)
            putJsonObject("data") { putJsonObject("plasmallm") { put("reason", reason) } }
        }
    })
}
