package com.droidacp.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droidacp.core.acp.ContentBlock
import com.droidacp.core.acp.Plan
import com.droidacp.core.acp.ToolCall
import com.droidacp.core.chat.ChatItem
import com.droidacp.core.chat.ChatView

@Composable
fun UserBubble(item: ChatItem.User) {
    // A message typed in the Claude app or claude.ai (Remote Control): Claude's orange, as
    // PlasmaLLM shows it; one sent while the agent worked, into its turn: purple, as there
    // too. Both kept faint behind the text, so it reads in light and dark themes.
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val accent = when {
        // Sent from another tab with /msg or /all (protocol 29): blue, as PlasmaLLM shows it.
        item.to != null -> Accent(ToTabsBlue, ToTabsBlueLight, ToTabsBlueDeep, "You – to ${item.to}")
        item.remote -> Accent(ClaudeOrange, ClaudeOrangeLight, ClaudeOrangeDeep, "You – remote message")
        item.steered -> Accent(SteeredPurple, SteeredPurpleLight, SteeredPurpleDeep, "You – while it worked")
        else -> null
    }
    val container = when {
        accent != null -> accent.fill.copy(alpha = if (dark) 0.22f else 0.14f).compositeOver(scheme.surface)
        // Kept on the computer until the agent's turn ends: not in the conversation yet.
        item.waiting -> scheme.surfaceVariant
        else -> scheme.primaryContainer
    }
    val content = when {
        accent != null -> scheme.onSurface
        item.waiting -> scheme.onSurfaceVariant
        else -> scheme.onPrimaryContainer
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Surface(
            color = container,
            contentColor = content,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp),
            border = when {
                accent != null -> BorderStroke(1.5.dp, accent.fill)
                item.waiting -> BorderStroke(1.dp, scheme.outline)
                else -> null
            },
            modifier = Modifier.widthIn(max = 600.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (accent != null) {
                    Text(
                        accent.heading,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        // Lighter in the dark theme and darker in the light one, for contrast on the fill.
                        color = if (dark) accent.light else accent.deep,
                    )
                } else if (item.waiting) {
                    Text(
                        "Waiting – it goes when the agent's turn ends",
                        style = MaterialTheme.typography.labelMedium,
                        fontStyle = FontStyle.Italic,
                    )
                }
                for (attachment in item.attachments) AttachmentView(attachment)
                if (item.text.isNotEmpty()) {
                    SelectionContainer { Text(item.text, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
    }
}

/** A user message's colour and heading: [fill] behind it, its heading [light] in the dark theme, [deep] in the light one. */
private class Accent(val fill: Color, val light: Color, val deep: Color, val heading: String)

/** Claude's orange, PlasmaLLM's colour for remote messages. */
private val ClaudeOrange = Color(0xFFD97757)
private val ClaudeOrangeLight = Color(0xFFE8957A)
private val ClaudeOrangeDeep = Color(0xFF9E4127)

/** PlasmaLLM's purple for a message sent while the agent worked (protocol 23). */
private val ToTabsBlue = Color(0xFF3498DB)
private val ToTabsBlueLight = Color(0xFF85C1E9)
private val ToTabsBlueDeep = Color(0xFF21618C)

private val SteeredPurple = Color(0xFF9B59B6)
private val SteeredPurpleLight = Color(0xFFC39BD3)
private val SteeredPurpleDeep = Color(0xFF6C3483)

@Composable
fun AgentMessage(item: ChatItem.Agent, reading: Boolean = false, onRead: (() -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (item.text.isNotEmpty()) {
            SelectionContainer { MarkdownText(item.text) }
        }
        for (attachment in item.attachments) AttachmentView(attachment)
        // At its end, "Read aloud" (code skipped), or "Stop reading" while it reads.
        if (onRead != null && item.text.isNotBlank()) {
            IconButton(onClick = onRead, modifier = Modifier.offset(x = (-8).dp).size(36.dp)) {
                Icon(
                    if (reading) VoiceIcons.Stop else VoiceIcons.Speaker,
                    contentDescription = if (reading) "Stop reading" else "Read aloud",
                    tint = if (reading) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun AttachmentView(block: ContentBlock) {
    when (block) {
        is ContentBlock.Image -> AgentImage(block)
        is ContentBlock.ResourceLink -> Text("📎 ${block.title ?: block.name}", style = MaterialTheme.typography.bodyMedium)
        is ContentBlock.Resource -> MonoBox(block.text ?: block.uri, label = fileName(block.uri))
        is ContentBlock.Audio -> Text("🔊 audio (${block.mimeType})", style = MaterialTheme.typography.bodySmall)
        is ContentBlock.Text -> Text(block.text)
        is ContentBlock.Other -> Text("(${block.type} content)", style = MaterialTheme.typography.bodySmall)
    }
}

/** A picture in the chat, at most 320 dp high; tapped, it opens full screen to zoom in ([ImageViewer]). */
@Composable
fun AgentImage(image: ContentBlock.Image) {
    val decoder = LocalImageDecoder.current
    val bitmap = remember(image.data) { decoder.decode(image.data, ImageDecoder.IN_CHAT) }
    var open by remember { mutableStateOf(false) }
    if (bitmap == null) {
        Text("🖼 image (${image.mimeType})", style = MaterialTheme.typography.bodySmall)
    } else {
        Image(
            bitmap = bitmap,
            contentDescription = "Image",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .heightIn(max = 320.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClickLabel = "Open full screen to zoom in") { open = true },
        )
        if (open) ImageViewer(bitmap, "Image", source = image, onDismiss = { open = false })
    }
}

/** A tool's pictures without its card, for the standard view ([ChatView]): a screenshot, an image it read. */
@Composable
fun ToolPictures(call: ToolCall) {
    val pictures = remember(call.content) { ChatView.picturesOf(call) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        for (picture in pictures) AgentImage(picture)
    }
}

/** The agent's private reasoning. Collapsed to one line unless tapped. */
@Composable
fun ThoughtView(item: ChatItem.Thought, live: Boolean) {
    var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { expanded = !expanded }
            .animateContentSize()
            .padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (live) "💭 Thinking…" else "💭 Thought", style = MaterialTheme.typography.labelLarge, color = color)
            Spacer(Modifier.width(4.dp))
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null, tint = color)
        }
        Text(
            text = if (expanded) item.text.trim() else item.text.trim().lineSequence().lastOrNull { it.isNotBlank() } ?: "",
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
            color = color,
            maxLines = if (expanded) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
        )
    }
}

@Composable
fun NoteView(item: ChatItem.Note) {
    val color = when (item.severity) {
        ChatItem.Severity.Error -> MaterialTheme.colorScheme.error
        ChatItem.Severity.Warning -> MaterialTheme.colorScheme.tertiary
        ChatItem.Severity.Info -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = item.text.trim(),
        style = MaterialTheme.typography.bodySmall,
        color = color,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 24.dp),
    )
}

/** The agent's current plan(s), shown as a collapsible bar above the conversation. */
@Composable
fun PlanBar(plans: Map<String, Plan>, modifier: Modifier = Modifier) {
    if (plans.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val entries = plans.values.flatMap { it.entries ?: emptyList() }
    val markdown = plans.values.mapNotNull { it.markdown }.joinToString("\n\n")
    val done = entries.count { it.status == "completed" }
    val current = entries.firstOrNull { it.status == "in_progress" }

    Surface(
        tonalElevation = 2.dp,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
    ) {
        Column(Modifier.clickable { expanded = !expanded }.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("📋 Plan", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        entries.isNotEmpty() && current != null -> "$done/${entries.size} · ${current.content}"
                        entries.isNotEmpty() -> "$done/${entries.size} done"
                        else -> "tap to view"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null)
            }
            if (entries.isNotEmpty()) {
                LinearProgressIndicator(
                    progress = { done.toFloat() / entries.size },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                )
            }
            if (expanded) {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (entry in entries) {
                        val mark = when (entry.status) {
                            "completed" -> "☑"
                            "in_progress" -> "◐"
                            else -> "☐"
                        }
                        Text(
                            "$mark  ${entry.content}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (entry.status == "in_progress") FontWeight.Bold else null,
                        )
                    }
                    if (markdown.isNotBlank()) MarkdownText(markdown)
                }
            }
        }
    }
}
