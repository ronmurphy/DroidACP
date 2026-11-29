package com.droidacp.core

import com.droidacp.core.people.PixelPeople
import com.droidacp.core.theme.Oklch
import com.droidacp.core.theme.SchemeColors
import com.droidacp.core.theme.Seeds
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The themes' colours: Oklch, the colours picked from a wallpaper or an agent, and readable text. */
class ThemeColorsTest {
    private val people = PixelPeople.default

    private fun channels(c: Int) = listOf(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)

    @Test
    fun oklchGoesThereAndBack() {
        val random = Random(7)
        repeat(2000) {
            val c = random.nextInt() or (0xFF shl 24)
            val back = Oklch.of(c).toArgb()
            channels(c).zip(channels(back)).forEach { (a, b) -> assertTrue(abs(a - b) <= 1, "${c.toUInt().toString(16)} came back ${back.toUInt().toString(16)}") }
        }
        assertEquals(0.0, Oklch.of(0xFFFFFF).c, 1e-3)
        assertEquals(1.0, Oklch.of(0xFFFFFF).l, 1e-3)
        // Too colourful to show: the chroma gives way, the lightness and hue stay.
        val fitted = Oklch.of(Oklch(0.5, 0.5, 140.0).toArgb())
        assertEquals(0.5, fitted.l, 0.01)
        assertEquals(140.0, fitted.h, 2.0)
    }

    @Test
    fun contrastIsWcags() {
        assertEquals(21.0, Oklch.contrast(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 1e-6)
        assertEquals(1.0, Oklch.contrast(0xFF777777.toInt(), 0xFF777777.toInt()), 1e-9)
        assertEquals(4.48, Oklch.contrast(0xFF777777.toInt(), 0xFFFFFFFF.toInt()), 0.01)
        assertEquals(180.0, Oklch.hueDistance(10.0, 190.0))
        assertEquals(20.0, Oklch.hueDistance(350.0, 10.0))
    }

    @Test
    fun anAgentsAccentIsItsColourThatStandsOutMost() {
        // Gemini: blue, with its yellow (furthest round the wheel), not its red or green.
        val gemini = Seeds.fromAgent(people.agentColors("gemini"))
        assertEquals(Oklch.of(0x4285F4), gemini.main)
        assertEquals(Oklch.of(0xFBBC05), gemini.accent)
        // Claude has one colour: the accent is its hue turned 60 degrees.
        val claude = Seeds.fromAgent(people.agentColors("claude"))
        assertEquals(Oklch.of(0xD97757), claude.main)
        assertEquals((claude.main.h + 60) % 360, claude.accent.h, 1e-9)
    }

    @Test
    fun aWallpapersMainColourIsItsFirstColourfulOne() {
        assertNull(Seeds.fromWallpaper(emptyList()))
        // Black first, then blue and orange: blue leads, orange stands out against it.
        val night = Seeds.fromWallpaper(listOf(0x101012, 0x2B5FAA, 0xE08A2E))!!
        assertEquals(Oklch.of(0x2B5FAA), night.main)
        assertEquals(Oklch.of(0xE08A2E), night.accent)
        // Two blues: the second is too close to stand out, so the accent is turned 60 degrees.
        val sea = Seeds.fromWallpaper(listOf(0x1E3A5F, 0x6FA8DC))!!
        assertEquals(Oklch.of(0x1E3A5F), sea.main)
        assertEquals((sea.main.h + 60) % 360, sea.accent.h, 1e-9)
        // All grey: a grey theme.
        val grey = Seeds.fromWallpaper(listOf(0x333333, 0xCCCCCC))!!
        assertTrue(grey.main.c < Seeds.COLOURFUL)
    }

    @Test
    fun textIsReadableInEveryTheme() {
        val seeds = buildList {
            people.agents.forEach { add(it to Seeds.fromAgent(people.agentColors(it))) }
            for (h in 0 until 360 step 15) add("hue $h" to Seeds.fromAgent(listOf(Oklch(0.65, 0.2, h.toDouble()).toArgb())))
            listOf(0x000000, 0x202123, 0x7F7F7F, 0xF2F2F2, 0xFFFFFF, 0xFFFF00, 0x00FFFF, 0xFF00FF, 0x0000FF, 0x00FF00, 0xFF0000).forEach {
                add(it.toString(16) to Seeds.fromAgent(listOf(it)))
            }
            add("night" to Seeds.fromWallpaper(listOf(0x101012, 0x2B5FAA, 0xE08A2E))!!)
        }
        for ((name, s) in seeds) {
            for (dark in listOf(false, true)) {
                val scheme = SchemeColors.build(s, dark)
                for ((fg, bgs, min) in scheme.pairs) {
                    for (bg in bgs) {
                        val ratio = Oklch.contrast(fg, bg)
                        assertTrue(ratio >= min, "$name dark=$dark: ${fg.toUInt().toString(16)} on ${bg.toUInt().toString(16)} is $ratio, under $min")
                    }
                }
                val surface = Oklch.luminance(scheme.surface)
                if (dark) assertTrue(surface < 0.05, "$name: a dark surface") else assertTrue(surface > 0.8, "$name: a light surface")
            }
        }
    }

    @Test
    fun theThemeKeepsItsColours() {
        // Colourful: the primary colour keeps the main colour's hue, and the tertiary the accent's.
        val gemini = SchemeColors.build(Seeds.fromAgent(people.agentColors("gemini")), dark = false)
        assertEquals(Oklch.of(0x4285F4).h, Oklch.of(gemini.primary).h, 3.0)
        assertEquals(Oklch.of(0xFBBC05).h, Oklch.of(gemini.tertiary).h, 6.0)
        assertTrue(Oklch.of(gemini.primary).c > 0.09)
        // Codex's near-black: a grey theme.
        val codex = SchemeColors.build(Seeds.fromAgent(people.agentColors("codex")), dark = true)
        assertTrue(Oklch.of(codex.primary).c < 0.03, "${Oklch.of(codex.primary)}")
        assertNotNull(codex)
    }
}
