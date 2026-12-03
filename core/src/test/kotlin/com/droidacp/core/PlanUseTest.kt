package com.droidacp.core

import com.droidacp.core.acp.PlanUse
import com.droidacp.core.acp.PlanWindow
import com.droidacp.core.acp.PlasmaEvent
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.acp.SessionUpdate
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.Transcript
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Protocol 28, and Claude's own `_claude/rateLimit`: the plan's use for the usage bar. */
class PlanUseTest {
    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test
    fun plasmaStatesPlanIsRead() {
        val event = PlasmaEvent.parse(
            PlasmaLlm.STATE,
            json("""{"sessionId":"s","plan":{"session":30,"sessionResetsAt":1764800000000,"week":85,"weekResetsAt":1765100000000}}"""),
        ) as PlasmaEvent.State
        assertEquals(PlanUse(PlanWindow(30, 1764800000000), PlanWindow(85, 1765100000000)), event.plan)
        // A window not reported is left out; no plan at all is null.
        assertEquals(PlanUse(week = PlanWindow(85, 0)), PlanUse.parseState(json("""{"week":85}""")))
        assertNull((PlasmaEvent.parse(PlasmaLlm.STATE, json("""{"sessionId":"s"}""")) as PlasmaEvent.State).plan)
    }

    @Test
    fun claudesRateLimitIsReadFromAUsageUpdate() {
        // As Claude's adapter sends it (from PlasmaLLM's log, 2026-12-03).
        val update = SessionUpdate.parse(
            json(
                """{"sessionUpdate":"usage_update","used":60072,"size":1000000,"_meta":{"_claude/rateLimit":{"status":"allowed_warning",
                "resetsAt":1796425200,"rateLimitType":"seven_day","utilization":0.86,"unifiedWindows":{
                "five_hour":{"utilization":0.08,"resetsAt":1796329800,"status":"allowed"},
                "seven_day":{"utilization":0.86,"resetsAt":1796425200,"status":"allowed_warning"}}}}}""",
            ),
        ) as SessionUpdate.Usage
        assertEquals(60072, update.used)
        assertEquals(PlanUse(PlanWindow(8, 1796329800000), PlanWindow(86, 1796425200000)), update.plan)
        assertNull((SessionUpdate.parse(json("""{"sessionUpdate":"usage_update","used":1,"size":2}""")) as SessionUpdate.Usage).plan)
    }

    @Test
    fun aUsageUpdateWithoutThePlanKeepsTheLast() {
        val plan = PlanUse(PlanWindow(8, 1000), PlanWindow(86, 2000))
        var state = Transcript.apply(ChatState(), SessionUpdate.Usage(1, 2, null, null, plan))
        assertEquals(plan, state.plan)
        state = Transcript.apply(state, SessionUpdate.Usage(3, 4, null, null))
        assertEquals(plan, state.plan)
        // A newer one with only the week keeps the session.
        state = Transcript.apply(state, SessionUpdate.Usage(3, 4, null, null, PlanUse(week = PlanWindow(90, 2000))))
        assertEquals(PlanUse(PlanWindow(8, 1000), PlanWindow(90, 2000)), state.plan)
    }

    @Test
    fun aWindowPastItsResetCountsAsZero() {
        val window = PlanWindow(85, resetsAt = 10_000)
        assertEquals(85, window.percentAt(9_999))
        assertEquals(0, window.percentAt(10_000))
        assertEquals(85, PlanWindow(85).percentAt(Long.MAX_VALUE)) // reset time not known
    }
}
