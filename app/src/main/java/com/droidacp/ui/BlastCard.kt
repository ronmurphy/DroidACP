package com.droidacp.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.droidacp.core.acp.BlastFinding
import com.droidacp.core.acp.BlastReport
import com.droidacp.core.chat.ChatDigest
import com.droidacp.core.chat.ChatItem

/** blast_radius's amber, as PlasmaLLM's window marks the card (its theme's "neutral" colour). */
private val BlastAmber = Color(0xFFF0A30A)
private val BlastAmberLight = Color(0xFFF7C566)
private val BlastAmberDeep = Color(0xFF8A5A00)

/**
 * What blast_radius found after a turn, as PlasmaLLM's window shows it (its BlastCard.qml): a
 * heading, whether the agent was told, each finding in the user's format ("file > name > line -
 * reason (how)"), then the report's notes. A tap on a place shows the lines around it, when
 * PlasmaLLM sent them, since the phone can't open the laptop's files. "Not a problem" means
 * it isn't shown or told to the agent again in this project; Undo takes that back. With no
 * [onMark] (an older PlasmaLLM, or not connected), there are no buttons.
 */
@Composable
fun BlastCard(report: BlastReport, marks: Map<String, Boolean>, onMark: ((key: String, notAProblem: Boolean) -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val clipboard = LocalClipboardManager.current
    val marked = { f: BlastFinding -> marks[f.key] ?: f.notAProblem }
    val allMarked = report.findings.all(marked)
    Surface(
        color = BlastAmber.copy(alpha = if (allMarked) 0.05f else if (dark) 0.16f else 0.12f).compositeOver(scheme.surface),
        contentColor = scheme.onSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, BlastAmber.copy(alpha = if (allMarked) 0.25f else 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = if (dark) BlastAmberLight else BlastAmberDeep, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(report.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { clipboard.setText(AnnotatedString(report.text)) }) {
                    Text("Copy", style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(report.toldText, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
            for (finding in report.findings) {
                FindingRow(finding, marked(finding), dark, onMark)
            }
            for (note in report.notes) {
                Text(note, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
            }
        }
    }
}

@Composable
private fun FindingRow(finding: BlastFinding, notAProblem: Boolean, dark: Boolean, onMark: ((String, Boolean) -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable(finding.key, finding.line) { mutableStateOf(false) }
    val code = finding.code
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = if (dark) BlastAmberLight else BlastAmberDeep, fontWeight = FontWeight.Medium)) { append(finding.place) }
        append(" - ${finding.reason} ")
        withStyle(SpanStyle(color = scheme.onSurfaceVariant)) { append("(${finding.how})") }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .animateContentSize(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Faded and struck through once it's not a problem; its Undo stays as clear as ever.
            Row(
                Modifier
                    .weight(1f)
                    .alpha(if (notAProblem) 0.55f else 1f)
                    .clip(RoundedCornerShape(6.dp))
                    .then(if (code != null) Modifier.clickable(role = Role.Button, onClickLabel = if (open) "Hide the code" else "Show the code") { open = !open } else Modifier)
                    .heightIn(min = 40.dp)
                    .padding(vertical = 4.dp),
            ) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium.copy(textDecoration = if (notAProblem) TextDecoration.LineThrough else null),
                    modifier = Modifier.weight(1f),
                )
                if (code != null) {
                    Icon(
                        if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (onMark != null) {
                TextButton(onClick = { onMark(finding.key, !notAProblem) }) {
                    Text(if (notAProblem) "Undo" else "Not a problem", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        if (open && code != null) CodeLines(code.first, code.lines, finding.line)
    }
}

/** The lines around a finding, numbered, its own line marked. */
@Composable
private fun CodeLines(first: Int, lines: List<String>, at: Int) {
    val scheme = MaterialTheme.colorScheme
    val width = (first + lines.size - 1).toString().length
    val mark = BlastAmber.copy(alpha = if (scheme.surface.luminance() < 0.5f) 0.22f else 0.18f)
    Surface(color = scheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 2.dp)) {
        BoxWithConstraints {
            // As wide as the longest line, and at least the box: the marked line's band goes all the way.
            Column(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp)
                    .widthIn(min = maxWidth)
                    .width(IntrinsicSize.Max),
            ) {
                lines.forEachIndexed { i, line ->
                    val number = first + i
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = scheme.onSurfaceVariant.copy(alpha = 0.7f))) { append(number.toString().padStart(width) + "  ") }
                            append(line)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (number == at) FontWeight.Bold else null,
                        color = scheme.onSurfaceVariant,
                        softWrap = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (number == at) Modifier.background(mark) else Modifier)
                            .padding(horizontal = 10.dp),
                    )
                }
            }
        }
    }
}

/**
 * PlasmaLLM's message to the agent about what blast_radius found, folded to one line as the
 * window folds it, since it's the app's words, not the user's. A tap opens it. [card]: the card
 * read from its own list, when none PlasmaLLM sent came before it.
 */
@Composable
fun BlastToldView(item: ChatItem.User, card: BlastReport?, marks: Map<String, Boolean>, onMark: ((String, Boolean) -> Unit)?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (card != null) BlastCard(card, marks, onMark)
        ToldFold(item, ChatDigest.BLAST_TOLD, Icons.Default.Warning)
    }
}

/**
 * One of PlasmaLLM's own messages to the agent ([item]), folded to one line, [title], as the
 * window folds it: blast_radius's, and its warnings about the chat's context and the Claude
 * plan's use. Never a bubble of the user's, even when it went in while the agent worked. A tap
 * opens the message, without its "[From Plasma LLM] ".
 */
@Composable
fun ToldFold(item: ChatItem.User, title: String, icon: ImageVector = Icons.Outlined.Info) {
    var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClickLabel = if (expanded) "Fold the message" else "Show the message") { expanded = !expanded }
            .animateContentSize()
            .padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, color = color, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(4.dp))
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null, tint = color)
        }
        if (expanded) {
            SelectionContainer {
                Text(
                    item.text.removePrefix("[From Plasma LLM] ").trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = color,
                    modifier = Modifier.padding(start = 22.dp, top = 4.dp),
                )
            }
        }
    }
}
