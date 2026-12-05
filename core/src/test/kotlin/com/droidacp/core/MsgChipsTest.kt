package com.droidacp.core

import com.droidacp.core.acp.MsgChips
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `/msg` step 2: the tabs as chips, by the window's rules (plasmaLLM 6b496bf, faa80f3). */
class MsgChipsTest {
    private val names = listOf("plasmaLLM", "plasmaLLM 2", "DroidACP", "web")

    /** Types [text] a character at a time, as the box would see it. */
    private fun type(text: String, start: MsgChips = MsgChips(), from: String = ""): Pair<MsgChips, String> {
        var chips = start
        var box = from
        for (c in text) {
            val (next, left) = chips.absorb(box + c, names)
            chips = next
            box = left
        }
        return chips to box
    }

    @Test
    fun namesTypedAfterMsgBecomeChips() {
        val (chips, box) = type("/msg droidacp web please pull")
        assertEquals(listOf("DroidACP", "web"), chips.tabs)
        assertTrue(chips.typed)
        assertTrue(chips.namesDone)
        assertEquals("please pull", box)
        assertEquals("/msg DroidACP, web: please pull", chips.message(box))
    }

    @Test
    fun theLongestNameFirstAndAColonEndsThem() {
        assertEquals(listOf("plasmaLLM 2") to "", MsgChips().absorb("/msg plasmaLLM 2 ", names).let { it.first.tabs to it.second })
        val (chips, box) = MsgChips().absorb("/msg web: DroidACP finished", names)
        assertEquals(listOf("web"), chips.tabs)
        assertEquals("DroidACP finished", box)
        assertTrue(chips.namesDone)
        // Pasted whole.
        val (pasted, rest) = MsgChips().absorb("/msg plasmaLLM, DroidACP: hi", names)
        assertEquals(listOf("plasmaLLM", "DroidACP"), pasted.tabs)
        assertEquals("hi", rest)
    }

    @Test
    fun aNameBegunIsLeftForTheList() {
        val (chips, box) = MsgChips().absorb("/msg dro", names)
        assertTrue(chips.isEmpty())
        assertEquals("/msg dro", box)
        // With chips: the list offers the others, narrowed by the word begun.
        val (some, left) = type("/msg web p")
        assertEquals("p", left)
        assertEquals(listOf("plasmaLLM", "plasmaLLM 2"), some.offered(left, names))
        assertEquals(listOf("web", "plasmaLLM") to "", some.pick(left, "plasmaLLM").let { it.first.tabs to it.second })
        // Not with the box empty, nor once the message has begun.
        assertNull(some.offered("", names))
        assertNull(type("/msg web hi there").first.offered("there", names))
    }

    @Test
    fun pickingFromTheListWithNoChipsYet() {
        val (chips, box) = MsgChips().pick("/msg dro", "DroidACP")
        assertEquals(listOf("DroidACP"), chips.tabs)
        assertTrue(chips.typed)
        assertEquals("", box)
    }

    @Test
    fun chipsFromToOrAPersonLeaveTheTextAlone() {
        val chips = MsgChips().picked("web")
        assertFalse(chips.typed)
        // A message may start with a tab's name.
        val (same, box) = chips.absorb("DroidACP is done, please pull", names)
        assertEquals(listOf("web"), same.tabs)
        assertEquals("DroidACP is done, please pull", box)
        assertNull(same.offered("Dro", names))
        assertEquals("/msg web: DroidACP is done, please pull", same.message(box))
    }

    @Test
    fun whatSendSends() {
        val chips = MsgChips().picked("web")
        assertNull(chips.message("   "))
        // A command typed in full goes as typed, chips or not.
        assertEquals("/all hello", chips.message("/all hello"))
        assertEquals("/msg DroidACP hi", chips.message("/msg DroidACP hi"))
        assertEquals("hello", MsgChips().message("hello"))
    }

    @Test
    fun theSentLineQuotesOnlyTheMessage() {
        assertEquals("please pull", com.droidacp.core.acp.PlasmaLlm.messageOf("/msg DroidACP, web: please pull", names))
        assertEquals("please pull", com.droidacp.core.acp.PlasmaLlm.messageOf("/msg droidacp please pull", names))
        assertEquals("hello", com.droidacp.core.acp.PlasmaLlm.messageOf("/all hello", names))
        // No tab named: left as typed (PlasmaLLM refuses it anyway).
        assertEquals("/msg nobody hi", com.droidacp.core.acp.PlasmaLlm.messageOf("/msg nobody hi", names))
    }

    @Test
    fun removingAndKeeping() {
        val chips = MsgChips(listOf("web", "DroidACP"), typed = true, namesDone = true)
        assertEquals(listOf("DroidACP"), chips.remove("web").tabs)
        assertEquals(MsgChips(), chips.remove("web").remove("DroidACP"))
        assertEquals(listOf("web"), chips.keepOnly(listOf("web", "plasmaLLM")).tabs)
        assertEquals(MsgChips(), chips.keepOnly(emptyList()))
        assertEquals(chips, MsgChips.fromSaved(chips.toSaved()))
    }
}
