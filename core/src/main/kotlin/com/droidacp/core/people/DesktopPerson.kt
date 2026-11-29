package com.droidacp.core.people

import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.ConnectionStatus
import com.droidacp.core.chat.ProfileKind
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The open chat's Pixel Person for TabDesk's desktop: the JSON DroidACP's people link sends
 * TabDesk (TabDesk's `docs/people-link.md`, version 1). It's the person DroidACP's own strip
 * draws for the chat on screen: the same look, pose and words, and the same phase, so the two
 * move in step. TabDesk draws it from its own copy of `sprites.txt` and works out nothing.
 */
object DesktopPerson {
    const val VERSION = 1

    /** What's sent while "Show the open chat on TabDesk's desktop" is off. */
    const val NOT_SHARING = """{"v":1,"chat":null,"sharing":false}"""

    /** The whole state for [state], or [NOT_SHARING] when [sharing] is off. */
    fun json(state: ChatState, sharing: Boolean = true, people: PixelPeople = PixelPeople.default): String {
        if (!sharing) return NOT_SHARING
        val person = state.desktopPerson(people)
        return buildJsonObject {
            put("v", VERSION)
            put("sharing", true)
            if (person == null) {
                put("chat", JsonNull)
                return@buildJsonObject
            }
            val look = person.look
            put("chat", person.name)
            put("phase_id", person.tabId ?: person.sessionId)
            person.agent?.let { put("agent", it) }
            put("colors", look.agent)
            putJsonObject("person") {
                put("skin", look.skin)
                put("hair", look.hair)
                put("haircolor", look.hairColor)
                // Left out, these mean something: no letter, and the shirt in `colors`.
                look.letter?.let { put("letter", it.toString()) }
                look.shirt?.let { put("shirt", it) }
                put("bottom", look.bottom)
                put("bottomcolor", look.bottomColor)
                putJsonArray("accessories") { look.accessories.forEach { add(JsonPrimitive(it)) } }
            }
            put("pose", person.pose)
            put("words", Activity.describe(person.activity))
            person.detail?.let { put("detail", it) }
            put("busy", person.busy)
        }.toString()
    }
}

/**
 * The open chat's agent as a key of `sprites.txt`'s `agent` colours (as the strip picks it), for
 * a theme in its colours: `unknown` for an agent that has none, and null when no chat is open
 * or its agent hasn't said what it is yet (connecting), so a theme can keep the last one.
 */
fun ChatState.agentColorsKey(people: PixelPeople = PixelPeople.default): String? {
    if (profile == null || (status == ConnectionStatus.Disconnected && sessionId == null)) return null
    val tab = sessionId?.let { id -> plasmaLlm?.tabs?.firstOrNull { it.sessionId == id } }
    val name = tab?.agentName ?: agent?.name ?: tab?.agentTitle ?: return null
    return people.agentFor(name)
}

/**
 * The person for the chat open in DroidACP, or null when none is: nothing was opened since
 * DroidACP started. A PlasmaLLM chat is its tab's person in the strip ([stripPerson]); any
 * other is drawn the same way, with a default look for its folder. While the connection is
 * starting or has failed, it says so (`starting`, `error`); a chat that was open and isn't
 * running any more is `stopped`, an empty chair.
 */
fun ChatState.desktopPerson(people: PixelPeople = PixelPeople.default): StripPerson? {
    val profile = profile ?: return null
    if (status == ConnectionStatus.Disconnected && sessionId == null) return null
    val tab = sessionId?.let { id -> plasmaLlm?.tabs?.firstOrNull { it.sessionId == id } }
    val person = if (tab != null) {
        stripPerson(tab, people)
    } else {
        val folder = folder.orEmpty()
        val name = when (profile.kind) {
            // Their folder is on this device, and means little; the agent's name says more.
            ProfileKind.Local, ProfileKind.Cloud -> profile.name
            else -> folderName(folder).ifEmpty { profile.name }
        }
        val agentName = agent?.name
        StripPerson(
            sessionId = sessionId ?: profile.id,
            cwd = folder,
            name = name,
            agent = agentName?.let(::agentLabel),
            chatTitle = sessionTitle,
            look = people.defaultLook(folder.ifEmpty { sessionId ?: profile.id }, people.agentFor(agentName), name.firstOrNull()),
            activity = activity,
            front = true,
            detail = runningTool(),
            busy = busy,
        )
    }
    val connection = when {
        reconnecting || status == ConnectionStatus.Connecting || (isConnected && startingSession) -> "starting"
        status is ConnectionStatus.Failed -> "error"
        else -> null
    }
    return if (connection != null) person.copy(activity = connection, detail = null) else person
}
