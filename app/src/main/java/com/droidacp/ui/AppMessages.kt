package com.droidacp.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.droidacp.core.acp.PlasmaNote
import com.droidacp.core.chat.ChatItem

/**
 * PlasmaLLM's own violet, for its badge and the border of what it sent the agent by itself, as
 * its window draws them (AppBadge.qml, the user's pick on 2026-12-01). The user's purple, for a
 * message sent while the agent worked, stays theirs.
 */
private val AppViolet = Color(0xFFA580E0)

/** The badge's words: dark on the light violet in both themes. */
private val AppVioletInk = Color(0xFF1B1530)

/** "Plasma LLM" on a message the app sent the agent by itself, so it never reads as the user's or the agent's. */
@Composable
fun AppBadge() {
    Box(
        Modifier
            .background(AppViolet, RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 1.dp),
    ) {
        Text("Plasma LLM", style = MaterialTheme.typography.labelSmall, color = AppVioletInk, maxLines = 1, softWrap = false)
    }
}

/** The small picture after the badge on a folded line, as the window has one for each. */
fun PlasmaNote.icon(): ImageVector = when (this) {
    PlasmaNote.SEARCH -> Icons.Default.Search
    else -> Icons.Outlined.Info
}

/**
 * One of PlasmaLLM's own messages to the agent, folded to one line as its window folds it: the
 * badge, [icon] and [line] ("told the agent: this chat is 92% full"). A tap opens its words
 * ([body]). Never a bubble of the user's, even when it went in while the agent worked.
 */
@Composable
fun ToldFold(item: ChatItem.User, line: String, body: String, icon: ImageVector) {
    var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, AppViolet.copy(alpha = 0.45f), shape)
            .clickable(onClickLabel = if (expanded) "Fold the message" else "Show the message") { expanded = !expanded }
            .animateContentSize()
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppBadge()
            Spacer(Modifier.width(6.dp))
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(line, style = MaterialTheme.typography.labelLarge, color = color, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(4.dp))
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null, tint = color)
        }
        if (expanded) {
            SelectionContainer {
                Text(body, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
            }
        }
    }
}

/**
 * One of PlasmaLLM's own messages shown whole (a wake-up, the message after restart_app, the
 * scheduled restart's): its words under the badge and "sent automatically", in its violet.
 */
@Composable
fun AppMessage(body: String) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    Surface(
        color = AppViolet.copy(alpha = if (dark) 0.14f else 0.10f).compositeOver(scheme.surface),
        contentColor = scheme.onSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AppViolet.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppBadge()
                Spacer(Modifier.width(6.dp))
                Text("sent automatically", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            }
            SelectionContainer { Text(body, style = MaterialTheme.typography.bodyLarge) }
        }
    }
}
