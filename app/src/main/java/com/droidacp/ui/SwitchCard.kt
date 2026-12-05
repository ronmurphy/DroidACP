package com.droidacp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.droidacp.core.acp.ModelSwitch
import kotlinx.coroutines.launch

/**
 * The agent's suggested switch of model (protocol 30), as the window's card: at `ask`, three
 * buttons; while it's under way, one line (with Cancel while waiting for the next compaction);
 * once final, PlasmaLLM's own words. [onAnswer] null: this screen can't answer (not connected).
 */
@Composable
fun SwitchCard(card: ModelSwitch, onAnswer: (suspend (key: String, choice: String) -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    // One answer at a time. PlasmaLLM sends the card's new state before its answer, so once
    // the answer is back (or refused) the buttons are the new state's.
    var answering by remember(card.key) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun answer(choice: String) {
        if (onAnswer == null || answering) return
        answering = true
        scope.launch {
            try {
                onAnswer(card.key, choice)
            } finally {
                answering = false
            }
        }
    }
    val enabled = onAnswer != null && !answering
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (card.asks) colors.secondaryContainer.copy(alpha = 0.5f) else colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (card.asks) colors.secondary.copy(alpha = 0.6f) else colors.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                card.asks -> {
                    Text("🔄 Switch to ${card.target}?", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    val who = card.agent.ifEmpty { "The agent" }
                    Text(
                        "$who suggests going on with ${card.target}" + (if (card.current.isNotEmpty()) " (now ${card.current})." else "."),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (card.why.isNotEmpty()) {
                        Text("“${card.why}”", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = colors.onSurfaceVariant)
                    }
                    card.tokensShort?.let { size ->
                        Text(
                            "Switching now would read the whole chat again ($size tokens) at full price; after compacting, only its summary.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(onClick = { answer(ModelSwitch.NOW) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text("Compact now and switch")
                    }
                    OutlinedButton(onClick = { answer(ModelSwitch.LATER) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text("Switch at the next compaction")
                    }
                    TextButton(onClick = { answer(ModelSwitch.KEEP) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text(if (card.current.isNotEmpty()) "Keep ${card.current}" else "Keep the model")
                    }
                }
                card.final -> Text("🔄 " + card.outcome.ifEmpty { finalWords(card) }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🔄 " + underWay(card), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    if (card.cancellable) {
                        TextButton(onClick = { answer(ModelSwitch.KEEP) }, enabled = enabled) { Text("Cancel") }
                    }
                }
            }
        }
    }
}

/** One line while the switch is under way. */
private fun underWay(card: ModelSwitch): String = when (card.state) {
    ModelSwitch.COMPACTING -> "Compacting when this turn ends, then switching to ${card.target}."
    ModelSwitch.WAITING -> "Switching to ${card.target} at the next compaction."
    ModelSwitch.SWITCHING -> "Switching to ${card.target}…"
    else -> "Switch to ${card.target}: ${card.state}."
}

/** A final state without PlasmaLLM's words (it always sends them; this is only a fallback). */
private fun finalWords(card: ModelSwitch): String = when (card.state) {
    "done" -> "Switched to ${card.target}."
    "kept" -> "Kept ${card.current.ifEmpty { "the model" }}."
    "replaced" -> "A newer suggestion took this one's place."
    else -> "The switch to ${card.target} didn't happen."
}
