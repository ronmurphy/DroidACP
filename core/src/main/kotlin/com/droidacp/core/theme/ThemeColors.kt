package com.droidacp.core.theme

import kotlin.math.min

/** Light or dark: as the device has it, or always one. */
enum class ThemeMode(val id: String) {
    System("system"),
    Light("light"),
    Dark("dark");

    companion object {
        fun of(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: System
    }
}

/** Where the theme's colours come from. */
enum class ThemeColours(val id: String) {
    /** Android's own, picked from the wallpaper (Material You, Android 12 and later). */
    Android("android"),

    /** DroidACP's pick from the wallpaper: its main colour, and the one that stands out most against it. */
    Wallpaper("wallpaper"),

    /** The open chat's agent, as its Pixel People bar has them (`agent` lines in sprites.txt). */
    Agent("agent"),

    /** DroidACP's own orange, as its icon. */
    Classic("classic");

    companion object {
        fun of(id: String?, default: ThemeColours): ThemeColours = entries.firstOrNull { it.id == id } ?: default
    }
}

/** The two colours a theme is built from: [main], for most of it, and [accent], for what stands out. */
data class Seeds(val main: Oklch, val accent: Oklch) {
    companion object {
        /** Colourful enough to give a theme its colour; below it, a colour counts as grey. */
        const val COLOURFUL = 0.04

        /** Hues closer than this are the same colour, as far as an accent goes. */
        private const val APART = 30.0

        /**
         * From a wallpaper's colours, its main one first (as Android's WallpaperColors gives
         * them), or null when it has none. The main colour is the first colourful one (a grey
         * or black first colour gives way to a colourful second); the accent is the one that
         * stands out most against it.
         */
        fun fromWallpaper(colors: List<Int>): Seeds? {
            if (colors.isEmpty()) return null
            val all = colors.map(Oklch::of)
            val main = all.indexOfFirst { it.c >= COLOURFUL }.takeIf { it >= 0 } ?: 0
            return Seeds(all[main], accentFor(all[main], all.filterIndexed { i, _ -> i != main }))
        }

        /**
         * From an agent's colours (its Pixel People bar): the first is its own, the main one,
         * and the accent is the one that stands out most against it, as Gemini's yellow does
         * against its blue.
         */
        fun fromAgent(colors: List<Int>): Seeds {
            val all = colors.ifEmpty { listOf(0xA6461A) }.map(Oklch::of)
            return Seeds(all.first(), accentFor(all.first(), all.drop(1)))
        }

        /**
         * The colour that stands out most against [main]: of [others], the colourful one whose
         * hue is furthest from it (and more so the more colourful it is), else [main]'s hue
         * turned 60 degrees, as Material's tertiary colour is.
         */
        private fun accentFor(main: Oklch, others: List<Oklch>): Oklch =
            others
                .filter { it.c >= COLOURFUL && Oklch.hueDistance(it.h, main.h) >= APART }
                .maxByOrNull { Oklch.hueDistance(it.h, main.h) * min(it.c, 0.15) }
                ?: main.copy(h = (main.h + 60) % 360)
    }
}

/**
 * Every colour role of a Material 3 theme, as opaque 0xAARRGGBB. Built by [build] so that text
 * is readable on whatever it's on: 4.5 to 1 or better for text, 3 to 1 for outlines.
 */
data class SchemeColors(
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val inversePrimary: Int,
    val secondary: Int,
    val onSecondary: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val tertiary: Int,
    val onTertiary: Int,
    val tertiaryContainer: Int,
    val onTertiaryContainer: Int,
    val background: Int,
    val onBackground: Int,
    val surface: Int,
    val onSurface: Int,
    val surfaceVariant: Int,
    val onSurfaceVariant: Int,
    val surfaceTint: Int,
    val inverseSurface: Int,
    val inverseOnSurface: Int,
    val error: Int,
    val onError: Int,
    val errorContainer: Int,
    val onErrorContainer: Int,
    val outline: Int,
    val outlineVariant: Int,
    val scrim: Int,
    val surfaceBright: Int,
    val surfaceContainer: Int,
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val surfaceContainerLow: Int,
    val surfaceContainerLowest: Int,
    val surfaceDim: Int,
) {
    /** Each text or outline colour, the colours it's shown on, and the contrast it needs there. */
    val pairs: List<Triple<Int, List<Int>, Double>>
        get() {
            val surfaces = listOf(
                background, surface, surfaceBright, surfaceDim, surfaceContainerLowest, surfaceContainerLow,
                surfaceContainer, surfaceContainerHigh, surfaceContainerHighest,
            )
            return listOf(
                Triple(onPrimary, listOf(primary), TEXT),
                Triple(onPrimaryContainer, listOf(primaryContainer), TEXT),
                Triple(onSecondary, listOf(secondary), TEXT),
                Triple(onSecondaryContainer, listOf(secondaryContainer), TEXT),
                Triple(onTertiary, listOf(tertiary), TEXT),
                Triple(onTertiaryContainer, listOf(tertiaryContainer), TEXT),
                Triple(onError, listOf(error), TEXT),
                Triple(onErrorContainer, listOf(errorContainer), TEXT),
                Triple(onBackground, listOf(background), TEXT),
                Triple(onSurface, surfaces + surfaceVariant, TEXT),
                Triple(onSurfaceVariant, surfaces + surfaceVariant, TEXT),
                Triple(primary, surfaces, TEXT),
                Triple(tertiary, surfaces, LARGE),
                Triple(error, surfaces, TEXT),
                Triple(outline, surfaces, LARGE),
                Triple(inverseOnSurface, listOf(inverseSurface), TEXT),
                Triple(inversePrimary, listOf(inverseSurface), LARGE),
            )
        }

    companion object {
        /** WCAG AA for text, and for large text and outlines. */
        const val TEXT = 4.5
        const val LARGE = 3.0

        /**
         * A theme from [seeds]: [Seeds.main] gives the primary colour and, much quieter, the
         * secondary one and the greys; [Seeds.accent] the tertiary one. A grey main colour (as
         * Codex's near-black) makes a grey theme. The tones are chosen by perceived lightness
         * (Oklch), then nudged until every text colour reads on what it's shown on.
         */
        fun build(seeds: Seeds, dark: Boolean): SchemeColors {
            val main = seeds.main
            val colourful = main.c >= Seeds.COLOURFUL
            val pc = if (colourful) main.c.coerceIn(0.09, 0.16) else min(main.c, 0.02)
            val primary = Tones(main.h, pc)
            val secondary = Tones(main.h, if (colourful) (pc / 3).coerceAtLeast(0.03) else pc)
            val accent = seeds.accent
            val tertiary = Tones(accent.h, if (accent.c >= Seeds.COLOURFUL) accent.c.coerceIn(0.07, 0.14) else if (colourful) pc * 0.8 else pc)
            val neutral = Tones(main.h, min(pc / 10, 0.012))
            val variant = Tones(main.h, min(pc / 5, 0.025))
            val error = Tones(27.0, 0.19)

            // Oklch lightness of each role, light and dark.
            fun t(light: Double, darkL: Double) = if (dark) darkL else light

            val surfaces = Surfaces(
                background = neutral.at(t(0.985, 0.20)),
                surface = neutral.at(t(0.985, 0.20)),
                bright = neutral.at(t(0.985, 0.36)),
                dim = neutral.at(t(0.90, 0.20)),
                lowest = neutral.at(t(1.0, 0.16)),
                low = neutral.at(t(0.97, 0.22)),
                container = neutral.at(t(0.955, 0.24)),
                high = neutral.at(t(0.94, 0.28)),
                highest = neutral.at(t(0.925, 0.32)),
                variant = variant.at(t(0.92, 0.32)),
            )
            val onSurfaces = surfaces.all

            val primaryColor = primary.readable(t(0.50, 0.80), onSurfaces, TEXT)
            val secondaryColor = secondary.readable(t(0.52, 0.80), onSurfaces, LARGE)
            val tertiaryColor = tertiary.readable(t(0.52, 0.80), onSurfaces, LARGE)
            val errorColor = error.readable(t(0.52, 0.78), onSurfaces, TEXT)
            val primaryContainer = primary.at(t(0.92, 0.38))
            val secondaryContainer = secondary.at(t(0.92, 0.36))
            val tertiaryContainer = tertiary.at(t(0.92, 0.38))
            val errorContainer = error.at(t(0.92, 0.40))
            val inverseSurface = neutral.at(t(0.30, 0.92))

            return SchemeColors(
                primary = primaryColor,
                onPrimary = primary.readable(t(1.0, 0.30), listOf(primaryColor), TEXT, lighter = !dark),
                primaryContainer = primaryContainer,
                onPrimaryContainer = primary.readable(t(0.30, 0.92), listOf(primaryContainer), TEXT, lighter = dark),
                inversePrimary = primary.readable(t(0.82, 0.50), listOf(inverseSurface), LARGE, lighter = !dark),
                secondary = secondaryColor,
                onSecondary = secondary.readable(t(1.0, 0.30), listOf(secondaryColor), TEXT, lighter = !dark),
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = secondary.readable(t(0.30, 0.92), listOf(secondaryContainer), TEXT, lighter = dark),
                tertiary = tertiaryColor,
                onTertiary = tertiary.readable(t(1.0, 0.30), listOf(tertiaryColor), TEXT, lighter = !dark),
                tertiaryContainer = tertiaryContainer,
                onTertiaryContainer = tertiary.readable(t(0.30, 0.92), listOf(tertiaryContainer), TEXT, lighter = dark),
                background = surfaces.background,
                onBackground = neutral.readable(t(0.22, 0.92), onSurfaces, TEXT),
                surface = surfaces.surface,
                onSurface = neutral.readable(t(0.22, 0.92), onSurfaces, TEXT),
                surfaceVariant = surfaces.variant,
                onSurfaceVariant = variant.readable(t(0.42, 0.80), onSurfaces, TEXT),
                surfaceTint = primaryColor,
                inverseSurface = inverseSurface,
                inverseOnSurface = neutral.readable(t(0.96, 0.30), listOf(inverseSurface), TEXT, lighter = !dark),
                error = errorColor,
                onError = error.readable(t(1.0, 0.30), listOf(errorColor), TEXT, lighter = !dark),
                errorContainer = errorContainer,
                onErrorContainer = error.readable(t(0.30, 0.92), listOf(errorContainer), TEXT, lighter = dark),
                outline = variant.readable(t(0.60, 0.62), onSurfaces, LARGE),
                outlineVariant = variant.at(t(0.85, 0.38)),
                scrim = 0xFF000000.toInt(),
                surfaceBright = surfaces.bright,
                surfaceContainer = surfaces.container,
                surfaceContainerHigh = surfaces.high,
                surfaceContainerHighest = surfaces.highest,
                surfaceContainerLow = surfaces.low,
                surfaceContainerLowest = surfaces.lowest,
                surfaceDim = surfaces.dim,
            )
        }
    }
}

private class Surfaces(
    val background: Int,
    val surface: Int,
    val bright: Int,
    val dim: Int,
    val lowest: Int,
    val low: Int,
    val container: Int,
    val high: Int,
    val highest: Int,
    val variant: Int,
) {
    val all: List<Int> get() = listOf(background, surface, bright, dim, lowest, low, container, high, highest, variant)
}

/** One hue at one chroma, at any lightness. */
private class Tones(val h: Double, val c: Double) {
    fun at(l: Double): Int = Oklch(l, c, h).toArgb()

    /**
     * This colour at lightness [l], or moved away from [backgrounds] until it has [min]
     * contrast with each: darker on light backgrounds, lighter on dark ones, unless [lighter]
     * says which way.
     */
    fun readable(l: Double, backgrounds: List<Int>, min: Double, lighter: Boolean? = null): Int {
        val up = lighter ?: (backgrounds.map(Oklch::luminance).average() < 0.18)
        var lightness = l
        while (true) {
            val color = at(lightness)
            if (backgrounds.all { Oklch.contrast(color, it) >= min }) return color
            if (lightness <= 0.0 || lightness >= 1.0) return color
            lightness = (if (up) lightness + 0.01 else lightness - 0.01).coerceIn(0.0, 1.0)
        }
    }
}
