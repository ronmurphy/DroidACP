package com.droidacp.core.people

import com.droidacp.core.acp.PlasmaCache
import com.droidacp.core.acp.PlasmaTab
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatState

/**
 * One person in the strip above the message box: a PlasmaLLM tab's agent. [name] is the
 * tab's folder (as PlasmaLLM names its tabs), [activity] what the agent is doing ([Activity]).
 */
data class StripPerson(
    val sessionId: String,
    val cwd: String,
    val name: String,
    val agent: String?,
    val chatTitle: String?,
    val look: Look,
    val activity: String,
    val front: Boolean,
    /** What it's doing in a few words (a tool's title, say), when known. */
    val detail: String? = null,
    /** Its PlasmaLLM tab, for the break room (protocol 15's `tabId`). */
    val tabId: String? = null,
    /** In the break room (protocol 19) rather than on the strip. */
    val onBreak: Boolean = false,
    /** Its agent is in a turn. */
    val busy: Boolean = false,
    /** Its chat's prompt cache (protocol 26), for the meter on its bar ([CacheMeter]). */
    val cache: PlasmaCache? = null,
) {
    val pose: String get() = Activity.poseFor(activity)

    /** For the floating label and TalkBack: "DroidACP (Claude): reading files". */
    val description: String
        get() = buildString {
            append(name)
            if (agent != null) append(" ($agent)")
            append(": ").append(Activity.describe(activity))
        }
}

/**
 * The people to show: one per PlasmaLLM tab with a chat (protocol 8), when there are two or
 * more. The chat on screen's pose comes from DroidACP's own view of it; the others' from
 * PlasmaLLM's `activity` (protocol 9), else working or idle. Until a tab says which agent it
 * runs, it's taken to be the same as this chat's. Its look is the one its agent chose
 * (protocol 10's `person`), else a default that stays the same for its folder. Those on a
 * break (protocol 19) are in the list too, with [StripPerson.onBreak]: the strip shows the rest,
 * and the break room at its end these.
 */
fun ChatState.stripPeople(people: PixelPeople = PixelPeople.default): List<StripPerson> {
    val tabs = plasmaLlm?.tabs?.filter { it.sessionId.isNotEmpty() } ?: return emptyList()
    if (tabs.size < 2) return emptyList()
    return tabs.map { tab -> stripPerson(tab, people) }
}

/** The tabs a `/msg` can name (protocol 29's `name`), each with its person, as the strip draws it. */
fun ChatState.msgTabs(people: PixelPeople = PixelPeople.default): List<Pair<String, StripPerson>> =
    plasmaLlm?.tabs?.mapNotNull { tab -> tab.name?.let { it to stripPerson(tab, people) } }.orEmpty()

/**
 * The To button and a person's "Send a Message to …" are offered (`/msg` step 2): PlasmaLLM
 * takes messages to tabs (protocol 29) and has more than one tab, as in the window.
 */
fun ChatState.offersTabMessages(): Boolean =
    (plasmaLlm?.protocol ?: 0) >= com.droidacp.core.acp.PlasmaLlm.TAB_MESSAGES && (plasmaLlm?.tabs?.count { it.name != null } ?: 0) > 1

/**
 * [tab]'s person, as the strip draws it: the chat on screen's pose from DroidACP's own view of
 * it, the others' from PlasmaLLM's `activity` (protocol 9), else working or idle.
 */
internal fun ChatState.stripPerson(tab: PlasmaTab, people: PixelPeople): StripPerson {
    val name = folderName(tab.cwd).ifEmpty { tab.title ?: "Agent" }
    val agentName = tab.agentName ?: agent?.name
    val colors = people.agentFor(agentName ?: tab.agentTitle)
    val isThis = tab.sessionId == sessionId
    return StripPerson(
        sessionId = tab.sessionId,
        cwd = tab.cwd,
        name = name,
        agent = agentName?.let(::agentLabel) ?: tab.agentTitle,
        chatTitle = tab.title,
        look = people.defaultLook(tab.cwd.ifEmpty { tab.sessionId }, colors, name.firstOrNull()).let { default ->
            tab.person?.let { p -> people.chosen(default, p.skin, p.hair, p.hairColor, p.accessories, p.letter, p.shirt, p.bottom, p.bottomColor) } ?: default
        },
        activity = when {
            isThis -> activity
            tab.activity != null -> Activity.known(tab.activity, tab.busy)
            tab.busy -> Activity.WORKING
            else -> Activity.IDLE
        },
        front = isThis,
        detail = if (isThis) runningTool() else tab.detail,
        tabId = tab.tabId,
        onBreak = offersBreak && tab.onBreak,
        busy = if (isThis) busy else tab.busy,
        cache = tab.cache,
    )
}

// The title of the tool running in this chat, if one is, shortened as PlasmaLLM does (80).
internal fun ChatState.runningTool(): String? {
    val call = (items.lastOrNull() as? ChatItem.Tool)?.call ?: return null
    if (!busy || (call.status != "pending" && call.status != "in_progress")) return null
    return call.title.trim().lineSequence().firstOrNull()?.take(80)?.ifBlank { null }
}

internal fun folderName(cwd: String): String = cwd.trimEnd('/').substringAfterLast('/')

// "@agentclientprotocol/claude-agent-acp" → "Claude"; anything else as it is.
internal fun agentLabel(name: String): String {
    val n = name.lowercase()
    return listOf("claude", "gemini", "codex", "copilot", "qwen", "mistral", "deepseek", "opencode", "goose")
        .firstOrNull { it in n }?.replaceFirstChar { it.uppercase() } ?: name.substringAfterLast('/')
}
