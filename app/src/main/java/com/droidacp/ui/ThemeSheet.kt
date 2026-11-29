package com.droidacp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidacp.DroidAcpApp
import com.droidacp.core.theme.ThemeColours
import com.droidacp.core.theme.ThemeMode
import com.droidacp.data.ViewSettings

/**
 * Theme, from the More menu: light or dark, and where the colours come from (Android's own,
 * the wallpaper's, the chat's agent's, or DroidACP's orange), each with a few dots of what it
 * gives. A choice shows at once, here too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = DroidAcpApp.get(context)
    val view = app.view
    val mode by view.themeMode.collectAsStateWithLifecycle()
    val colours by view.themeColours.collectAsStateWithLifecycle()
    val wallpaper by app.wallpaper.colors.collectAsStateWithLifecycle()
    val agent by app.themeAgent.collectAsStateWithLifecycle()
    val dark = isDark(mode)
    val inputs = ThemeInputs(wallpaper, agent)
    fun scheme(c: ThemeColours) = colorSchemeFor(context, c, dark, inputs)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Theme", style = MaterialTheme.typography.titleLarge)

            Heading("Light or dark")
            ThemeChoice("As the device", "Follows Android's dark theme setting.", mode == ThemeMode.System) { view.setThemeMode(ThemeMode.System) }
            ThemeChoice("Light", null, mode == ThemeMode.Light) { view.setThemeMode(ThemeMode.Light) }
            ThemeChoice("Dark", null, mode == ThemeMode.Dark) { view.setThemeMode(ThemeMode.Dark) }

            Heading("Colours")
            if (ViewSettings.ANDROID_COLOURS) {
                ThemeChoice(
                    "Android's colours",
                    "The ones Android picks from your wallpaper (Material You), as other apps have.",
                    colours == ThemeColours.Android,
                    scheme(ThemeColours.Android),
                ) { view.setThemeColours(ThemeColours.Android) }
            }
            ThemeChoice(
                "From the wallpaper",
                if (wallpaper.isEmpty()) {
                    "Your wallpaper doesn't say what its colours are, so DroidACP's orange shows instead."
                } else {
                    "DroidACP's pick: your wallpaper's main colour, and the one that stands out most against it, with text kept easy to read."
                },
                colours == ThemeColours.Wallpaper,
                scheme(ThemeColours.Wallpaper),
            ) { view.setThemeColours(ThemeColours.Wallpaper) }
            ThemeChoice(
                "The agent's colours",
                when (val a = agent) {
                    null -> "The chat's agent, in its Pixel Person's colours. Until a chat opens, DroidACP's orange."
                    "unknown" -> "The chat's agent, in its Pixel Person's colours. This one has none of its own, so DroidACP's orange shows."
                    else -> "The chat's agent, in its Pixel Person's colours: now ${a.replaceFirstChar { it.uppercase() }}'s. They change with the agent."
                },
                colours == ThemeColours.Agent,
                scheme(ThemeColours.Agent),
            ) { view.setThemeColours(ThemeColours.Agent) }
            ThemeChoice("DroidACP orange", "The colours of DroidACP's icon.", colours == ThemeColours.Classic, scheme(ThemeColours.Classic)) {
                view.setThemeColours(ThemeColours.Classic)
            }
            Text(
                "For every chat on this device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun ThemeChoice(name: String, description: String?, selected: Boolean, preview: ColorScheme? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(end = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (preview != null) {
            // What it gives: its main colour, a container of it, and its accent.
            Row(Modifier.padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (color in listOf(preview.primary, preview.primaryContainer, preview.tertiary)) {
                    Box(
                        Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(color)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    )
                }
            }
        }
    }
}
