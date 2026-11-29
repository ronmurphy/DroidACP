package com.droidacp.core.people

import com.droidacp.core.acp.ToolCall
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.ToolNames
import com.droidacp.core.rpc.str
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * What an agent is doing, as one word: PlasmaLLM's vocabulary for a tab's `activity`
 * (companion protocol 9), which DroidACP also works out for the chat on screen from its own
 * updates ([ChatState.activity]). [poseFor] turns it into a Pixel Person's pose.
 */
object Activity {
    const val IDLE = "idle"
    const val WORKING = "working"

    private val POSES = mapOf(
        // Not in a turn.
        "idle" to "sleep",
        "waiting" to "sleep",
        "starting" to "think",
        "signin" to "ask",
        "stopped" to "empty",
        "error" to "oops",
        // In a turn.
        "thinking" to "think",
        "replying" to "talk",
        "permission" to "ask",
        "stopping" to "stop",
        "tablet" to "tablet",
        "subagent" to "helper",
        "note" to "plane",
        "art" to "paint",
        // ACP's tool kinds.
        "read" to "book",
        "edit" to "write",
        "delete" to "write",
        "move" to "write",
        "search" to "search",
        "execute" to "laptop",
        "fetch" to "fetch",
        "think" to "think",
        "tool" to "laptop",
        // Busy, with no more said (PlasmaLLM before protocol 9).
        "working" to "laptop",
    )

    private val WORDS = mapOf(
        "idle" to "idle",
        "waiting" to "waiting for a timer it set",
        "starting" to "starting",
        "signin" to "needs signing in",
        "stopped" to "not running",
        "error" to "something went wrong",
        "thinking" to "thinking",
        "replying" to "writing its reply",
        "permission" to "waiting for your OK",
        "stopping" to "stopping",
        "tablet" to "using the tablet",
        "subagent" to "working with a helper",
        "note" to "sending a note",
        "art" to "making art",
        "read" to "reading files",
        "edit" to "editing files",
        "delete" to "deleting files",
        "move" to "moving files",
        "search" to "searching",
        "execute" to "running a command",
        "fetch" to "looking on the web",
        "think" to "thinking",
        "tool" to "using a tool",
        "working" to "working",
    )

    /** The pose for [activity]; anything unknown is plain work. */
    fun poseFor(activity: String): String = POSES[activity] ?: "laptop"

    /**
     * A tab's [activity] as DroidACP can draw it: a word it doesn't know (from a newer
     * PlasmaLLM) is `tool` while the tab is [busy] and `idle` otherwise, as PlasmaLLM asks.
     */
    fun known(activity: String, busy: Boolean): String = when {
        activity in POSES -> activity
        busy -> "tool"
        else -> IDLE
    }

    /** [activity] in a few words, for the name label and TalkBack. */
    fun describe(activity: String): String = WORDS[activity] ?: "working"

    /** The activity of [call]: ACP's kind, or what the tool is when its kind says nothing. */
    fun ofTool(call: ToolCall): String =
        ofTool(call.title, call.kind, call.locations.map { it.path } + inputPaths(call.rawInput))

    /** The activity of a tool call titled [title], of [kind], on the files [paths]. */
    fun ofTool(title: String, kind: String, paths: List<String> = emptyList()): String {
        val t = title.trim()
        return when {
            ToolNames.isTablet(t) -> "tablet"
            t.contains("note_send") -> "note"
            isArt(t, kind, paths) -> ART
            kind in KINDS -> kind
            else -> "tool"
        }
    }

    /**
     * Whether a tool call is making art: writing a picture or a Pixel People file (an `edit`
     * whose file, in [paths] or the [title], is one), a tool named for making pictures, or an
     * agent designing its own Pixel Person (`pixel_person`). Reading or looking at a picture
     * isn't. A tool's name is only looked for when its kind says nothing, so "Edit image.py"
     * stays an edit.
     */
    fun isArt(title: String, kind: String, paths: List<String>): Boolean {
        if (kind == "edit") {
            val files = paths + title.split(' ').map { it.trim('`', '"', '\'') }
            return files.any { isPicture(it) }
        }
        if (kind in KINDS) return false
        val tool = ToolNames.parse(title)?.second ?: title
        if (tool.equals("pixel_person", ignoreCase = true)) return true
        val name = tool.lowercase().filter { it.isLetterOrDigit() }
        return PICTURE_TOOLS.any { it in name }
    }

    /** Whether [path] is a picture, or the Pixel People's sprite file. */
    private fun isPicture(path: String): Boolean {
        val name = path.substringAfterLast('/').substringAfterLast('\\').lowercase()
        return name == "sprites.txt" || ('.' in name && name.substringAfterLast('.') in PICTURES)
    }

    /** The file paths a tool's arguments name, as agents' file tools call them. */
    private fun inputPaths(rawInput: String?): List<String> {
        if (rawInput.isNullOrBlank()) return emptyList()
        val input = try {
            Json.parseToJsonElement(rawInput) as? JsonObject
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } ?: return emptyList()
        return listOfNotNull(input.str("file_path"), input.str("path"), input.str("filePath"))
    }

    const val ART = "art"

    /** ACP's tool kinds that say what a tool does. */
    private val KINDS = setOf("read", "edit", "delete", "move", "search", "execute", "fetch", "think")

    private val PICTURES = setOf("png", "jpg", "jpeg", "gif", "webp", "svg", "bmp", "ico")

    /** Words in the names of tools that make pictures (lower case, letters and digits only). */
    private val PICTURE_TOOLS = listOf("generateimage", "imagegen", "createimage", "texttoimage", "editimage")
}

/**
 * What the agent in this chat is doing, worked out from what DroidACP has seen of it: the
 * same words as PlasmaLLM's per-tab `activity` ([Activity]).
 */
val ChatState.activity: String
    get() = when {
        !isConnected -> "stopped"
        permissions.isNotEmpty() -> "permission"
        cancelling -> "stopping"
        !busy -> Activity.IDLE
        else -> when (val last = items.lastOrNull()) {
            is ChatItem.Tool -> if (last.call.status == "pending" || last.call.status == "in_progress") {
                Activity.ofTool(last.call)
            } else {
                "thinking"
            }
            is ChatItem.Thought -> "thinking"
            is ChatItem.Agent -> "replying"
            else -> "thinking"
        }
    }
