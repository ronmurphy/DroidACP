package com.droidacp.core.theme

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A colour in Oklch (Björn Ottosson's Oklab, in polar form): [l] is how light it looks, 0 to 1,
 * [c] how colourful (0 is grey; sRGB's most vivid is about 0.32), and [h] its hue in degrees.
 * Lightness here is perceptual, so two colours with the same [l] look equally light whatever
 * their hue, which is what lets a theme pick tones for any colour and keep text readable.
 */
data class Oklch(val l: Double, val c: Double, val h: Double) {
    /** As an opaque sRGB colour (0xAARRGGBB). Too colourful to show, its chroma is lowered until it fits: the lightness and hue stay. */
    fun toArgb(): Int {
        val lightness = l.coerceIn(0.0, 1.0)
        if (inGamut(lightness, c, h)) return pack(linear(lightness, c, h))
        var lo = 0.0
        var hi = c
        repeat(24) {
            val mid = (lo + hi) / 2
            if (inGamut(lightness, mid, h)) lo = mid else hi = mid
        }
        return pack(linear(lightness, lo, h))
    }

    companion object {
        /** [argb]'s colour (its alpha is ignored). */
        fun of(argb: Int): Oklch {
            val r = toLinear(argb shr 16 and 0xFF)
            val g = toLinear(argb shr 8 and 0xFF)
            val b = toLinear(argb and 0xFF)
            val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
            val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
            val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
            val hue = Math.toDegrees(atan2(bb, a)).let { if (it < 0) it + 360 else it }
            return Oklch(lightness, hypot(a, bb), hue)
        }

        private fun linear(l: Double, c: Double, h: Double): DoubleArray {
            val rad = Math.toRadians(h)
            val a = c * cos(rad)
            val b = c * sin(rad)
            val l3 = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
            val m3 = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
            val s3 = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
            return doubleArrayOf(
                4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3,
                -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3,
                -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3,
            )
        }

        private fun inGamut(l: Double, c: Double, h: Double): Boolean = linear(l, c, h).all { it >= -1e-6 && it <= 1 + 1e-6 }

        private fun pack(rgb: DoubleArray): Int {
            val (r, g, b) = rgb.map { (fromLinear(it.coerceIn(0.0, 1.0)) * 255).roundToInt().coerceIn(0, 255) }
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        private fun toLinear(channel: Int): Double {
            val v = channel / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }

        private fun fromLinear(v: Double): Double = if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - 0.055

        /** WCAG's relative luminance of [argb]. */
        fun luminance(argb: Int): Double =
            0.2126 * toLinear(argb shr 16 and 0xFF) + 0.7152 * toLinear(argb shr 8 and 0xFF) + 0.0722 * toLinear(argb and 0xFF)

        /** WCAG's contrast ratio between two colours, 1 to 21: 4.5 is enough for text, 3 for large text and outlines. */
        fun contrast(a: Int, b: Int): Double {
            val x = luminance(a)
            val y = luminance(b)
            return (max(x, y) + 0.05) / (min(x, y) + 0.05)
        }

        /** How far apart two hues are, 0 to 180 degrees. */
        fun hueDistance(a: Double, b: Double): Double {
            val d = ((a - b) % 360 + 360) % 360
            return min(d, 360 - d)
        }
    }
}
