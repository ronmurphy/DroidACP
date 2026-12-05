package com.droidacp.core

import com.droidacp.core.acp.ModelSwitch
import com.droidacp.core.acp.PlasmaEvent
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.chat.ChatDigest
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.Transcript
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The agent's suggested switch of model, as a card (protocol 30, PlasmaLLM's docs/companion-protocol.md). */
class ModelSwitchTest {
    private fun params(state: String = "ask", extra: String = "") = Json.parseToJsonElement(
        """{"sessionId":"chat-a","key":"switch-1","agent":"Claude","model":"claude-sonnet-5-5","effort":"high",
           "target":"Sonnet 5.5 (high)","current":"Opus 5.5","why":"The rest is routine edits.","tokens":122400,
           "state":"$state","outcome":""$extra}""",
    ).jsonObject

    @Test
    fun aCardAsPlasmaLlmSendsIt() {
        val event = PlasmaEvent.parse(PlasmaLlm.MODEL_SWITCH_METHOD, params()) as PlasmaEvent.Switch
        assertFalse(event.earlier)
        val card = event.card
        assertEquals("switch-1", card.key)
        assertEquals("Sonnet 5.5 (high)", card.target)
        assertEquals("Opus 5.5", card.current)
        assertEquals("122k", card.tokensShort)
        assertTrue(card.asks)
        assertFalse(card.cancellable)
        assertFalse(card.final)

        // From an earlier page of the history: marked in the params' _meta.
        val page = buildJsonObject {
            params().forEach { (k, v) -> put(k, v) }
            put("_meta", buildJsonObject { put("plasmallm", buildJsonObject { put("earlier", true) }) })
        }
        assertTrue((PlasmaEvent.parse(PlasmaLlm.MODEL_SWITCH_METHOD, page) as PlasmaEvent.Switch).earlier)
    }

    @Test
    fun whatMayBeMissingOrTooLong() {
        val bare = ModelSwitch.parse(Json.parseToJsonElement("""{"sessionId":"chat-a","key":"k","model":"m","state":"waiting"}""").jsonObject)!!
        assertEquals("m", bare.target, "no target: the model's name")
        assertEquals("", bare.effort)
        assertNull(bare.tokensShort, "tokens 0: no note on the cost")
        assertTrue(bare.cancellable)
        assertEquals("950", bare.copy(tokens = 950).tokensShort)
        assertEquals(400, ModelSwitch.parse(params(extra = ""","why":"${"x".repeat(500)}""""))!!.why.length)
        // No session, key or state: no card.
        for (missing in listOf("sessionId", "key", "state")) {
            assertNull(ModelSwitch.parse(JsonObject(params() - missing)), "without $missing")
        }
        for (state in listOf("done", "kept", "replaced", "failed")) assertTrue(ModelSwitch.parse(params(state))!!.final)
    }

    @Test
    fun theCardIsUpdatedWhereItIs() {
        val ask = ModelSwitch.parse(params())!!
        val one = Transcript.addSwitch(ChatState(), ask)
        val item = one.items.single() as ChatItem.Switch
        val waiting = Transcript.addSwitch(Transcript.addSwitch(one, ask), ask.copy(state = "waiting"))
        assertEquals(1, waiting.items.size, "the same key: in place")
        assertEquals(item.key, waiting.items.single().key)
        assertEquals("waiting", (waiting.items.single() as ChatItem.Switch).card.state)
        assertTrue(Transcript.addSwitch(one, ask) === one, "unchanged: the same state")
        val two = Transcript.addSwitch(waiting, ask.copy(key = "switch-2"))
        assertEquals(listOf("switch-1", "switch-2"), two.items.map { (it as ChatItem.Switch).card.key })
        assertTrue(ChatDigest.rows(two.items).isNotEmpty())
    }
}
