package com.droidacp.core

import com.droidacp.core.acp.MsgQuery
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.acp.PlasmaTab
import com.droidacp.core.acp.SessionUpdate
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.Transcript
import com.droidacp.core.people.PixelPeople
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Protocol 29: `/msg` and `/all` to other tabs. */
class TabMessagesTest {
    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject
    private val names = listOf("plasmaLLM", "plasmaLLM 2", "DroidACP", "web")

    @Test
    fun theNamesAfterMsgAreSuggested() {
        assertEquals(MsgQuery(5, names), PlasmaLlm.msgQuery("/msg ", names))
        assertEquals(MsgQuery(5, listOf("DroidACP")), PlasmaLlm.msgQuery("/msg dr", names))
        // A name already in the list isn't offered again; the next one starts after it.
        assertEquals(MsgQuery(15, listOf("plasmaLLM 2", "DroidACP", "web")), PlasmaLlm.msgQuery("/msg plasmaLLM ", names))
        assertEquals(MsgQuery(15, listOf("DroidACP")), PlasmaLlm.msgQuery("/msg plasmaLLM D", names))
        // Longest first: "plasmaLLM 2" is one name.
        assertEquals(MsgQuery(17, listOf("plasmaLLM", "DroidACP", "web")), PlasmaLlm.msgQuery("/msg plasmaLLM 2 ", names))
        // The message has started: a word that isn't a name, or a colon.
        assertNull(PlasmaLlm.msgQuery("/msg web please pull", names))
        assertNull(PlasmaLlm.msgQuery("/msg web: Kognit finished", names))
        assertNull(PlasmaLlm.msgQuery("/msg web :", names))
        assertNull(PlasmaLlm.msgQuery("/all ", names))
        assertNull(PlasmaLlm.msgQuery("/msg dr", emptyList()))
    }

    @Test
    fun pickingANameReplacesWhatsTyped() {
        val q = PlasmaLlm.msgQuery("/msg plasmaLLM dro", names)!!
        assertEquals("/msg plasmaLLM DroidACP ", q.pick("/msg plasmaLLM dro", "DroidACP"))
    }

    @Test
    fun whatGoesToOtherTabs() {
        assertTrue(PlasmaLlm.isTabMessage("/msg web hi"))
        assertFalse(PlasmaLlm.isTabMessage("/all"))
        assertTrue(PlasmaLlm.isTabMessage("/all please pull"))
        assertFalse(PlasmaLlm.isTabMessage("/allow"))
        assertFalse(PlasmaLlm.isTabMessage("/msg"))
        assertEquals(
            "Sent to plasmaLLM and DroidACP.",
            PlasmaLlm.sentWords(json("""{"plasmallm":{"sent":{"to":["plasmaLLM","DroidACP"],"later":[],"text":"Sent to plasmaLLM and DroidACP."}}}""")),
        )
        assertNull(PlasmaLlm.sentWords(null))
    }

    @Test
    fun aMessageFromAnotherTabIsHeadedWithWhoItWentTo() {
        val tabs = json("""{"tabs":[{"sessionId":"s","cwd":"/x/DroidACP","name":"DroidACP"}]}""")
        assertEquals("DroidACP", PlasmaTab.parseAll(tabs)!!.single().name)

        val update = SessionUpdate.parse(
            json(
                """{"sessionUpdate":"user_message_chunk","content":{"type":"text","text":"[To tabs: plasmaLLM, DroidACP] please pull"},
                "_meta":{"plasmallm":{"to":{"tabs":["plasmaLLM","DroidACP"]}}}}""",
            ),
        ) as SessionUpdate.UserMessageChunk
        assertEquals("plasmaLLM, DroidACP", update.to)
        val item = Transcript.apply(ChatState(), update).items.single() as ChatItem.User
        assertEquals("please pull", item.text)
        assertEquals("plasmaLLM, DroidACP", item.to)

        val all = SessionUpdate.parse(
            json("""{"sessionUpdate":"user_message_chunk","content":{"type":"text","text":"[To all tabs] hi"},"_meta":{"plasmallm":{"to":{"all":true}}}}"""),
        ) as SessionUpdate.UserMessageChunk
        assertEquals("all tabs", all.to)
        // Without the _meta the text is left as it is.
        val plain = SessionUpdate.parse(json("""{"sessionUpdate":"user_message_chunk","content":{"type":"text","text":"[To all tabs] hi"}}"""))
        assertEquals("[To all tabs] hi", (Transcript.apply(ChatState(), plain).items.single() as ChatItem.User).text)
    }

    @Test
    fun theListShowsOnlyEachHeadInOneBox() {
        val people = PixelPeople.default
        val plain = people.defaultLook("/x/alpha", people.agentFor("Claude"), 'A')
        val head = people.head(plain)
        assertEquals(PixelPeople.HEAD_WIDTH to PixelPeople.HEAD_HEIGHT, head.width to head.height)
        assertTrue(head.pixels.count { it ushr 24 != 0 } > 50) // a face, not an empty box
        // The widest and tallest things worn on the head fit inside it: nothing is cut off.
        for (worn in listOf("antlers", "earmuffs", "crown", "beanie")) {
            val look = plain.copy(accessories = listOf(worn))
            val whole = people.render("idle", look)
            val inHead = people.head(look).pixels.count { it ushr 24 != 0 }
            val headOnly = people.head(plain).pixels.count { it ushr 24 != 0 }
            assertTrue(inHead > headOnly, "$worn shows on the head")
            assertTrue(whole.width == PixelPeople.SIZE)
        }
    }
}
