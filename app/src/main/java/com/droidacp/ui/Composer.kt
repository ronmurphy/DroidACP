package com.droidacp.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.FilterQuality
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.people.PixelPeople
import com.droidacp.core.people.StripPerson
import com.droidacp.core.people.msgTabs
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidacp.core.acp.PlanUse
import com.droidacp.core.acp.PlanWindow
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.Dictated
import com.droidacp.core.chat.UsageInfo
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/**
 * The message box at the bottom: the tablet bar, slash-command suggestions, then one rounded
 * box holding attachments, + (attach), the text, and one button (send, the microphone or stop);
 * under it, a thin bar of the context used. Mode, model and effort are in the chat's settings
 * (the gear).
 */
@Composable
fun Composer(
    state: ChatState,
    actions: ChatActions,
    attachments: List<AttachmentThumb>,
    focusRequest: Int,
    draft: String? = null,
    onSent: () -> Unit,
    /** The bar's "Let it go on": the chat screen asks to confirm (its dialog serves the menu too). */
    onReleaseTablet: () -> Unit,
    /** The context bar was tapped: the chat's settings, at "Context". */
    onOpenContext: () -> Unit,
    /** "Show labels by the usage bars" (Session settings). */
    usageLabels: Boolean = true,
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }

    // A reply from a notification that couldn't be sent: put it back here so it isn't lost.
    LaunchedEffect(draft) {
        if (draft != null) {
            val text = if (field.text.isBlank()) draft else field.text.trimEnd() + "\n\n" + draft
            field = TextFieldValue(text, TextRange(text.length))
            actions.draftUsed()
        }
    }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // The widget's "Ask" button bumps focusRequest so we open with the keyboard up.
    LaunchedEffect(focusRequest) {
        if (focusRequest > 0) {
            delay(200)
            try {
                focusRequester.requestFocus()
                keyboard?.show()
            } catch (e: IllegalStateException) {
                // Text field not on screen yet; nothing to focus.
            }
        }
    }

    // The Send button's other mode, picked with a long press: the microphone, for one recording
    // (a tap starts it, the next stops it); then it's Send again, and a long press picks the
    // microphone again to say more.
    val context = LocalContext.current
    var micMode by rememberSaveable { mutableStateOf(false) }
    val addHeard = { heard: String ->
        val text = Dictated.join(field.text, heard)
        field = TextFieldValue(text, TextRange(text.length))
    }
    val dictation = remember {
        Dictation(context, onText = { addHeard(it) }, onEnd = { problem ->
            micMode = false
            if (problem != null) Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
        })
    }
    DisposableEffect(Unit) { onDispose { dictation.destroy() } }
    // Android's own speech screen, where the app can't listen itself or may not use the microphone.
    val speechScreen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == Activity.RESULT_OK && !heard.isNullOrBlank()) addHeard(heard.trim())
        micMode = false
    }
    val listenOnScreen = {
        try {
            speechScreen.launch(Dictation.screenIntent())
        } catch (e: ActivityNotFoundException) {
            micMode = false
            Toast.makeText(context, "This device has no speech recognition.", Toast.LENGTH_LONG).show()
        }
    }
    val askMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) dictation.start() else listenOnScreen()
    }
    val record = {
        when {
            dictation.listening -> dictation.stop()
            !Dictation.available(context) -> listenOnScreen()
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> dictation.start()
            else -> askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // While the agent works, only where a message can go into its turn (protocol 23).
    val canSend = state.canChat && (!state.busy || state.canSteer) && (field.text.isNotBlank() || attachments.isNotEmpty())
    val send = {
        if (canSend && actions.send(field.text.trim())) {
            field = TextFieldValue("")
            onSent()
        }
    }

    // "/rev" → suggest commands starting with "rev".
    val text = field.text
    val slashQuery = if (text.startsWith("/") && ' ' !in text && '\n' !in text) text.drop(1) else null
    val suggestions = if (slashQuery != null) {
        state.commands.filter { it.name.startsWith(slashQuery, ignoreCase = true) }.take(6)
    } else {
        emptyList()
    }
    // "/msg plasmaLLM Dr" → the tabs whose names start "Dr" (protocol 29).
    val msgTabs = if (text.startsWith("/msg ")) state.msgTabs() else emptyList()
    val msgQuery = PlasmaLlm.msgQuery(text, msgTabs.map { it.first })

    Surface(tonalElevation = 3.dp) {
        Box(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .widthIn(max = 860.dp)
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            ) {
                TabletBar(
                    state,
                    onStop = actions::stopTablet,
                    onHold = actions::holdTablet,
                    onRelease = onReleaseTablet,
                    onOpenTabDesk = actions::openTabDesk,
                )
                if (msgQuery != null) {
                    Column(Modifier.padding(bottom = 6.dp)) {
                        Text(
                            "Send to which tab?",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                        // Scrolls past about five tabs.
                        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                            for (name in msgQuery.names) {
                                val person = msgTabs.first { it.first == name }.second
                                TabSuggestion(name, person) {
                                    val newText = msgQuery.pick(text, name)
                                    field = TextFieldValue(newText, selection = TextRange(newText.length))
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
                if (suggestions.isNotEmpty()) {
                    Column(Modifier.padding(bottom = 6.dp)) {
                        for (command in suggestions) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        val newText = "/${command.name} "
                                        field = TextFieldValue(newText, selection = TextRange(newText.length))
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("/${command.name}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                                val hint = command.inputHint
                                Text(
                                    command.description + if (hint != null) "  ·  $hint" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }

                if (dictation.listening) ListeningLine(dictation.partial)
                MessageBox(
                    state = state,
                    actions = actions,
                    attachments = attachments,
                    field = field,
                    onFieldChange = { field = it },
                    canSend = canSend,
                    onSend = send,
                    focusRequester = focusRequester,
                    mic = micMode,
                    listening = dictation.listening,
                    onRecord = record,
                    onMic = { micMode = it },
                )

                if (state.canChat) UsageBar(state.usage, state.plan, usageLabels, onOpenContext)
            }
        }
    }
}

/** The rounded box: attachments above; +, the text, and the one button ([ActionButton]). */
@Composable
private fun MessageBox(
    state: ChatState,
    actions: ChatActions,
    attachments: List<AttachmentThumb>,
    field: TextFieldValue,
    onFieldChange: (TextFieldValue) -> Unit,
    canSend: Boolean,
    onSend: () -> Unit,
    focusRequester: FocusRequester,
    mic: Boolean,
    listening: Boolean,
    onRecord: () -> Unit,
    onMic: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(if (focused) 1.5.dp else 1.dp, if (focused) colors.primary else colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            if (attachments.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp),
                ) {
                    for (attachment in attachments) AttachmentThumbView(attachment) { actions.removeAttachment(attachment.id) }
                }
            }
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                if (state.capabilities.images) {
                    IconButton(onClick = actions::pickImage, enabled = state.canChat, modifier = Modifier.padding(bottom = 4.dp)) {
                        Icon(Icons.Default.Add, contentDescription = "Attach image")
                    }
                } else {
                    Spacer(Modifier.width(8.dp))
                }
                TextField(
                    value = field,
                    onValueChange = onFieldChange,
                    enabled = state.canChat,
                    placeholder = {
                        Text(
                            when {
                                state.canChat -> "Message ${state.agentName}…"
                                state.replaying -> "Opening the chat…"
                                state.startingAgent != null -> "Starting ${state.startingAgent?.name}…"
                                state.tabProblem != null -> "No chat in this tab"
                                else -> "Not connected"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    maxLines = 6,
                    interactionSource = interaction,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            // Ctrl+Enter sends (handy with a keyboard cover).
                            if (event.type == KeyEventType.KeyDown && event.key == Key.Enter && event.isCtrlPressed) {
                                onSend()
                                true
                            } else {
                                false
                            }
                        },
                )
                ActionButton(
                    face = when {
                        listening -> Face.Recording
                        // canSend is false during a turn that can't take a message.
                        state.busy -> if (canSend) Face.Send else Face.Stop
                        mic -> Face.Mic
                        else -> Face.Send
                    },
                    working = state.busy,
                    canSend = canSend,
                    canChat = state.canChat,
                    canHalt = state.canHalt,
                    steers = state.takesMessagesWhileBusy,
                    mic = mic,
                    onSend = onSend,
                    onStop = actions::cancel,
                    onHalt = actions::halt,
                    onRecord = onRecord,
                    onMic = onMic,
                )
            }
        }
    }
}

/** What the one button shows and does on a tap. */
private enum class Face { Send, Mic, Recording, Stop }

/**
 * The one button at the end of the box (the user's design, 2026-12-01). Waiting for the user:
 * Send, or the microphone, as a long press picks from a small menu. Recording: red, and a tap
 * stops it. While the agent works ([working]): Stop with the box empty, Send once there's
 * something to send into its turn; a long press then offers Stop the reply, Halt (stop it and
 * put the tablet on hold, only there, so it's never pressed by accident) and Record a message.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ActionButton(
    face: Face,
    working: Boolean,
    canSend: Boolean,
    canChat: Boolean,
    /** Halt is offered: a PlasmaLLM chat whose agent may use a tablet ([ChatState.canHalt]). */
    canHalt: Boolean,
    /** A message can go into the agent's turn ([ChatState.takesMessagesWhileBusy]). */
    steers: Boolean,
    mic: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onHalt: () -> Unit,
    onRecord: () -> Unit,
    onMic: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    // When this face appeared: a tap on Stop just after it is a second tap meant for Send (a
    // double tap, or a slow screen), so it doesn't stop the turn that was just started.
    val shownAt = remember(face) { SystemClock.uptimeMillis() }
    // The tip that points at the long press, until it's acknowledged once on this device.
    var tipSeen by remember { mutableStateOf(HoldTip.seen(context)) }
    val tipState = rememberTooltipState(isPersistent = true)
    val tipWanted = working && canHalt && !tipSeen
    // Shown while wanted; leaving the effect (the turn ends) closes it.
    LaunchedEffect(tipWanted) { if (tipWanted) tipState.show() }
    val acknowledge = {
        tipSeen = true
        HoldTip.markSeen(context)
    }
    // The menu a long press opened: the agent's (while it works) or Send / Microphone.
    var menu by remember { mutableStateOf<Boolean?>(null) }
    val workingMenu = menu == true
    // The turn ended with its menu open: Stop and Halt no longer apply.
    LaunchedEffect(working) { if (!working && workingMenu) menu = null }
    val active = when (face) {
        Face.Recording, Face.Stop -> true
        Face.Mic -> canChat
        Face.Send -> canSend
    }
    val label = when (face) {
        Face.Send -> "Send"
        Face.Mic -> "Record a message"
        Face.Recording -> "Stop recording"
        Face.Stop -> "Stop the agent's reply"
    }
    // 8 dp below: its middle lines up with +'s, on one line or the last of several.
    Box(Modifier.padding(bottom = 8.dp, end = 4.dp)) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberRichTooltipPositionProvider(),
            tooltip = {
                RichTooltip(
                    title = { Text("Hold for more") },
                    action = { TextButton(onClick = acknowledge) { Text("Got it") } },
                    caretSize = TooltipDefaults.caretSize,
                ) { Text("While the agent works, hold this button to Stop the reply, Halt (stop it and hold the tablet) or Record a message.") }
            },
            state = tipState,
            focusable = false,
            enableUserInput = false,
        ) {
            Surface(
                shape = CircleShape,
                color = when {
                    face == Face.Recording -> colors.error
                    active -> colors.primary
                    else -> colors.onSurface.copy(alpha = 0.12f)
                },
                contentColor = when {
                    face == Face.Recording -> colors.onError
                    active -> colors.onPrimary
                    else -> colors.onSurface.copy(alpha = 0.38f)
                },
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        enabled = canChat || working || face == Face.Recording,
                        role = Role.Button,
                        onClickLabel = label,
                        onLongClickLabel = if (working) "Stop, halt or record" else "Choose send or microphone",
                        onLongClick = {
                            if (face != Face.Recording) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                menu = working
                                if (working && !tipSeen) acknowledge() // found it
                            }
                        },
                        onClick = {
                            when (face) {
                                Face.Recording, Face.Mic -> onRecord()
                                Face.Stop -> if (SystemClock.uptimeMillis() - shownAt >= STOP_GUARD_MS) onStop()
                                Face.Send -> if (canSend) onSend()
                            }
                        },
                    ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    // A ring turning inside it while the agent works, whatever it shows: Send then
                    // goes into the turn, and Stop is a long press away.
                    if (working && face != Face.Recording) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(34.dp),
                            color = LocalContentColor.current.copy(alpha = 0.55f),
                            strokeWidth = 2.dp,
                            trackColor = Color.Transparent,
                        )
                    }
                    Icon(
                        when (face) {
                            Face.Recording, Face.Stop -> VoiceIcons.Stop
                            Face.Mic -> VoiceIcons.Mic
                            Face.Send -> Icons.AutoMirrored.Filled.Send
                        },
                        contentDescription = label,
                    )
                }
            }
        }
        DropdownMenu(expanded = menu == false, onDismissRequest = { menu = null }) {
            DropdownMenuItem(
                text = { Text("Send") },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null) },
                trailingIcon = { if (!mic) Icon(Icons.Default.Check, contentDescription = "Chosen") },
                onClick = {
                    onMic(false)
                    menu = null
                },
            )
            DropdownMenuItem(
                text = { Text("Microphone") },
                leadingIcon = { Icon(VoiceIcons.Mic, contentDescription = null) },
                trailingIcon = { if (mic) Icon(Icons.Default.Check, contentDescription = "Chosen") },
                onClick = {
                    onMic(true)
                    menu = null
                },
            )
        }
        DropdownMenu(expanded = workingMenu && working, onDismissRequest = { menu = null }) {
            DropdownMenuItem(
                text = { Text("Stop the reply") },
                leadingIcon = { Icon(VoiceIcons.Stop, contentDescription = null) },
                onClick = {
                    menu = null
                    onStop()
                },
            )
            if (canHalt) {
                DropdownMenuItem(
                    text = { MenuText("Halt", "Stop it and hold the tablet. Sending 🛑 does it too.", colors.error) },
                    leadingIcon = { Text("🛑", fontSize = 18.sp) },
                    onClick = {
                        menu = null
                        onHalt()
                    },
                )
            }
            if (canChat) {
                DropdownMenuItem(
                    text = { MenuText("Record a message", if (steers) "Say something into its turn" else "Into the box, to send when it's done") },
                    leadingIcon = { Icon(VoiceIcons.Mic, contentDescription = null) },
                    onClick = {
                        menu = null
                        onRecord()
                    },
                )
            }
        }
    }
}

/** Taps on Stop this soon after it appears are ignored (see [ActionButton]). */
private const val STOP_GUARD_MS = 600L

/** The one-time tip about the button's long press while the agent works, per device. */
private object HoldTip {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("tips", Context.MODE_PRIVATE)

    fun seen(context: Context): Boolean = prefs(context).getBoolean("hold_for_more", false)

    fun markSeen(context: Context) {
        prefs(context).edit().putBoolean("hold_for_more", true).apply()
    }
}

@Composable
private fun MenuText(title: String, detail: String, color: Color = Color.Unspecified) {
    Column {
        Text(title, color = color)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Above the box while it records: a red dot, and what's being heard, before it's final. */
@Composable
private fun ListeningLine(partial: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(MaterialTheme.colorScheme.error, CircleShape),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            partial.ifBlank { "Listening… tap the red button to stop" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AttachmentThumbView(attachment: AttachmentThumb, onRemove: () -> Unit) {
    Box {
        val image = attachment.image
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = "Attached image",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.size(56.dp)) {}
        }
        FilledTonalIconButton(
            onClick = onRemove,
            modifier = Modifier
                .size(22.dp)
                .align(Alignment.TopEnd),
        ) { Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(13.dp)) }
    }
}

// Fixed, not the theme's: its error colour is a pale pink in dark mode, which doesn't read as "full".
private val Amber = Color(0xFFE0A030)
private val Red = Color(0xFFE5484D)

/**
 * A usage bar's colour (the user's pick, option A): the theme's, calm until the bar is near its
 * limit; amber from [warnFrom] (80% for the plan, 60% for the chat's context, so a compaction
 * coming shows early), fading to red from 90%, red from 95%.
 */
@Composable
private fun usageColor(fraction: Float, warnFrom: Float): Color = when {
    fraction < warnFrom -> MaterialTheme.colorScheme.primary
    fraction < 0.9f -> Amber
    fraction < 0.95f -> lerp(Amber, Red, (fraction - 0.9f) / 0.05f)
    else -> Red
}

/** One of [UsageBar]'s meters: its [label] ("Chat 42%"), how full it is, what TalkBack says, and when it turns amber. */
private data class Meter(val label: String, val fraction: Float, val words: String, val warnFrom: Float = 0.8f)

/**
 * Thin bars under the message box, side by side: how much of the agent's context the chat uses
 * ("Chat"), and the Claude plan's use, the whole account's: the 5-hour session ("5 h") and the
 * week. Each fills in the theme's colour, turning amber and red only near its limit
 * ([usageColor]); with the plan known, each keeps its place, an empty one where one is missing. After a compaction the chat's drops back by itself, and a plan window counts
 * as 0 once past its reset, until the next reply says more. [labels]: "Chat 42%" and so on over
 * the bars (Session settings). Tapped: the numbers, with the reset times.
 */
@Composable
private fun UsageBar(usage: UsageInfo?, plan: PlanUse?, labels: Boolean, onClick: () -> Unit) {
    val now = rememberResetClock(plan)
    val chat = usage?.takeIf { it.size > 0 }?.let {
        Meter("Chat ${percent(it.fraction)}%", it.fraction, "This chat's context: ${compactNumber(it.used)} of ${compactNumber(it.size)} tokens used", warnFrom = 0.6f)
    }
    // With the plan known, each bar keeps its place (Chat, 5 h, Week), an empty one where one is
    // missing (no Chat in a tab whose agent doesn't say), so they read the same without labels.
    val slots = if (plan == null) listOf(chat) else listOf(
        chat,
        plan.session?.let { planMeter("5 h", "Claude plan's 5-hour session", it, now) },
        plan.week?.let { planMeter("Week", "Claude plan's week", it, now) },
    )
    val meters = slots.filterNotNull()
    if (meters.isEmpty()) return
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClickLabel = "Show the context and the plan's use", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = meters.joinToString(". ") { it.words } }
            .padding(start = 18.dp, end = 18.dp, top = if (labels) 3.dp else 7.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        slots.forEach { meter ->
            if (meter == null) {
                Spacer(Modifier.weight(1f))
                return@forEach
            }
            Column(Modifier.weight(1f)) {
                val fraction by animateFloatAsState(meter.fraction, label = "usage")
                val color by animateColorAsState(usageColor(meter.fraction, meter.warnFrom), label = "usage color")
                if (labels) Text(
                    meter.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (meter.fraction >= meter.warnFrom) color else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    Modifier
                        .padding(top = if (labels) 2.dp else 0.dp)
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(color),
                    )
                }
            }
        }
    }
}

private fun percent(fraction: Float): Int = (fraction * 100).roundToInt()

private fun planMeter(short: String, long: String, window: PlanWindow, now: Long): Meter {
    val used = window.percentAt(now)
    val reset = resetWords(window, now)?.let { ", resets $it" } ?: ""
    return Meter("$short $used%", (used / 100f).coerceIn(0f, 1f), "$long: $used% used$reset")
}

/** When [window] starts again, in words ("3:00 PM", "Fri 6:00 PM"), or null when not known or past. */
internal fun resetWords(window: PlanWindow, now: Long): String? {
    if (window.resetsAt <= now) return null
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochMilli(window.resetsAt).atZone(zone)
    val time = at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    return if (at.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) time
    else at.format(DateTimeFormatter.ofPattern("EEE")) + " " + time
}

/** The time now, moved on at each of [plan]'s resets, so a window past its reset shows 0 by itself. */
@Composable
internal fun rememberResetClock(plan: PlanUse?): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(plan) {
        while (true) {
            now = System.currentTimeMillis()
            val next = listOfNotNull(plan?.session?.resetsAt, plan?.week?.resetsAt).filter { it > now }.minOrNull() ?: break
            delay(next - now + 50)
        }
    }
    return now
}

/** One tab in /msg's suggestions: its person's head, its name, and whether it gets the message now. */
@Composable
private fun TabSuggestion(name: String, person: StripPerson, onPick: () -> Unit) {
    val sprite = remember(person.look) { headBitmap(person.look) }
    // A whole number of screen pixels per sprite pixel, about 2 dp each, so its edges stay crisp.
    val density = LocalDensity.current
    val perPixel = with(density) { 2.dp.toPx() }.toInt().coerceAtLeast(1)
    val width = with(density) { (perPixel * PixelPeople.HEAD_WIDTH).toDp() }
    val height = with(density) { (perPixel * PixelPeople.HEAD_HEIGHT).toDp() }
    val doing = if (person.busy) "working: gets it after its turn" else "idle"
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = "Send to $name", onClick = onPick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(sprite, contentDescription = null, filterQuality = FilterQuality.None, modifier = Modifier.size(width, height))
        Spacer(Modifier.width(10.dp))
        Text(name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        Text(doing, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
