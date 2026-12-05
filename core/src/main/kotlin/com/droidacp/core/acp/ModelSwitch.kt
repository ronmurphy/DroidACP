package com.droidacp.core.acp

import com.droidacp.core.rpc.long
import com.droidacp.core.rpc.str
import kotlinx.serialization.json.JsonObject

/**
 * The agent's suggested switch of model, as a card (protocol 30, `_plasmallm/model_switch`):
 * PlasmaLLM sends it when the card is added and on every change of [state]. [target] and
 * [current] are shown as given; [outcome] is PlasmaLLM's own words for a final state.
 */
data class ModelSwitch(
    val sessionId: String,
    val key: String,
    val agent: String,
    val model: String,
    val effort: String,
    val target: String,
    val current: String,
    val why: String,
    val tokens: Long,
    val state: String,
    val outcome: String,
) {
    /** The three buttons: compact now and switch, switch at the next compaction, keep. */
    val asks: Boolean get() = state == ASK

    /** Chosen "later": a Cancel answers `keep`. */
    val cancellable: Boolean get() = state == WAITING

    val final: Boolean get() = state in FINAL

    /** "122k" for the note on switching now; null when unknown (0). */
    val tokensShort: String? get() = when {
        tokens <= 0 -> null
        tokens < 1000 -> tokens.toString()
        else -> "${(tokens + 500) / 1000}k"
    }

    companion object {
        const val ASK = "ask"
        const val COMPACTING = "compacting"
        const val WAITING = "waiting"
        const val SWITCHING = "switching"
        val FINAL = setOf("done", "kept", "replaced", "failed")

        /** The answers: `now` and `later` at [ASK], `keep` there or at [WAITING]. */
        const val NOW = "now"
        const val LATER = "later"
        const val KEEP = "keep"

        fun parse(params: JsonObject): ModelSwitch? {
            val sessionId = params.str("sessionId")?.takeIf { it.isNotEmpty() } ?: return null
            val key = params.str("key")?.takeIf { it.isNotEmpty() } ?: return null
            val state = params.str("state")?.takeIf { it.isNotEmpty() } ?: return null
            val model = params.str("model").orEmpty()
            return ModelSwitch(
                sessionId = sessionId,
                key = key,
                agent = params.str("agent").orEmpty(),
                model = model,
                effort = params.str("effort").orEmpty(),
                target = params.str("target")?.takeIf { it.isNotEmpty() } ?: model,
                current = params.str("current").orEmpty(),
                why = params.str("why").orEmpty().take(400),
                tokens = params.long("tokens") ?: 0,
                state = state,
                outcome = params.str("outcome").orEmpty(),
            )
        }
    }
}
