package com.droidacp.data

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The home screen wallpaper's colours, as Android works them out (WallpaperColors: its main
 * colour first, then up to two more), kept up to date when the wallpaper changes. Empty before
 * Android 8.1, or when the wallpaper doesn't say (some live wallpapers). For the theme's
 * "From the wallpaper" colours.
 */
class WallpaperColours(context: Context) {
    private val _colors = MutableStateFlow<List<Int>>(emptyList())
    val colors: StateFlow<List<Int>> = _colors.asStateFlow()

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) watch(context.applicationContext)
    }

    @RequiresApi(Build.VERSION_CODES.O_MR1)
    private fun watch(context: Context) {
        try {
            val manager = WallpaperManager.getInstance(context)
            _colors.value = manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.let(::argbOf).orEmpty()
            manager.addOnColorsChangedListener({ colors, which ->
                if (which and WallpaperManager.FLAG_SYSTEM != 0) _colors.value = colors?.let(::argbOf).orEmpty()
            }, Handler(Looper.getMainLooper()))
        } catch (e: RuntimeException) {
            // No wallpaper service (some devices and emulators): DroidACP's orange is used instead.
            Log.w("WallpaperColours", "Couldn't read the wallpaper's colours", e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.O_MR1)
    private fun argbOf(colors: WallpaperColors): List<Int> =
        listOfNotNull(colors.primaryColor, colors.secondaryColor, colors.tertiaryColor).map { it.toArgb() }
}
