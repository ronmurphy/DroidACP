package com.droidacp.core.acp

import com.droidacp.core.rpc.double
import com.droidacp.core.rpc.obj
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

/**
 * One window of the Claude plan's use: [percent] used (100 at the limit, more past it) until
 * [resetsAt] (ms since the epoch; 0 when not known).
 */
data class PlanWindow(val percent: Int, val resetsAt: Long = 0) {
    /** Past its reset the figure is out of date until the next Claude reply, so it counts as 0 then. */
    fun percentAt(now: Long): Int = if (resetsAt in 1..now) 0 else percent
}

/**
 * The Claude plan's use, the whole account's (as claude.ai's usage page shows it): the 5-hour
 * [session] and the [week]. It comes from PlasmaLLM's `_plasmallm/state` (`plan`, protocol 28),
 * or from a Claude reply's `usage_update` (`_meta["_claude/rateLimit"]`), with any Claude agent.
 * A window not reported is null.
 */
data class PlanUse(val session: PlanWindow? = null, val week: PlanWindow? = null) {
    /** This, with each window [newer] has replacing ours. */
    fun merge(newer: PlanUse?): PlanUse = if (newer == null) this else PlanUse(newer.session ?: session, newer.week ?: week)

    companion object {
        /** From `_plasmallm/state`'s `plan` (protocol 28): percents, and reset times in ms. */
        fun parseState(o: JsonObject?): PlanUse? {
            if (o == null) return null
            fun window(key: String) = o.double(key)?.let { PlanWindow(it.roundToInt(), o.double(key + "ResetsAt")?.toLong() ?: 0) }
            return PlanUse(window("session"), window("week")).takeIf { it.session != null || it.week != null }
        }

        /** From a `usage_update`'s `_meta["_claude/rateLimit"]`: fractions, and reset times in seconds. */
        fun parseRateLimit(o: JsonObject?): PlanUse? {
            val windows = o?.obj("unifiedWindows") ?: return null
            fun window(key: String) = windows.obj(key)?.let { w ->
                w.double("utilization")?.let { PlanWindow((it * 100).roundToInt(), w.double("resetsAt")?.let { s -> (s * 1000).toLong() } ?: 0) }
            }
            return PlanUse(window("five_hour"), window("seven_day")).takeIf { it.session != null || it.week != null }
        }
    }
}
