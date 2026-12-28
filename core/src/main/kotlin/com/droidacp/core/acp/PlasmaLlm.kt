package com.droidacp.core.acp

import com.droidacp.core.rpc.RpcException
import com.droidacp.core.rpc.arr
import com.droidacp.core.rpc.bool
import com.droidacp.core.rpc.long
import com.droidacp.core.rpc.obj
import com.droidacp.core.rpc.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * DroidACP's side of PlasmaLLM's companion protocol.
 *
 * PlasmaLLM is a desktop ACP client (Qt, for KDE Plasma). Its "Phone access" lets
 * DroidACP join the chat open on the computer, as a second screen: plain ACP over a
 * WebSocket, like `acp-bridge.js`, plus a few extensions whose names start with
 * `_plasmallm/`. The protocol is written down in PlasmaLLM's
 * `docs/companion-protocol.md`; this file follows its version [PROTOCOL].
 *
 * Everything here is optional: when the other end doesn't send `_meta.plasmallm`,
 * it isn't PlasmaLLM, and DroidACP talks plain ACP.
 */
object PlasmaLlm {
    /**
     * The companion protocol version DroidACP speaks: the highest whose additions it
     * understands. From 2, PlasmaLLM lets it offer this tablet's tools (see [TABLET_UNAVAILABLE]);
     * 3 to 7 added only things PlasmaLLM sends every client, which DroidACP handles; 8, the
     * tabs' chats in `_plasmallm/state` ([PlasmaTab]); 9, what each tab's agent is doing; 10,
     * the look each agent chose for its Pixel Person ([PlasmaPerson]); 11, its shirt colour; 12,
     * a tablet call names the tab that made it, which may be a back tab; 13, `session/cancel`
     * stops any tab's turn ([CANCEL_ANY_TAB]); 14, the shared folder: PlasmaLLM's file tools
     * send their chunks through this tablet, and `_plasmallm/tool_progress` comes ([FILES]); 15,
     * other agents than Claude, one per tab: the list ([PlasmaAgent]), a new tab with one
     * ([newTabMeta]), `show_tab` and `close_tab`, and each tab's `agentId` and `tabId` ([AGENTS]);
     * 16, a tool's pictures in its content, which needed nothing here; 17, a project folder's
     * to-do list, read only ([TODO]); 18, pictures on the laptop sent as pictures, which needed
     * nothing here either; 19, the break room: each tab's `onBreak`, set with [BREAK_METHOD]
     * ([BREAK]); 20, more clothes: a person's `bottom` and `bottomcolor` ([PlasmaPerson]) and
     * holiday accessories; 21, PlasmaLLM's own "Always allow … in this chat" option in a
     * permission request (shown like any other) and agents like Antigravity, whose tools are
     * titled "Run mcp_<server>_<tool>" ([com.droidacp.core.chat.ToolNames]); 22, a shorter
     * history: a chat opens with its last messages, and earlier pages come when asked ([HISTORY]);
     * 23, a message while the agent works ([STEERING]); 24, blast_radius's card, with "Not a
     * problem" ([BLAST]); 25, each device follows its own tab ([OWN_TAB]); 26, each Claude tab's
     * prompt cache, for the meter on its person's bar ([PlasmaCache]); 27, a compacted chat's cache
     * as cold, which needed nothing here; 28, the Claude plan's use for the usage bar ([PlanUse]);
     * 29, `/msg` and `/all` to other tabs, and tabs' names ([TAB_MESSAGES]); 30, the agent's
     * suggested switch of model, as a card ([MODEL_SWITCH]).
     */
    const val PROTOCOL = 30

    /** PlasmaLLM takes a tablet from a companion (protocol 2): `mcp/message` and the rest. */
    const val TABLET_PROTOCOL = 2

    /** `session/cancel` with any tab's chat stops that tab's turn (protocol 13); before, only the front tab's. */
    const val CANCEL_ANY_TAB = 13

    /**
     * PlasmaLLM sends the shared folder's chunk calls (`folder_*`) only to a tablet whose
     * companion says this or later, and `_plasmallm/tool_progress` only to such connections:
     * those following the chat, and the tablet's whichever chat it follows (protocol 14).
     */
    const val FILES = 14

    /**
     * Other agents than Claude, one per tab (protocol 15): `_plasmallm/agents` lists them,
     * `session/new` with [newTabMeta] opens a tab with one, [SHOW_TAB] and [CLOSE_TAB] act on
     * a tab by its `tabId`.
     */
    const val AGENTS = 15

    const val AGENTS_METHOD = "_plasmallm/agents"

    /**
     * A project folder's to-do list, TASKLIST.md, as PlasmaLLM's To do tab reads it (protocol
     * 17): [TODO_METHOD] answers it ([TodoList]), and [TODO_CHANGED] says when a folder's list
     * this device read has changed. Read only, for now.
     */
    const val TODO = 17
    const val TODO_METHOD = "_plasmallm/todo"
    const val TODO_CHANGED = "_plasmallm/todo_changed"

    /**
     * The break room at the end of the people strip (protocol 19): a tab's `onBreak` says its
     * person is in there, and [BREAK_METHOD] `{tabId, onBreak}` sends it there or back. Only
     * where the person is shown: its agent goes on working. PlasmaLLM keeps it across restarts,
     * brings a tab back by itself when it asks for approval or comes to the front, and sends
     * every device a new state after each change.
     */
    const val BREAK = 19
    const val BREAK_METHOD = "_plasmallm/break"
    const val SHOW_TAB = "_plasmallm/show_tab"
    const val CLOSE_TAB = "_plasmallm/close_tab"

    /**
     * A shorter history (protocol 22): `session/load` with [withHistory] gets the chat's last
     * messages, whole turns, after the latest state from before them, and its answer says how
     * many came earlier ([HistoryPage]). [HISTORY_METHOD] `{sessionId, before}` sends the page
     * before, each update marked `earlier`, then answers the same way. Asking for the entire
     * conversation gets it as before, with its total up front for "Opening the chat… 340 of 1,200".
     */
    const val HISTORY = 22
    const val HISTORY_METHOD = "_plasmallm/history"

    /**
     * A message while the agent works (protocol 23): `_session/steering` `{sessionId, prompt}`,
     * ACP's own, sent while the chat's turn runs, answers a [SteerOutcome]. Such a message shows
     * on every screen but the sender's, its `user_message_chunk`s marked `steered`, live and in
     * the history; one that waited for the turn's end goes as an ordinary prompt, unmarked.
     */
    const val STEERING = 23

    /**
     * What blast_radius found after a turn, as a card (protocol 24): [BLAST_METHOD] brings it
     * ([BlastReport.parse]), [BLAST_NOT_A_PROBLEM] `{sessionId, key, notAProblem}` marks a finding
     * as not a problem (or takes that back) in its project folder, and [BLAST_MARKED] tells every
     * device of a mark, made anywhere. Before 24, the card is read from PlasmaLLM's message to the
     * agent ([BlastReport.fromMessage]), without "Not a problem".
     */
    const val BLAST = 24
    const val BLAST_METHOD = "_plasmallm/blast"
    const val BLAST_NOT_A_PROBLEM = "_plasmallm/blast_not_a_problem"
    const val BLAST_MARKED = "_plasmallm/blast_marked"

    /**
     * The agent's suggested switch of model, as a card (protocol 30): [MODEL_SWITCH_METHOD]
     * brings it on every change of its state ([ModelSwitch.parse]), and [MODEL_SWITCH_ANSWER]
     * `{sessionId, key, choice}` answers it as the window's buttons do (`not_pending`: it no
     * longer takes that answer, so the device just shows the state it last got).
     */
    const val MODEL_SWITCH = 30
    const val MODEL_SWITCH_METHOD = "_plasmallm/model_switch"
    const val MODEL_SWITCH_ANSWER = "_plasmallm/model_switch_answer"

    /**
     * Each device follows its own tab (protocol 25; PlasmaLLM's docs/device-own-tab.md, the
     * user's wish of 2026-12-02 to watch one chat on the laptop and another on the phone).
     * Opening a chat here never moves the laptop's front tab, and the laptop changing tabs never
     * moves this screen. `_plasmallm/state` is this device's: its `sessionId`, `cwd`, `title` and
     * `busy` are its own tab's, [PlasmaChat.tabId] names that tab, `tabs[].front` stays the
     * laptop's front tab and `tabs[].devices` counts each tab's devices. A chat no tab has opens
     * in this device's tab when nobody else uses it, else in a new tab in the back
     * ([SessionSetup.newTab]); a load carries the chat's agent ([newTabMeta]) when it isn't the
     * tab's. Every tab's turns come, with their `tabId`, and the tablet's connection hears each
     * person's message in a chat it doesn't show ([PERSON_MESSAGE]), for the 🛑 hold. Only when
     * both ends say 25; an older PlasmaLLM keeps devices on its front tab.
     */
    const val OWN_TAB = 25

    /**
     * `/msg tab… message` and `/all message` (protocol 29): a phone's session/prompt starting so
     * goes to the named tabs (or all), not to this tab's agent, sent always as a session/prompt,
     * also while this tab works. PlasmaLLM answers at once with `end_turn` and
     * `_meta.plasmallm.sent = {to, later, text}` ([sentWords]), or an error (`unknown_tab`,
     * `invalid_params`). Each tab that gets it has it as the user's message, with
     * `_meta.plasmallm.to` ([toWords]) and its text starting "[To all tabs] " or
     * "[To tabs: …] " for the agent. Names after /msg are the tabs' `name`s,
     * matched case-insensitively, longest first; a colon ends the list ([msgQuery]).
     */
    const val TAB_MESSAGES = 29

    /** A message for other tabs (protocol 29): `/msg …` or `/all …`. */
    fun isTabMessage(text: String): Boolean = text.startsWith("/msg ") || text.startsWith("/all ")

    /**
     * The message itself of a `/msg …` or `/all …` [text], without the command and the tabs'
     * names ([names], as PlasmaLLM reads them), for the "Sent to…" line's quote.
     */
    fun messageOf(text: String, names: List<String>): String = when {
        text.startsWith("/all ") -> text.removePrefix("/all ").trimStart()
        else -> MsgChips().absorb(text, names).let { (chips, rest) -> if (chips.isEmpty()) text else rest }
    }

    /** The "Sent to…" line from a session/prompt result's `_meta.plasmallm.sent`. */
    fun sentWords(meta: JsonObject?): String? = meta?.obj("plasmallm")?.obj("sent")?.str("text")?.takeIf { it.isNotBlank() }

    /** "all tabs" or "plasmaLLM, DroidACP", from a user_message_chunk's `_meta.plasmallm.to`. */
    fun toWords(meta: JsonObject?): String? {
        val to = meta?.obj("plasmallm")?.obj("to") ?: return null
        if (to.bool("all") == true) return "all tabs"
        return to.arr("tabs")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { n -> n.isNotBlank() } }?.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    /** The text without the "[To all tabs] " or "[To tabs: …] " PlasmaLLM puts before it for the agent. */
    fun withoutToPrefix(text: String): String =
        if (text.startsWith("[To ")) text.indexOf("] ").let { if (it < 0) text else text.substring(it + 2) } else text

    /**
     * What's being typed after `/msg ` in [text]: where the name being typed starts, and the
     * names of [names] it may be, not yet in the list. Null when it isn't a /msg, or the
     * message itself has started (a colon, or a word that isn't the start of a name).
     */
    fun msgQuery(text: String, names: List<String>): MsgQuery? {
        if (!text.startsWith("/msg ") || '\n' in text) return null
        val longestFirst = names.distinct().sortedByDescending { it.length }
        val chosen = mutableSetOf<String>()
        var i = 5
        while (true) {
            while (i < text.length && text[i] == ' ') i++
            val rest = text.substring(i)
            if (rest.startsWith(":")) return null
            val whole = longestFirst.firstOrNull { n ->
                n !in chosen && rest.startsWith(n, ignoreCase = true) && rest.length > n.length && (rest[n.length] == ' ' || rest[n.length] == ':')
            } ?: break
            chosen += whole
            i += whole.length
            if (text[i] == ':') return null
        }
        val query = text.substring(i)
        val matches = names.distinct().filter { it !in chosen && it.startsWith(query, ignoreCase = true) && !it.equals(query, ignoreCase = true) }
        return if (matches.isEmpty()) null else MsgQuery(i, matches)
    }
    const val PERSON_MESSAGE = "_plasmallm/person_message"

    /** How many messages a chat opens with unless the user chose otherwise. */
    const val DEFAULT_HISTORY = 50

    /** The default agent's id in `_plasmallm/agents`: Claude, which every tab ran before protocol 15. */
    const val CLAUDE = "claude-acp"

    /** PlasmaLLM's phone access listens here unless the user changed it (the bridge uses 8765). */
    const val DEFAULT_PORT = 8766

    const val STATE = "_plasmallm/state"
    const val TURN = "_plasmallm/turn"
    const val PERMISSION_RESOLVED = "_plasmallm/permission_resolved"

    /** A permission request for a tablet action this device offered, asked on the others instead (protocol 2). */
    const val PERMISSION_ELSEWHERE = "_plasmallm/permission_elsewhere"

    /** Progress of one of PlasmaLLM's own tool calls, such as a file copied to or from the tablet (plan P11). */
    const val TOOL_PROGRESS = "_plasmallm/tool_progress"

    /** PlasmaLLM's request carrying one MCP message for the tablet this device offered (protocol 2). */
    const val MCP_MESSAGE = "mcp/message"

    /**
     * An `mcp/message` error: the tablet isn't reachable (TabDesk isn't installed, connected
     * or compatible, the relay is off on this device, or another serverId). PlasmaLLM tells
     * the agent "The tablet isn't available right now: " and the message.
     */
    const val TABLET_UNAVAILABLE = -33001

    /** An `mcp/message` error: the call failed on the way, without an MCP answer. */
    const val TABLET_FAILED = -33002

    /** Why PlasmaLLM refused a request: `error.data.plasmallm.reason`. */
    object Reason {
        const val NOT_OPEN_CHAT = "not_open_chat"
        const val BUSY = "busy"
        const val NO_CHAT = "no_chat"
        const val OPEN_FAILED = "open_failed"

        /**
         * A load or resume of a chat that isn't in the agent's list for that folder. The
         * computer stays on its chat, and `sessionId` names the chat asked for, not one
         * opened instead.
         */
        const val NOT_FOUND = "not_found"

        /**
         * A load or resume of a chat another Claude on the computer has open (in a terminal,
         * say). The computer stays on its chat, which `sessionId` names; `requested` is the
         * chat asked for, and `elsewhere` says where it's open. Retried with
         * [openElsewhereMeta], it closes that Claude first or opens the chat anyway.
         */
        const val OPEN_ELSEWHERE = "open_elsewhere"

        /** The retry said "close", and the other Claude didn't. Same data as [OPEN_ELSEWHERE]. */
        const val CLOSE_FAILED = "close_failed"
        const val SIGN_IN_NEEDED = "sign_in_needed"
        const val AGENT_NOT_RUNNING = "agent_not_running"
        const val NO_FOLDER = "no_folder"
        const val STILL_OPENING = "still_opening"
        const val TURN_ERROR = "turn_error"

        /** A new tab with an agent that isn't in `_plasmallm/agents` (protocol 15). */
        const val UNKNOWN_AGENT = "unknown_agent"

        /** A new tab with an agent that can't start now (`ready: false`); the message says why. */
        const val AGENT_UNAVAILABLE = "agent_unavailable"

        /** The Plasma widget, which has no tabs. */
        const val UNSUPPORTED = "unsupported"

        /** `show_tab`, `close_tab` or `break` with a `tabId` no tab has. */
        const val NO_TAB = "no_tab"

        /** `close_tab` of the window's last tab, which stays open. */
        const val LAST_TAB = "last_tab"

        /** The window didn't close the tab. */
        const val TAB_NOT_CLOSED = "tab_not_closed"

        /** A to-do list over PlasmaLLM's cap for devices (256 KB), protocol 17. */
        const val TOO_BIG = "too_big"

        /** A TASKLIST.md that's there but couldn't be read, protocol 17. */
        const val UNREADABLE = "unreadable"
    }

    /**
     * Why PlasmaLLM didn't take a message, in words for the user, when the reason means
     * the agent never got it (so it can be offered again). Null for any other error.
     */
    fun refusedPrompt(reason: String?): String? = when (reason) {
        Reason.NOT_OPEN_CHAT -> "PlasmaLLM had moved to another chat."
        Reason.BUSY -> "PlasmaLLM was already working on a message."
        Reason.NO_CHAT -> "PlasmaLLM had no chat open."
        Reason.SIGN_IN_NEEDED -> "The agent needs you to sign in, on the computer."
        Reason.AGENT_NOT_RUNNING -> "PlasmaLLM's agent isn't running."
        Reason.STILL_OPENING -> "PlasmaLLM was still opening the chat."
        else -> null
    }

    /**
     * The WebSocket address for what the user typed: a computer name as the
     * Tailscale app lists it (`my-laptop`), an address (`100.101.102.103`), either
     * with a port (`my-laptop:9000`), or a full `ws://` / `wss://` URL.
     */
    fun url(host: String): String {
        val h = host.trim().trimEnd('/')
        if (h.startsWith("ws://", ignoreCase = true) || h.startsWith("wss://", ignoreCase = true)) return h
        val bare = h.removePrefix("http://").removePrefix("https://")
        val withPort = when {
            // [fd7a::1] or [fd7a::1]:9000
            bare.startsWith("[") -> if (Regex("^\\[.*]:\\d+$").matches(bare)) bare else "$bare:$DEFAULT_PORT"
            // fd7a::1 (an IPv6 address without brackets)
            bare.count { it == ':' } > 1 -> "[$bare]:$DEFAULT_PORT"
            bare.contains(':') -> bare
            else -> "$bare:$DEFAULT_PORT"
        }
        return "ws://$withPort"
    }

    /** The `_meta` of DroidACP's `initialize` params: "I am a companion, speaking this version." */
    fun initializeMeta(): JsonObject = buildJsonObject {
        putJsonObject("plasmallm") { put("protocol", PROTOCOL) }
    }

    /**
     * PlasmaLLM (protocol 4, tabs) answered a prompt `cancelled` only because another tab came
     * to the front: the turn goes on in its tab, and this device stopped following it.
     */
    fun stillRunning(promptMeta: JsonObject?): Boolean = promptMeta?.obj("plasmallm")?.bool("stillRunning") == true

    /**
     * The messageId PlasmaLLM (protocol 7) gives the agent's answer to the `/remote-control`
     * command ("Remote Control is active…", "…is off."), new for each command. Shown as a
     * note, as PlasmaLLM shows it, not as a reply.
     */
    const val REMOTE_CONTROL_MESSAGE = "plasmallm-remote-control-"

    /**
     * A prompt PlasmaLLM wrote to deliver notes between its tabs' agents: they talk to
     * each other this way, and the notes aren't for the user, so devices don't show them.
     */
    fun isAgentNote(text: String): Boolean = text.startsWith("[Note from ") || text.startsWith("[Notes from ")

    /**
     * The `_meta` of a `session/resume` that only declares the tablet on a connection already
     * open (protocol 2): no history, and PlasmaLLM never opens another chat for it.
     */
    fun declareOnlyMeta(): JsonObject = buildJsonObject {
        putJsonObject("plasmallm") { put("declareOnly", true) }
    }

    /** The `_meta` of a `session/new` that opens a new tab with [agentId] (protocol 15), in front. */
    fun newTabMeta(agentId: String): JsonObject = buildJsonObject {
        putJsonObject("plasmallm") { put("agent", agentId) }
    }

    /** The `_meta` of a load retried after [Reason.OPEN_ELSEWHERE]: what to do about the other Claude. */
    fun openElsewhereMeta(choice: String): JsonObject = buildJsonObject {
        putJsonObject("plasmallm") { put("openElsewhere", choice) }
    }

    /**
     * [meta] for a `session/load`, asking for the last [limit] messages (protocol 22), or the
     * entire conversation when [limit] is null. What [meta] already asks stays.
     */
    fun withHistory(meta: JsonObject?, limit: Int?): JsonObject {
        val history = if (limit == null) JsonPrimitive("all") else JsonPrimitive(limit.coerceIn(1, 100_000))
        val plasmallm = meta?.obj("plasmallm").orEmpty() + ("history" to history)
        return JsonObject(meta.orEmpty() + ("plasmallm" to JsonObject(plasmallm)))
    }
}


/**
 * PlasmaLLM's own messages to the agent, known by how they start ([prefix]), as its window knows
 * them (docs/companion-protocol.md, "How PlasmaLLM shows its own messages"): shown with its
 * "Plasma LLM" badge, never as the user's, even when they went in while the agent worked.
 * [folded] ones are one line ([line]) that opens on a tap: its warnings past 80% (the chat's
 * context, the Claude plan's 5-hour session or week) and that Linux stopped a program of the
 * agent's for its memory (from 2026-12-28; after the others when due together), the code map's answer to the agent's second
 * search for a name, and the tour an agent new to the project gets. The rest (a wake-up, the
 * message after restart_app, the scheduled restart's) show whole, "sent automatically".
 * blast_radius's is [BlastReport]'s, with its own card.
 */
enum class PlasmaNote(val prefix: String, val folded: Boolean = true) {
    CONTEXT("[From Plasma LLM] This chat's context is at about "),
    PLAN("[From Plasma LLM] The Claude plan's "),
    MEMORY("[From Plasma LLM] Linux stopped a program "),
    SEARCH("[From Plasma LLM] You searched for "),
    TOUR("[Welcome to Plasma LLM] "),
    WAKE("Plasma LLM woke you, as you asked with wake_me", folded = false),
    RESTART("Plasma LLM restarted, as you asked with restart_app", folded = false),
    // Last, as the others start the same way: the rest of its messages.
    OTHER("[From Plasma LLM] ", folded = false),
    ;

    /** The folded line after the badge, as the window has it ("told the agent: this chat is 92% full"); null if it isn't folded. */
    fun line(text: String): String? = when (this) {
        CONTEXT, PLAN, MEMORY -> usageLine(text)
        SEARCH -> searchLine(text)
        TOUR -> "gave the agent a short tour"
        WAKE, RESTART, OTHER -> null
    }

    /** Its words, without the "[From Plasma LLM] " or "[Welcome to Plasma LLM] " it starts with. */
    fun body(text: String): String = (if (this == TOUR) text.removePrefix(prefix) else text.removePrefix(OTHER.prefix)).trim()

    companion object {
        // As PlasmaLLM's window reads them (usageFacts in its utils.js).
        private val chatShare = Regex("This chat's context is at about \\S+ tokens, (\\d+)% of the way to ")
        private val planShare = Regex("The Claude plan's (.+?) is at (\\d+)%")
        private const val MEMORY_STOP = "Linux stopped a program "

        // The code map's answer, as the window reads it (searchFacts in its utils.js): "`save_store`
        // (def) is defined at store.py:1-2 and used 3 times in 2 files: app.py, cli.py (by name)."
        private val searchName = Regex("`([^`]+)` \\(")
        private val definedAt = Regex("is defined at (\\S+?):(\\d+)")
        private val definedTimes = Regex("is defined (\\d+) times")
        private val usedIn = Regex("used (\\d+) times? in (\\d+) files?")
        private val namedIn = Regex("never called but named in (\\d+) files?")

        /** Which of PlasmaLLM's messages [text] is, if it's one; not blast_radius's, which has its own. */
        fun of(text: String): PlasmaNote? =
            if (BlastReport.isMessage(text)) null else entries.firstOrNull { text.startsWith(it.prefix) }

        /**
         * The line for the chat's digest and the home screen's widget, where there's no badge:
         * "Plasma LLM told the agent: this chat is 84% full · the plan's 5-hour session is at 85%",
         * or for one shown whole, its words.
         */
        fun title(text: String): String {
            val note = of(text) ?: return text.trim()
            val line = note.line(text) ?: return note.body(text)
            return if (note == SEARCH) "Plasma LLM gave the agent $line" else "Plasma LLM $line"
        }

        /** The chat's share, then each of the plan's windows, then a program stopped for its memory: all that one message has. */
        private fun usageLine(text: String): String {
            val facts = buildList {
                chatShare.find(text)?.let { add("this chat is ${it.groupValues[1]}% full") }
                planShare.findAll(text).forEach { add("the plan's ${it.groupValues[1]} is at ${it.groupValues[2]}%") }
                if (MEMORY_STOP in text) add("a program ran out of memory and was stopped")
            }
            return if (facts.isEmpty()) "told the agent about its usage" else "told the agent: " + facts.joinToString(" · ")
        }

        /** "code_map's answer: save_store · store.py:1 · 3 uses in 2 files", as the window folds it. */
        private fun searchLine(text: String): String {
            val name = searchName.find(text)?.groupValues?.get(1) ?: return "gave the agent the code map's answer"
            val facts = mutableListOf(name)
            val one = definedAt.find(text)
            val several = definedTimes.find(text)?.groupValues?.get(1)?.toInt()
            when {
                one != null -> facts += one.groupValues[1].substringAfterLast('/') + ":" + one.groupValues[2]
                several != null && several > 0 -> facts += if (several == 1) "defined once" else "defined $several times"
            }
            val used = usedIn.find(text)
            val named = namedIn.find(text)?.groupValues?.get(1)?.toInt()
            when {
                used != null -> {
                    val (uses, files) = used.groupValues.drop(1).map { it.toInt() }
                    if (uses > 0) facts += (if (uses == 1) "1 use" else "$uses uses") + " " + (if (files == 1) "in 1 file" else "in $files files")
                }
                named != null && named > 0 -> facts += if (named == 1) "named in 1 file" else "named in $named files"
                "used nowhere else" in text -> facts += "no other uses"
            }
            return "code_map's answer: " + facts.joinToString(" · ")
        }
    }
}
/**
 * Where a shortened history stands (protocol 22): [earlier] messages come before the first one
 * shown, and [before] is the cursor that asks for them (only echoed back, never read). [total]:
 * the number of messages, when the entire conversation was asked for.
 */
data class HistoryPage(val earlier: Int, val before: String?, val total: Int? = null) {
    /** There are earlier messages to load. */
    val more: Boolean get() = earlier > 0 && before != null

    companion object {
        /** From a `session/load` answer's `_meta.plasmallm.history`; null when PlasmaLLM didn't say. */
        fun fromLoad(result: JsonObject?): HistoryPage? = result?.obj("_meta")?.obj("plasmallm")?.obj("history")?.let(::parse)

        /** `{earlier, before, total}`, as in a load's answer and [PlasmaLlm.HISTORY_METHOD]'s. */
        fun parse(o: JsonObject): HistoryPage {
            val earlier = o.long("earlier")?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0
            return HistoryPage(
                earlier = earlier,
                before = o.str("before")?.takeIf { it.isNotEmpty() && earlier > 0 },
                total = o.long("total")?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt(),
            )
        }
    }
}

/** What the user chose to do about a chat another Claude has open ([PlasmaLlm.Reason.OPEN_ELSEWHERE]). */
enum class OpenElsewhereChoice(val wire: String?) {
    /** End the other Claude (PlasmaLLM does, only while it's idle), then open the chat here. */
    CLOSE("close"),

    /** Open it here too: two Claudes on one chat, each blind to what the other says. */
    ANYWAY("anyway"),

    /** Ask again as before, e.g. once the other Claude has finished its work. */
    RETRY(null),
}

/**
 * PlasmaLLM didn't open [sessionId] (in [cwd]) because another Claude has it open, or
 * ([closeFailed]) because it was asked to close that Claude and it didn't. The computer
 * stayed on its own chat.
 */
data class OpenElsewhere(
    val sessionId: String,
    val cwd: String,
    /** The other Claude's name, as other sessions see it ("DroidACP"). */
    val name: String?,
    /** It's working, so it can't be closed, and opening the chat here too would fork it. */
    val busy: Boolean,
    val tmuxWindow: String?,
    /** The Claude app can reach it too (it runs with Remote Control). */
    val remoteControl: Boolean,
    val closeFailed: Boolean,
) {
    /** "“DroidACP” has this chat open in tmux window 3", and what's going on there, in words for the user. */
    val summary: String
        get() {
            val who = name?.let { "“$it”" } ?: "Another Claude"
            val place = tmuxWindow?.let { "in tmux window $it" } ?: "on the computer"
            val app = if (remoteControl) " The Claude app can reach it too." else ""
            return when {
                closeFailed -> "$who ($place) didn't close. Close it there (/exit), then try again."
                busy -> "$who has this chat open $place, and it's working right now. Try again when it's finished.$app"
                else -> "$who has this chat open $place, and it's idle.$app"
            }
        }

    companion object {
        /** Null unless [e] is PlasmaLLM's open_elsewhere or close_failed. */
        fun parse(e: RpcException, sessionId: String, cwd: String): OpenElsewhere? {
            val p = (e.data as? JsonObject)?.obj("plasmallm") ?: return null
            val reason = p.str("reason")
            if (reason != PlasmaLlm.Reason.OPEN_ELSEWHERE && reason != PlasmaLlm.Reason.CLOSE_FAILED) return null
            val where = p.obj("elsewhere")
            return OpenElsewhere(
                sessionId = p.str("requested")?.ifEmpty { null } ?: sessionId,
                cwd = cwd,
                name = where?.str("name")?.ifBlank { null },
                busy = where?.str("status") == "busy",
                tmuxWindow = where?.str("tmuxWindow")?.ifBlank { null },
                remoteControl = where?.bool("remoteControl") ?: false,
                closeFailed = reason == PlasmaLlm.Reason.CLOSE_FAILED,
            )
        }
    }
}

/** The chat open in PlasmaLLM, from `initialize` and `_plasmallm/state`. */
data class PlasmaChat(
    val sessionId: String,
    val cwd: String,
    val title: String?,
    val busy: Boolean,
    /** The tab this device follows (protocol 25, [PlasmaLlm.OWN_TAB]); null before. */
    val tabId: String? = null,
) {
    companion object {
        fun parse(o: JsonObject): PlasmaChat = PlasmaChat(
            sessionId = o.str("sessionId") ?: "",
            cwd = o.str("cwd") ?: "",
            title = o.str("title")?.takeIf { it.isNotBlank() },
            busy = o.bool("busy") ?: false,
            tabId = o.str("tabId")?.takeIf { it.isNotBlank() },
        )
    }
}

/**
 * One of the tabs in PlasmaLLM's window, from `_plasmallm/state`'s `tabs` (protocol 8): its
 * chat ([sessionId] is empty while the tab starts one), whether its agent is working, and
 * whether it's in front on the laptop ([front]). Before protocol 25 devices follow the front
 * tab: opening a chat a tab has brings that tab to the front, so nothing stops, and any other
 * chat replaces the front tab's. From 25 each device follows its own ([PlasmaLlm.OWN_TAB]).
 */
/** A /msg's name being typed ([PlasmaLlm.msgQuery]): it starts at [start] in the text; it may be one of [names]. */
data class MsgQuery(val start: Int, val names: List<String>) {
    /** The text with [name] in place of what's typed, and a space after it. */
    fun pick(text: String, name: String): String = text.substring(0, start) + name + " "
}

data class PlasmaTab(
    val sessionId: String,
    val cwd: String,
    val title: String?,
    val busy: Boolean,
    val front: Boolean,
    /** The tab's agent, its ACP `agentInfo` name, and what it's doing (protocol 9); null before. */
    val agentName: String? = null,
    val agentTitle: String? = null,
    val activity: String? = null,
    /** What it's doing in a few words, e.g. the running tool's title (protocol 9); often empty. */
    val detail: String? = null,
    /** The look its agent chose for its Pixel Person (protocol 10); null until it has. */
    val person: PlasmaPerson? = null,
    /** Its agent's id in `_plasmallm/agents` ([PlasmaLlm.CLAUDE] for Claude), protocol 15; null before. */
    val agentId: String? = null,
    /** The tab's own id for `show_tab` and `close_tab`, also while it has no chat (protocol 15). */
    val tabId: String? = null,
    /**
     * Its chat has the tablet's tools (protocol 15): false until the chat has started, for an
     * agent that takes no HTTP MCP servers, and while the laptop's tablet setting is off.
     */
    val tabletTools: Boolean? = null,
    /** Its person is in the break room (protocol 19); false before. */
    val onBreak: Boolean = false,
    /** How many devices follow it, this one included (protocol 25); null before. */
    val devices: Int? = null,
    /** Its chat's prompt cache (protocol 26); null for other agents, before its first request and after a compaction. */
    val cache: PlasmaCache? = null,
    /** The tab's name for `/msg` and notes, e.g. "plasmaLLM 2" (protocol 29); null before. */
    val name: String? = null,
) {
    /** It's opening its agent and has no chat yet (protocol 15: `activity: "starting"`). */
    val starting: Boolean get() = sessionId.isEmpty() && activity == "starting"

    /**
     * Its agent's name in words: its own (the ACP `agentInfo` title) when it has started, else
     * the list's name for [agentId], else the id. Null before protocol 15 says which agent.
     */
    fun agentLabel(agents: List<PlasmaAgent>?): String? {
        val id = agentId ?: return null
        return agentTitle ?: agents?.firstOrNull { it.id == id }?.name ?: agentName ?: id
    }

    companion object {
        /** Null when the state has no `tabs` (PlasmaLLM before protocol 8). */
        fun parseAll(o: JsonObject): List<PlasmaTab>? = o.arr("tabs")?.mapNotNull { e ->
            (e as? JsonObject)?.let {
                val agent = it.obj("agent")
                PlasmaTab(
                    sessionId = it.str("sessionId") ?: "",
                    cwd = it.str("cwd") ?: "",
                    title = it.str("title")?.takeIf { t -> t.isNotBlank() },
                    busy = it.bool("busy") ?: false,
                    front = it.bool("front") ?: false,
                    agentName = agent?.str("name")?.takeIf { t -> t.isNotBlank() },
                    agentTitle = agent?.str("title")?.takeIf { t -> t.isNotBlank() },
                    activity = it.str("activity")?.takeIf { t -> t.isNotBlank() },
                    detail = it.str("detail")?.takeIf { t -> t.isNotBlank() },
                    person = it.obj("person")?.let(PlasmaPerson::parse),
                    agentId = it.str("agentId")?.takeIf { t -> t.isNotBlank() },
                    tabId = it.str("tabId")?.takeIf { t -> t.isNotBlank() },
                    tabletTools = it.bool("tabletTools"),
                    onBreak = it.bool("onBreak") ?: false,
                    devices = it.long("devices")?.toInt(),
                    cache = it.obj("cache")?.let(PlasmaCache::parse),
                    name = it.str("name")?.takeIf { t -> t.isNotBlank() },
                )
            }
        }
    }
}

/**
 * A Claude tab's prompt cache, from its `cache` in `_plasmallm/state`'s `tabs` (protocol 26):
 * when it goes cold ([coldAt], ms since the epoch, UTC: the last request's time plus [ttl]),
 * how long it lasts after each request ([ttl], seconds: 3600 on a Claude plan, 300 with an API
 * key) and the chat's size in tokens. The device counts down from [coldAt] on its own clock.
 */
data class PlasmaCache(val coldAt: Long, val ttl: Long, val tokens: Long) {
    companion object {
        /** Null without a usable `coldAt`. */
        fun parse(o: JsonObject): PlasmaCache? {
            val coldAt = o.long("coldAt")?.takeIf { it > 0 } ?: return null
            return PlasmaCache(coldAt, o.long("ttl")?.takeIf { it > 0 } ?: 3600, o.long("tokens") ?: 0)
        }
    }
}

/**
 * An agent a new PlasmaLLM tab can run, from `_plasmallm/agents` (protocol 15): Claude (the
 * default), the ACP Registry's (Codex, GitHub Copilot…), and the user's own. The list comes
 * in the order to show.
 */
data class PlasmaAgent(
    val id: String,
    val name: String,
    /** `default` (Claude), `npx` / `uvx` (downloaded on its first start), `binary`, `command` (the user's own). */
    val kind: String,
    /** It can start now; [why] says why not, in a sentence. */
    val ready: Boolean,
    val why: String? = null,
    /** Tried with a real account in PlasmaLLM (Claude, for now). The others may lack sign-in, its tools or reopening chats. */
    val tested: Boolean = false,
    /** Being made to work in PlasmaLLM (Codex, Copilot, Antigravity): listed after the default. */
    val featured: Boolean = false,
    val isDefault: Boolean = false,
    /** The registry's pinned version, for a downloaded one. */
    val version: String? = null,
    val description: String? = null,
    val website: String? = null,
) {
    /** PlasmaLLM downloads it from npm or PyPI the first time, so the first start can take a minute. */
    val downloads: Boolean get() = kind == "npx" || kind == "uvx"

    /** "Codex 2.12.1". */
    val nameAndVersion: String get() = version?.let { "$name $it" } ?: name

    companion object {
        /** The answer's `agents`, in the order given. Entries without an id are left out. */
        fun parseAll(result: JsonObject?): List<PlasmaAgent> = result?.arr("agents")?.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.str("id")?.ifBlank { null } ?: return@mapNotNull null
            PlasmaAgent(
                id = id,
                name = o.str("name")?.ifBlank { null } ?: id,
                kind = o.str("kind") ?: "",
                ready = o.bool("ready") ?: false,
                why = o.str("why")?.ifBlank { null },
                tested = o.bool("tested") ?: false,
                featured = o.bool("featured") ?: false,
                isDefault = o.bool("isDefault") ?: false,
                version = o.str("version")?.ifBlank { null },
                description = o.str("description")?.ifBlank { null },
                website = o.str("website")?.ifBlank { null },
            )
        }.orEmpty()
    }
}

/**
 * The look an agent chose once for its Pixel Person (`tabs[].person`, protocol 10): option
 * ids of DroidACP's `sprites.txt`. [hairColor] may be missing (bald), [letter] is null for
 * none, [shirt] null for the agent's own colours. [bottom] (pants, shorts, skirt, dress)
 * and [bottomColor] are null until it chooses them: navy pants. Ids DroidACP doesn't know
 * are drawn as that part of the default look.
 */
data class PlasmaPerson(
    val skin: String?,
    val hair: String?,
    val hairColor: String?,
    val accessories: List<String>,
    val letter: Char?,
    val shirt: String? = null,
    val bottom: String? = null,
    val bottomColor: String? = null,
) {
    companion object {
        fun parse(o: JsonObject): PlasmaPerson = PlasmaPerson(
            skin = o.str("skin")?.ifBlank { null },
            hair = o.str("hair")?.ifBlank { null },
            hairColor = o.str("haircolor")?.ifBlank { null },
            accessories = o.arr("accessories")?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty(),
            letter = o.str("letter")?.trim()?.singleOrNull(),
            shirt = o.str("shirt")?.ifBlank { null },
            bottom = o.str("bottom")?.ifBlank { null },
            bottomColor = o.str("bottomcolor")?.ifBlank { null },
        )
    }
}

/**
 * What PlasmaLLM says about itself in its `initialize` result (`_meta.plasmallm`).
 * [tabletTools]: the laptop's setting "Let the agent use a connected tablet" (protocol 2;
 * kept up to date from `_plasmallm/state`), null when it didn't say. [tabs]: its tabs'
 * chats (protocol 8, from `_plasmallm/state`), null until it says.
 */
data class PlasmaHello(
    val protocol: Int,
    val version: String?,
    val chat: PlasmaChat,
    val tabletTools: Boolean? = null,
    val tabs: List<PlasmaTab>? = null,
) {
    companion object {
        /** Null when the other end isn't PlasmaLLM (no `_meta.plasmallm.protocol`). */
        fun parse(meta: JsonObject?): PlasmaHello? {
            val p = meta?.obj("plasmallm") ?: return null
            val protocol = p.long("protocol")?.toInt() ?: return null
            return PlasmaHello(protocol, p.str("version"), PlasmaChat.parse(p), p.bool("tabletTools"), PlasmaTab.parseAll(p))
        }
    }
}

/** A `_plasmallm/...` notification. */
sealed interface PlasmaEvent {
    /**
     * PlasmaLLM's chat, folder, title, busy state or tablet setting changed, or any tab's
     * (protocol 8). `sessionId` is empty for a moment while it switches. [tabletTools] and
     * [tabs]: as in [PlasmaHello].
     */
    data class State(val chat: PlasmaChat, val tabletTools: Boolean? = null, val tabs: List<PlasmaTab>? = null, val plan: PlanUse? = null) : PlasmaEvent

    /**
     * A turn started or ended in [sessionId], whoever sent the prompt. [stillRunning]: it
     * "ended" (`cancelled`) only for devices, because another tab came to the front; it goes
     * on in its tab (protocol 4). [by], when started: `user` (a person typed it, on the laptop
     * or a device) or `app` (PlasmaLLM or Claude started it by itself); null if not said.
     * From protocol 25 every tab's turns come, each with its [tabId].
     */
    data class Turn(
        val sessionId: String,
        val started: Boolean,
        val stopReason: String?,
        val stillRunning: Boolean = false,
        val by: String? = null,
        val tabId: String? = null,
    ) : PlasmaEvent {
        /** A person sent it, so the tablet may go on after a Stop. */
        val byUser: Boolean get() = started && by == "user"
    }

    /**
     * A person's message in a chat this device doesn't show (protocol 25), to the tablet's
     * connection only: typed on the laptop, on another device, while the agent worked or in the
     * Claude app; never PlasmaLLM's own or a history's. The 🛑 hold and "let the tablet go on"
     * are checked in it as in a message of the chat shown.
     */
    data class PersonMessage(val sessionId: String, val tabId: String?, val text: String) : PlasmaEvent

    /** The to-do list in [cwd], which this device read, changed (protocol 17): read it again. */
    data class TodoChanged(val cwd: String) : PlasmaEvent

    /** A permission request this device was asked was answered elsewhere, or dropped. */
    data class PermissionResolved(val sessionId: String, val toolCallId: String) : PlasmaEvent

    /**
     * A permission request for an action on this tablet goes to the laptop and the other
     * devices instead (protocol 2; [reason] `driven_device`). [PermissionResolved] follows.
     */
    data class PermissionElsewhere(val sessionId: String, val toolCallId: String, val reason: String?) : PlasmaEvent

    /**
     * How a tool call of PlasmaLLM's own is getting on (plan P11), as short plain text, at most
     * once a second: "Copying report.pdf from the tablet: 12 of 50 MB". Over when the call ends.
     */
    data class ToolProgress(val sessionId: String, val toolCallId: String, val text: String) : PlasmaEvent

    /**
     * What blast_radius found after a turn in [sessionId] (protocol 24), as a card. [earlier]: it
     * belongs to an earlier page of the history, which this device asked for.
     */
    data class Blast(val sessionId: String, val report: BlastReport, val earlier: Boolean = false) : PlasmaEvent

    /** A finding was marked as not a problem, or that was taken back, on any screen (protocol 24). */
    data class BlastMarked(val mark: BlastMark) : PlasmaEvent

    /** The agent's suggested switch of model, in its latest state (protocol 30); [earlier] as for [Blast]. */
    data class Switch(val card: ModelSwitch, val earlier: Boolean = false) : PlasmaEvent

    companion object {
        fun parse(method: String, params: JsonObject): PlasmaEvent? = when (method) {
            PlasmaLlm.STATE -> State(PlasmaChat.parse(params), params.bool("tabletTools"), PlasmaTab.parseAll(params), PlanUse.parseState(params.obj("plan")))
            PlasmaLlm.TURN -> when (params.str("state")) {
                "started" -> Turn(params.str("sessionId") ?: "", started = true, stopReason = null, by = params.str("by"), tabId = params.str("tabId"))
                "ended" -> Turn(
                    params.str("sessionId") ?: "",
                    started = false,
                    stopReason = params.str("stopReason"),
                    stillRunning = params.bool("stillRunning") ?: false,
                    tabId = params.str("tabId"),
                )
                else -> null
            }
            PlasmaLlm.PERMISSION_RESOLVED -> {
                val toolCallId = params.str("toolCallId")
                if (toolCallId.isNullOrEmpty()) null else PermissionResolved(params.str("sessionId") ?: "", toolCallId)
            }
            PlasmaLlm.PERMISSION_ELSEWHERE -> {
                val toolCallId = params.str("toolCallId")
                if (toolCallId.isNullOrEmpty()) null else PermissionElsewhere(params.str("sessionId") ?: "", toolCallId, params.str("reason"))
            }
            PlasmaLlm.PERSON_MESSAGE -> params.str("text")?.takeIf { it.isNotBlank() }?.let {
                PersonMessage(params.str("sessionId") ?: "", params.str("tabId"), it)
            }
            PlasmaLlm.TODO_CHANGED -> params.str("cwd")?.let(::TodoChanged)
            PlasmaLlm.TOOL_PROGRESS -> {
                val toolCallId = params.str("toolCallId")
                // One line, and short: it's plain text, shown as it came.
                val text = params.str("text")?.replace(Regex("\\s+"), " ")?.trim()?.take(MAX_PROGRESS_CHARS)
                if (toolCallId.isNullOrEmpty() || text.isNullOrEmpty()) null else ToolProgress(params.str("sessionId") ?: "", toolCallId, text)
            }
            PlasmaLlm.BLAST_METHOD -> BlastReport.parse(params)?.let {
                // In an earlier page, marked in its params' `_meta`, as the updates are marked in theirs.
                Blast(params.str("sessionId") ?: "", it, params.obj("_meta")?.obj("plasmallm")?.bool("earlier") == true)
            }
            PlasmaLlm.MODEL_SWITCH_METHOD -> ModelSwitch.parse(params)?.let {
                Switch(it, params.obj("_meta")?.obj("plasmallm")?.bool("earlier") == true)
            }
            PlasmaLlm.BLAST_MARKED -> {
                val key = params.str("key")
                if (key.isNullOrEmpty()) {
                    null
                } else {
                    BlastMarked(BlastMark(params.str("sessionId") ?: "", params.str("cwd") ?: "", key, params.bool("notAProblem") ?: true))
                }
            }
            else -> null
        }
    }
}

/** PlasmaLLM keeps a progress text under 200 characters; anything longer is cut here. */
private const val MAX_PROGRESS_CHARS = 200

/** PlasmaLLM's reason for an error (`error.data.plasmallm.reason`), or null for any other error. */
val RpcException.plasmaReason: String?
    get() = ((data as? JsonObject)?.obj("plasmallm"))?.str("reason")

/** The tab a PlasmaLLM error names (`error.data.plasmallm.tabId`, protocol 15): one opened for a new agent that then failed. */
val RpcException.plasmaTabId: String?
    get() = ((data as? JsonObject)?.obj("plasmallm"))?.str("tabId")?.takeIf { it.isNotEmpty() }

/** The chat a PlasmaLLM error names (`error.data.plasmallm.sessionId`), if any. */
val RpcException.plasmaSessionId: String?
    get() = ((data as? JsonObject)?.obj("plasmallm"))?.str("sessionId")?.takeIf { it.isNotEmpty() }

/**
 * A project folder's to-do list (protocol 17), read by PlasmaLLM's own parser, the one its To do
 * tab and the agents' tools use, so the phone and the laptop read the file the same way.
 * [markdown] is the file as it is. Without a TASKLIST.md, [exists] is false and [rows] empty.
 */
data class TodoList(
    val cwd: String,
    val path: String,
    val exists: Boolean,
    /** When the file last changed (ISO 8601), if PlasmaLLM says. */
    val modified: String?,
    val rows: List<TodoRow>,
    val markdown: String,
) {
    val items: List<TodoRow.Item> get() = rows.filterIsInstance<TodoRow.Item>()
    val openCount: Int get() = items.count { !it.done }
    val doneCount: Int get() = items.count { it.done }

    /**
     * The rows to show: done items only with [showDone], and a heading only while something is
     * shown under it (before the next heading of its level or higher), so a finished section
     * doesn't stay as an empty title.
     */
    fun shownRows(showDone: Boolean): List<TodoRow> {
        val shown = rows.filter { it !is TodoRow.Item || showDone || !it.done }
        return shown.filterIndexed { i, row ->
            row !is TodoRow.Heading ||
                shown.drop(i + 1).takeWhile { it !is TodoRow.Heading || it.level > row.level }.any { it is TodoRow.Item }
        }
    }

    companion object {
        fun parse(o: JsonObject, askedCwd: String?): TodoList = TodoList(
            cwd = o.str("cwd")?.ifEmpty { null } ?: askedCwd.orEmpty(),
            path = o.str("path").orEmpty(),
            exists = o.bool("exists") ?: true,
            modified = o.str("modified")?.ifEmpty { null },
            rows = o.arr("rows").orEmpty().mapNotNull { (it as? JsonObject)?.let(TodoRow::parse) },
            markdown = o.str("markdown").orEmpty(),
        )
    }
}

/** A row of a [TodoList]: a heading, or an item under the latest one. */
sealed interface TodoRow {
    /** A Markdown heading; [level] is its count of #. */
    data class Heading(val level: Int, val text: String) : TodoRow

    /**
     * An item (`- [ ]` or `- [x]`): [text] is its Markdown, with its indented lines (its notes)
     * dedented, as the To do tab shows it. [section] is the heading above it, if any; [line]
     * is its first line in the file, from 1.
     */
    data class Item(val done: Boolean, val text: String, val section: String?, val line: Int) : TodoRow {
        /** Its first line, the item itself; the rest are its notes. */
        val title: String get() = text.substringBefore('\n').trim()
        val notes: String get() = text.substringAfter('\n', "").trimEnd()
    }

    companion object {
        fun parse(o: JsonObject): TodoRow? {
            val text = o.str("text") ?: return null
            return if (o.bool("heading") == true) {
                Heading(level = o.long("level")?.toInt()?.coerceIn(1, 6) ?: 2, text = text)
            } else {
                Item(
                    done = o.bool("done") ?: false,
                    text = text,
                    section = o.str("section")?.ifBlank { null },
                    line = o.long("line")?.toInt() ?: 0,
                )
            }
        }
    }
}
