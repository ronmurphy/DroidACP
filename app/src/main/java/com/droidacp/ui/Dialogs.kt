@file:OptIn(ExperimentalMaterial3Api::class)

package com.droidacp.ui

import androidx.compose.foundation.clickable
import com.droidacp.core.chat.CommandRisk
import com.droidacp.core.chat.ToolInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.droidacp.core.acp.ConfigOption
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.acp.ToolCall
import com.droidacp.core.acp.ToolContent
import com.droidacp.core.chat.ChatState
import com.droidacp.core.chat.PendingPermission
import com.droidacp.core.chat.ProfileKind
import com.droidacp.data.ViewSettings
import kotlinx.coroutines.flow.first

/**
 * The agent asks before doing something (editing a file, running a command...).
 * ACP gives us the choices — typically allow once / always / reject — and we must
 * answer with one of them. "Cancel the turn" (null) stops the turn, which answers it "cancelled".
 */
@Composable
fun PermissionDialog(permission: PendingPermission, call: ToolCall?, chatFolder: String?, onAnswer: (String?) -> Unit) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp, modifier = Modifier.widthIn(max = 640.dp)) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "${kindIcon(permission.kind)}  Allow the agent to ${kindVerb(permission.kind)}?",
                    style = MaterialTheme.typography.titleLarge,
                )
                // Everything between the question and the buttons scrolls, so a long command
                // can't push the buttons off the screen.
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PermissionBody(permission, call, chatFolder)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in permission.options) {
                        val modifier = Modifier.fillMaxWidth()
                        when (option.kind) {
                            "allow_once" -> Button(onClick = { onAnswer(option.optionId) }, modifier = modifier) { Text(option.name) }
                            "allow_always" -> FilledTonalButton(onClick = { onAnswer(option.optionId) }, modifier = modifier) { Text(option.name) }
                            else -> OutlinedButton(onClick = { onAnswer(option.optionId) }, modifier = modifier) { Text(option.name) }
                        }
                    }
                    TextButton(onClick = { onAnswer(null) }, modifier = Modifier.align(Alignment.End)) { Text("Cancel the turn") }
                }
            }
        }
    }
}

/**
 * What the agent asks to do. A command shows the agent's own few words about it (Claude's
 * `description`, Antigravity's `toolSummary`) and its first [FOLDED_LINES] lines, the rest
 * on a tap, with a warning when the folded lines hold a risky word ([CommandRisk]); its
 * working folder shows when it's outside [chatFolder], and its other fields (timeouts…)
 * fold into Details. Anything else
 * shows its title (folded the same way), paths, input and diffs, as before.
 */
@Composable
private fun PermissionBody(permission: PendingPermission, call: ToolCall?, chatFolder: String?) {
    val command = remember(call?.kind, call?.rawInput) { call?.let { ToolInput.commandOf(it.kind, it.rawInput) } }
    if (command != null) {
        command.description?.let { Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold) }
        val folder = command.other.firstOrNull { it.first in CommandRisk.FOLDER_KEYS }?.second
        CommandRisk.outside(folder, chatFolder)?.let { outside ->
            Text(
                "⚠ Runs in $outside, outside this chat's folder",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
            )
        }
        FoldedText(command.command, mono = true, warn = true)
        val paths = call!!.locations.map { it.path }.distinct()
        if (command.other.isNotEmpty() || paths.isNotEmpty()) {
            var details by rememberSaveable(permission.requestId) { mutableStateOf(false) }
            FoldLink(if (details) "▾  Details" else "▸  Details") { details = !details }
            if (details) {
                for (path in paths) Text(path, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                for ((name, value) in command.other) {
                    Text("$name: $value", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        for (content in call.content) ToolContentView(content, wrap = true, whole = true)
        return
    }

    FoldedText(permission.title, mono = false)
    if (call != null && (call.content.isNotEmpty() || call.rawInput != null || call.locations.isNotEmpty())) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Each path once: a diff shows its file's name, so its path goes here, above it.
            val diffs = call.content.filterIsInstance<ToolContent.Diff>()
            val paths = (call.locations.map { it.path } + diffs.map { it.path }).distinct()
            for (path in paths) {
                Text(path, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
            }
            val input = call.rawInput
            // Wrapped, not scrolled sideways: you should see the whole change before allowing it.
            if (input != null && diffs.isEmpty()) ToolInputView(input, call.kind, wrap = true, whole = true)
            for (content in call.content) {
                if (content is ToolContent.Diff) DiffView(content, wrap = true, showPath = false, whole = true) else ToolContentView(content, wrap = true, whole = true)
            }
        }
    }
}

/** Lines of a command or title shown before "Show all". */
private const val FOLDED_LINES = 5

/**
 * [text] up to [FOLDED_LINES] lines (wrapped ones count), then "Show all N lines" to open
 * it in place. Short text shows whole, with no link. [mono]: a command, in a tinted box.
 */
@Composable
private fun FoldedText(text: String, mono: Boolean, warn: Boolean = false) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    // Where the folded part starts: from the last line shown, since its end may be cut by "…".
    var hiddenFrom by remember(text) { mutableStateOf<Int?>(null) }
    val risks = remember(text, hiddenFrom, warn) {
        if (warn) hiddenFrom?.let { CommandRisk.words(text.substring(it)) }.orEmpty() else emptyList()
    }
    val lines = remember(text) { text.lines().size }
    val shown: @Composable () -> Unit = {
        Text(
            text,
            style = if (mono) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
            fontFamily = if (mono) FontFamily.Monospace else null,
            fontWeight = if (mono) null else FontWeight.Medium,
            maxLines = if (open) Int.MAX_VALUE else FOLDED_LINES,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = {
                if (!open) {
                    overflows = it.hasVisualOverflow
                    hiddenFrom = if (it.hasVisualOverflow) it.getLineStart((it.lineCount - 1).coerceAtLeast(0)) else null
                }
            },
            modifier = if (mono) Modifier.padding(10.dp) else Modifier,
        )
    }
    if (mono) {
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) { shown() }
    } else {
        shown()
    }
    if (open || overflows) {
        FoldLink(
            when {
                open -> "▴  Show less"
                lines > FOLDED_LINES -> "▾  Show all $lines lines"
                else -> "▾  Show all"
            },
        ) { open = !open }
    }
    if (!open && risks.isNotEmpty()) {
        Text(
            "⚠ Further down: ${risks.joinToString(", ")}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun FoldLink(label: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
    )
}

@Composable
fun SessionSettingsSheet(
    state: ChatState,
    actions: ChatActions,
    /** The developer view or the standard one ([com.droidacp.core.chat.ChatView]). */
    developer: Boolean,
    /** How many messages a chat opens with from PlasmaLLM; null: the entire conversation. */
    historyLimit: Int?,
    /** "Show the open chat on TabDesk's desktop"; null: TabDesk isn't installed, so it isn't shown. */
    showOnTabDesk: Boolean?,
    /** "Show labels by the usage bars" under the message box. */
    usageLabels: Boolean,
    /** Opened from the context bar: scrolled to "Context", near the end. */
    atContext: Boolean = false,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val scroll = rememberScrollState()
        if (atContext) {
            // Once there's somewhere to scroll; with a short list it all shows anyway.
            LaunchedEffect(Unit) { scroll.animateScrollTo(snapshotFlow { scroll.maxValue }.first { it > 0 }) }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Session settings", style = MaterialTheme.typography.titleLarge)

            SectionTitle("View")
            ChoiceRow("Standard", "The conversation and its pictures", selected = !developer) { actions.setDeveloperView(false) }
            ChoiceRow("Developer", "Also the agent's tool calls, thinking and plans", selected = developer) { actions.setDeveloperView(true) }
            Text("For every agent on this device.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (state.plasmaLlm != null) {
                SectionTitle("When a chat opens")
                for (n in ViewSettings.HISTORY_CHOICES) {
                    val more = if (n == PlasmaLlm.DEFAULT_HISTORY) "Earlier ones load when you ask. The default." else "Earlier ones load when you ask."
                    ChoiceRow("The last $n messages", more, selected = historyLimit == n) { actions.setHistoryLimit(n) }
                }
                ChoiceRow(
                    "The entire conversation",
                    "Long chats can take minutes to open over mobile data, and use a lot of it.",
                    selected = historyLimit == null,
                ) { actions.setHistoryLimit(null) }
                Text(
                    if (state.offersShorterHistory) {
                        "For every PlasmaLLM agent on this device, from the next chat you open."
                    } else {
                        "This PlasmaLLM always sends the entire conversation. Update it to open chats with their last messages."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (showOnTabDesk != null) {
                SectionTitle("TabDesk's desktop")
                SwitchRow(
                    "Show the open chat on TabDesk's desktop",
                    "TabDesk's Pixel Person shows the chat open here: its look, what it's doing and the tool it's using.",
                    checked = showOnTabDesk,
                    onChange = actions::setShowOnTabDesk,
                )
                Text("For every agent on this device.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionTitle("Read aloud")
            ReadAloudSection()

            if (state.modes.isNotEmpty() && !state.hasModeConfigOption) {
                SectionTitle("Mode")
                for (mode in state.modes) {
                    ChoiceRow(mode.name, mode.description, selected = mode.id == state.currentModeId) { actions.setMode(mode.id) }
                }
            }

            for (option in state.configOptions) {
                when (option) {
                    is ConfigOption.Select -> {
                        SectionTitle(option.name)
                        val description = option.description
                        if (description != null) Text(description, style = MaterialTheme.typography.bodySmall)
                        var lastGroup: String? = null
                        for (choice in option.choices) {
                            val group = choice.group
                            if (group != null && group != lastGroup) {
                                Text(group, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
                                lastGroup = group
                            }
                            ChoiceRow(choice.name, choice.description, selected = choice.value == option.currentValue) {
                                actions.setConfig(option, choice.value)
                            }
                        }
                    }
                    is ConfigOption.Toggle -> SwitchRow(
                        option.name,
                        option.description,
                        checked = option.currentValue,
                        onChange = { actions.setConfig(option, it) },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            val usage = state.usage
            if (usage != null) {
                SectionTitle("Context")
                Text("${compactNumber(usage.used)} of ${compactNumber(usage.size)} tokens used")
                LinearProgressIndicator(progress = { usage.fraction }, modifier = Modifier.fillMaxWidth())
                val cost = usage.costAmount
                if (cost != null) Text("Cost so far: ${String.format("%.4f", cost)} ${usage.costCurrency ?: ""}", style = MaterialTheme.typography.bodySmall)
            }

            val plan = state.plan
            if (plan != null) {
                val now = rememberResetClock(plan)
                SectionTitle("Claude plan")
                Text("Your whole account's use, as claude.ai shows it.", style = MaterialTheme.typography.bodySmall)
                listOfNotNull(plan.session?.let { "5-hour session" to it }, plan.week?.let { "Week" to it }).forEach { (name, window) ->
                    val used = window.percentAt(now)
                    Text("$name: $used% used" + (resetWords(window, now)?.let { ", resets $it" } ?: ""), modifier = Modifier.padding(top = 4.dp))
                    LinearProgressIndicator(progress = { (used / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                }
            }
            if (usage != null || plan != null) {
                SwitchRow(
                    "Show labels by the usage bars",
                    "\"Chat 42%\", \"5 h 30%\" and \"Week 85%\" over the bars under the message box. Off: only the bars, a little lower.",
                    checked = usageLabels,
                    onChange = actions::setUsageLabels,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text("For every agent on this device.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionTitle("About this connection")
            SelectionContainer {
                Column {
                    InfoLine("Agent", listOfNotNull(state.agentName.takeIf { state.agent != null }, state.agentVersion).joinToString(" "))
                    val plasma = state.plasmaLlm
                    InfoLine(if (state.profile?.kind == ProfileKind.Bridge) "Bridge" else "Runs", state.profile?.address ?: "")
                    if (plasma != null) InfoLine("PlasmaLLM", listOfNotNull(plasma.version, "companion protocol ${plasma.protocol}").joinToString(", "))
                    InfoLine("Folder", state.folder ?: "")
                    InfoLine("Session", state.sessionId ?: "")
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Spacer(Modifier.width(1.dp))
    HorizontalDivider(Modifier.padding(top = 8.dp, bottom = 4.dp))
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

/** A setting with a switch: a tap anywhere on it, its words too, turns it on or off. */
@Composable
private fun SwitchRow(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun ChoiceRow(name: String, description: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.padding(vertical = 6.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(72.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}
