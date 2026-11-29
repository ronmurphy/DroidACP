package com.droidacp.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color.TRANSPARENT
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidacp.DroidAcpApp
import com.droidacp.core.people.PixelPeople
import com.droidacp.core.theme.SchemeColors
import com.droidacp.core.theme.Seeds
import com.droidacp.core.theme.ThemeColours
import com.droidacp.core.theme.ThemeMode

// DroidACP's own colours: a warm orange theme that matches the launcher icon.

private val LightColors = lightColorScheme(
    primary = Color(0xFFA6461A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCD),
    onPrimaryContainer = Color(0xFF380D00),
    secondary = Color(0xFF77574B),
    tertiary = Color(0xFF6A5E2F),
    background = Color(0xFFFFF8F6),
    surface = Color(0xFFFFF8F6),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFB597),
    onPrimary = Color(0xFF5A1C00),
    primaryContainer = Color(0xFF7E2D05),
    onPrimaryContainer = Color(0xFFFFDBCD),
    secondary = Color(0xFFE7BEAE),
    tertiary = Color(0xFFD6C68D),
    background = Color(0xFF1A110E),
    surface = Color(0xFF1A110E),
)

/**
 * DroidACP's orange, as it always was, with the roles it never named (the sheets' and menus'
 * surfaces, the outlines) in the same warm greys instead of Material's lavender ones.
 */
private fun classic(dark: Boolean): ColorScheme {
    val own = if (dark) DarkColors else LightColors
    return SchemeColors.build(Seeds.fromAgent(listOf(0xA6461A)), dark).toColorScheme().copy(
        primary = own.primary,
        onPrimary = own.onPrimary,
        primaryContainer = own.primaryContainer,
        onPrimaryContainer = own.onPrimaryContainer,
        secondary = own.secondary,
        tertiary = own.tertiary,
        background = own.background,
        surface = own.surface,
        surfaceTint = own.primary,
    )
}

/** What the theme is made from, besides the user's two choices: the wallpaper's colours and the chat's agent. */
data class ThemeInputs(val wallpaper: List<Int>, val agent: String?)

/**
 * The colours for [colours] in light or [dark]. Each falls back to DroidACP's orange when it
 * has nothing to go on: Android's own before Android 12, a wallpaper that doesn't say its
 * colours, no agent yet, or an agent with no colours of its own.
 */
fun colorSchemeFor(context: Context, colours: ThemeColours, dark: Boolean, inputs: ThemeInputs): ColorScheme {
    val classic = classic(dark)
    return when (colours) {
        ThemeColours.Android ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                classic
            }
        ThemeColours.Wallpaper -> Seeds.fromWallpaper(inputs.wallpaper)?.let { SchemeColors.build(it, dark).toColorScheme() } ?: classic
        ThemeColours.Agent -> inputs.agent?.takeIf { it != "unknown" }
            ?.let { SchemeColors.build(Seeds.fromAgent(PixelPeople.default.agentColors(it)), dark).toColorScheme() }
            ?: classic
        ThemeColours.Classic -> classic
    }
}

// The navigation bar's scrims of enableEdgeToEdge() (three-button navigation).
private const val LIGHT_SCRIM = 0xE6FFFFFF.toInt()
private const val DARK_SCRIM = 0x801B1B1B.toInt()

/** Whether [mode] is dark now. */
@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.System -> isSystemInDarkTheme()
    ThemeMode.Light -> false
    ThemeMode.Dark -> true
}

/**
 * DroidACP's theme, as chosen in Theme (light or dark, and where its colours come from). With
 * [systemBars], the status and navigation bars follow it too, so a light theme on a dark
 * device still has dark icons.
 */
@Composable
fun DroidAcpTheme(systemBars: Boolean = true, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val app = DroidAcpApp.get(context)
    val mode by app.view.themeMode.collectAsStateWithLifecycle()
    val colours by app.view.themeColours.collectAsStateWithLifecycle()
    val wallpaper by app.wallpaper.colors.collectAsStateWithLifecycle()
    val agent by app.themeAgent.collectAsStateWithLifecycle()
    val dark = isDark(mode)
    val inputs = ThemeInputs(wallpaper, agent)
    val scheme = remember(colours, dark, inputs) { colorSchemeFor(context, colours, dark, inputs) }

    if (systemBars) {
        // enableEdgeToEdge()'s own styles, but by DroidACP's light or dark rather than the device's.
        val activity = LocalContext.current as? ComponentActivity
        LaunchedEffect(activity, dark) {
            activity?.enableEdgeToEdge(
                statusBarStyle = if (dark) SystemBarStyle.dark(TRANSPARENT) else SystemBarStyle.light(TRANSPARENT, TRANSPARENT),
                navigationBarStyle = if (dark) SystemBarStyle.dark(DARK_SCRIM) else SystemBarStyle.light(LIGHT_SCRIM, DARK_SCRIM),
            )
        }
    }
    // Compose's own "is the device dark?" (isSystemInDarkTheme) answers with DroidACP's choice
    // too, so the bottom sheets' windows give their status bars the same icons.
    val configuration = LocalConfiguration.current
    val themed = remember(configuration, dark) {
        Configuration(configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
    }
    CompositionLocalProvider(LocalConfiguration provides themed) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

// Every role is given, so light or dark makes no difference to which function builds it.
private fun SchemeColors.toColorScheme(): ColorScheme = lightColorScheme(
    primary = Color(primary),
    onPrimary = Color(onPrimary),
    primaryContainer = Color(primaryContainer),
    onPrimaryContainer = Color(onPrimaryContainer),
    inversePrimary = Color(inversePrimary),
    secondary = Color(secondary),
    onSecondary = Color(onSecondary),
    secondaryContainer = Color(secondaryContainer),
    onSecondaryContainer = Color(onSecondaryContainer),
    tertiary = Color(tertiary),
    onTertiary = Color(onTertiary),
    tertiaryContainer = Color(tertiaryContainer),
    onTertiaryContainer = Color(onTertiaryContainer),
    background = Color(background),
    onBackground = Color(onBackground),
    surface = Color(surface),
    onSurface = Color(onSurface),
    surfaceVariant = Color(surfaceVariant),
    onSurfaceVariant = Color(onSurfaceVariant),
    surfaceTint = Color(surfaceTint),
    inverseSurface = Color(inverseSurface),
    inverseOnSurface = Color(inverseOnSurface),
    error = Color(error),
    onError = Color(onError),
    errorContainer = Color(errorContainer),
    onErrorContainer = Color(onErrorContainer),
    outline = Color(outline),
    outlineVariant = Color(outlineVariant),
    scrim = Color(scrim),
    surfaceBright = Color(surfaceBright),
    surfaceContainer = Color(surfaceContainer),
    surfaceContainerHigh = Color(surfaceContainerHigh),
    surfaceContainerHighest = Color(surfaceContainerHighest),
    surfaceContainerLow = Color(surfaceContainerLow),
    surfaceContainerLowest = Color(surfaceContainerLowest),
    surfaceDim = Color(surfaceDim),
)
