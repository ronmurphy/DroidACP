package com.droidacp.data

import android.content.Context
import android.os.Build
import com.droidacp.core.acp.PlasmaLlm
import com.droidacp.core.theme.ThemeColours
import com.droidacp.core.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How chats look on this device, for every agent ([com.droidacp.core.chat.ChatView]): the
 * developer view, with the agent's tool calls, thinking and plans, or the standard one,
 * with just the conversation and its pictures.
 *
 * A device that had agents before the choice existed keeps the developer view it always
 * had; a new one starts with the standard view. [hadAgents] is asked only that first time.
 * And how much of a chat's history opens with it ([historyLimit]), whether TabDesk's
 * desktop may show the open chat's Pixel Person ([showOnTabDesk]), and the theme
 * ([themeMode], [themeColours]).
 */
class ViewSettings(context: Context, hadAgents: () -> Boolean) {
    private val prefs = context.getSharedPreferences("view", Context.MODE_PRIVATE)

    private val _developer = MutableStateFlow(
        if (prefs.contains(KEY_DEVELOPER)) {
            prefs.getBoolean(KEY_DEVELOPER, true)
        } else {
            hadAgents().also { prefs.edit().putBoolean(KEY_DEVELOPER, it).apply() }
        },
    )
    val developer: StateFlow<Boolean> = _developer.asStateFlow()

    fun setDeveloper(on: Boolean) {
        _developer.value = on
        prefs.edit().putBoolean(KEY_DEVELOPER, on).apply()
    }

    private val _historyLimit = MutableStateFlow(prefs.getInt(KEY_HISTORY, PlasmaLlm.DEFAULT_HISTORY).takeIf { it > 0 })

    /**
     * How many messages a chat opens with from PlasmaLLM (protocol 22): its last ones, with
     * earlier ones on "Load earlier", or null for the entire conversation.
     */
    val historyLimit: StateFlow<Int?> = _historyLimit.asStateFlow()

    fun setHistoryLimit(limit: Int?) {
        _historyLimit.value = limit
        prefs.edit().putInt(KEY_HISTORY, limit ?: ENTIRE).apply()
    }

    private val _showOnTabDesk = MutableStateFlow(prefs.getBoolean(KEY_TABDESK, true))

    /**
     * "Show the open chat on TabDesk's desktop": TabDesk's Pixel Person item gets the open
     * chat's look and what it's doing (the people link). On unless switched off.
     */
    val showOnTabDesk: StateFlow<Boolean> = _showOnTabDesk.asStateFlow()

    fun setShowOnTabDesk(on: Boolean) {
        _showOnTabDesk.value = on
        prefs.edit().putBoolean(KEY_TABDESK, on).apply()
    }

    private val _usageLabels = MutableStateFlow(prefs.getBoolean(KEY_USAGE_LABELS, true))

    /** "Show labels by the usage bars" ("Chat 42%", "5 h 30%", "Week 85%"): on unless switched off. */
    val usageLabels: StateFlow<Boolean> = _usageLabels.asStateFlow()

    fun setUsageLabels(on: Boolean) {
        _usageLabels.value = on
        prefs.edit().putBoolean(KEY_USAGE_LABELS, on).apply()
    }

    private val _themeMode = MutableStateFlow(ThemeMode.of(prefs.getString(KEY_THEME_MODE, null)))

    /** Light or dark: as the device has it (the default), or always one. */
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString(KEY_THEME_MODE, mode.id).apply()
    }

    private val _themeColours = MutableStateFlow(
        ThemeColours.of(prefs.getString(KEY_THEME_COLOURS, null), DEFAULT_COLOURS).takeIf { it != ThemeColours.Android || ANDROID_COLOURS } ?: DEFAULT_COLOURS,
    )

    /** Where the theme's colours come from: Android's own from Android 12 (as before themes), else DroidACP's orange. */
    val themeColours: StateFlow<ThemeColours> = _themeColours.asStateFlow()

    fun setThemeColours(colours: ThemeColours) {
        _themeColours.value = colours
        prefs.edit().putString(KEY_THEME_COLOURS, colours.id).apply()
    }

    /** The last chat's agent (a key of sprites.txt's colours), for the agent's colours with no chat open. */
    var lastThemeAgent: String?
        get() = prefs.getString(KEY_THEME_AGENT, null)
        set(value) {
            prefs.edit().putString(KEY_THEME_AGENT, value).apply()
        }

    companion object {
        /** Android picks colours from the wallpaper itself (Material You). */
        val ANDROID_COLOURS = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        private val DEFAULT_COLOURS = if (ANDROID_COLOURS) ThemeColours.Android else ThemeColours.Classic

        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_THEME_COLOURS = "theme_colours"
        private const val KEY_THEME_AGENT = "theme_agent"
        private const val KEY_DEVELOPER = "developer"
        private const val KEY_HISTORY = "history"
        private const val KEY_TABDESK = "show_on_tabdesk"
        private const val KEY_USAGE_LABELS = "usage_labels"
        private const val ENTIRE = 0

        /** The choices in Session settings, the default among them. */
        val HISTORY_CHOICES = listOf(25, PlasmaLlm.DEFAULT_HISTORY, 100, 250)
    }
}
