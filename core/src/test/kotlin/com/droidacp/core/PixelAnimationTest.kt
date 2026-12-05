package com.droidacp.core

import com.droidacp.core.people.Look
import com.droidacp.core.people.Moment
import com.droidacp.core.people.PixelPeople
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Pixel People's frames and blink: worked out from the clock, and still means unchanged. */
class PixelAnimationTest {
    private val text = PixelPeople::class.java.getResourceAsStream("/com/droidacp/core/people/sprites.txt")!!.bufferedReader().use { it.readText() }
    private val people = PixelPeople.default

    // sprites.txt as a reader that doesn't animate sees it: no frame blocks, fps or blink lines.
    private fun withoutAnimation(text: String): String {
        val out = StringBuilder()
        var inFrame = false
        for (line in text.lines()) {
            val s = line.trim()
            when {
                inFrame -> if (s.isEmpty()) inFrame = false
                s == "frame" -> inFrame = true
                s.startsWith("fps ") || s.startsWith("blink ") -> {}
                else -> out.append(line).append('\n')
            }
        }
        return out.toString()
    }

    @Test
    fun theFileHasNoProblems() {
        assertEquals(emptyList(), people.problems)
    }

    @Test
    fun stillIsExactlyTheDrawingWithoutFrames() {
        // The guard: adding frames can't change any drawing a still person shows.
        val old = PixelPeople.parse(withoutAnimation(text))
        assertTrue(old.problems.isEmpty())
        val looks = listOf(Look()) +
            people.hairStyles.map { Look(hair = it) } +
            people.accessories.map { Look(accessories = listOf(it)) } +
            people.bottoms.map { Look(bottom = it, letter = 'D') }
        for (pose in people.poses) {
            for (look in looks) {
                val want = old.render(pose, look).pixels
                assertTrue(want.contentEquals(people.render(pose, look).pixels), "$pose $look")
                assertTrue(want.contentEquals(people.render(pose, look, Moment.STILL).pixels), "$pose $look still")
            }
        }
    }

    @Test
    fun aPhaseIsFnv1aOfTheTab() {
        // The same numbers as sprites.txt's example, for every app's copy.
        assertEquals(0x811c9dc5L, PixelPeople.phaseOf(""))
        assertEquals(0xe40c292cL, PixelPeople.phaseOf("a"))
        assertEquals(0x8990f585L, PixelPeople.phaseOf("godotproj"))
        assertEquals(0x497f4093L, PixelPeople.phaseOf("DroidACP"))
        assertEquals(PixelPeople.phaseOf("é"), PixelPeople.phaseOf("é"), "UTF-8")
    }

    @Test
    fun theDotsCountAndTheZzzRise() {
        // Thinking: 3 dots (the grid), 1, 2, at 2 a second.
        assertEquals(listOf(0, 1, 2, 0), listOf(0L, 500, 1000, 1500).map { people.moment("think", it, 0).frames["sign dots"] })
        // Asleep, at 1 a second: both, both, none, the small z.
        assertEquals(listOf(0, 1, 2, 3, 0), listOf(0L, 1000, 2000, 3000, 4000).map { people.moment("sleep", it, 0).frames["sign zzz"] })
        assertFalse(people.moment("sleep", 0, 0).blinking, "asleep, the eyes are closed already")
        val look = Look()
        val still = people.render("think", look).pixels
        assertFalse(still.contentEquals(people.render("think", look, people.moment("think", 500, 0)).pixels), "one dot")
        assertTrue(still.contentEquals(people.render("think", look, people.moment("think", 1500, 0)).pixels), "back to the grid")
        assertTrue(
            people.render("sleep", look).pixels.contentEquals(people.render("sleep", look, people.moment("sleep", 1000, 0)).pixels),
            "frame 1 of the zzz only holds",
        )
    }

    @Test
    fun thePainterMovesOnlyTheArmBrushAndStroke() {
        // A Godot project's plan: 12 frames at 4 a second (a 3 s loop), the brush one cell a frame along
        // the canvas, and the body and head never moving.
        assertEquals((0 until 12).toList(), (0 until 12).map { people.moment("paint", it * 250L, 0).frames["part paint-arm"] })
        assertEquals(0, people.moment("paint", 3000, 0).frames["part paint-arm"])
        val look = Look(letter = 'D', agent = "gemini")
        val still = people.render("paint", look).pixels
        val moved = mutableSetOf<Int>()
        for (k in 1 until 12) {
            val frame = people.render("paint", look, people.moment("paint", k * 250L, 0).copy(blinking = false)).pixels
            for (y in 0 until PixelPeople.SIZE) for (x in 0 until PixelPeople.SIZE) {
                val i = y * PixelPeople.SIZE + x
                if (x in 2..13 && y in 12..17) {
                    if (frame[i] != still[i]) moved += k
                } else {
                    assertEquals(still[i], frame[i], "frame $k: ($x, $y) is outside the arm, brush and stroke")
                }
            }
        }
        // Every frame but the two holds at the stroke's end and the hover moves something.
        assertEquals((1 until 12).toSet() - setOf(4, 5, 8), moved.filter { k ->
            val before = people.render("paint", look, people.moment("paint", (k - 1) * 250L, 0).copy(blinking = false)).pixels
            !before.contentEquals(people.render("paint", look, people.moment("paint", k * 250L, 0).copy(blinking = false)).pixels)
        }.toSet())
    }

    @Test
    fun theFrameComesFromTheClockAndThePhase() {
        val phase = PixelPeople.phaseOf("a")
        for (now in listOf(0L, 1_795_000_000_000L, 1_795_000_000_333L)) {
            assertEquals(people.moment("think", now + phase, 0), people.moment("think", now, phase))
        }
        assertEquals(people.moment("sleep", 1234, 0), people.moment("no-such-pose", 1234, 0), "an unknown pose is asleep")
    }

    @Test
    fun aBlinkClosesOpenEyesForAMoment() {
        val talk = people.moment("talk", 0, 0)
        assertTrue(talk.blinking)
        assertEquals(emptyMap(), talk.frames, "talking has nothing else that moves")
        assertFalse(people.moment("talk", 150, 0).blinking)
        assertTrue(people.moment("talk", 4000, 0).blinking)
        assertEquals(150L, people.nextChange("talk", 0, 0))
        assertEquals(4000L, people.nextChange("talk", 150, 0))
        // Only the eyes change: everything below the head is the same.
        val look = Look()
        val open = people.render("talk", look).pixels
        val shut = people.render("talk", look, talk).pixels
        val changed = open.indices.filter { open[it] != shut[it] }
        assertTrue(changed.isNotEmpty())
        assertTrue(changed.all { it / PixelPeople.SIZE in 3..13 }, "rows ${changed.map { it / PixelPeople.SIZE }.toSet()}")
        assertFalse(people.moment("laptop", 0, 0).blinking, "eyes down don't blink")
    }

    @Test
    fun stillPosesNeedNoClock() {
        for (pose in listOf("laptop", "book", "empty", "room")) {
            assertNull(people.nextChange(pose, 0, 0), pose)
            assertEquals(Moment.STILL, people.moment(pose, 123_456, 7), pose)
        }
    }

    @Test
    fun nextChangeIsTheNextEdge() {
        // Nothing changes before it, and something does at it.
        for (pose in listOf("think", "sleep", "talk")) {
            for (phase in listOf(0L, PixelPeople.phaseOf("a"))) {
                var t = 1_795_000_000_000L
                repeat(60) {
                    val m = people.moment(pose, t, phase)
                    val next = people.nextChange(pose, t, phase)!!
                    assertTrue(next > t, "$pose at $t")
                    assertEquals(m, people.moment(pose, next - 1, phase), "$pose before $next")
                    assertNotEquals(m, people.moment(pose, next, phase), "$pose at $next")
                    t += 137
                }
            }
        }
    }

    @Test
    fun aBadFrameOrBlinkStaysStill() {
        val badFrame = PixelPeople.parse(text.replaceFirst("_____k_____", "_____k____"))
        assertTrue(badFrame.problems.single().startsWith("sign dots: frame 2"), "${badFrame.problems}")
        // The whole sign stays still, not just that frame, since the frames build on each other.
        assertEquals(null, badFrame.moment("think", 500, 0).frames["sign dots"])
        assertEquals(0, badFrame.moment("sleep", 0, 0).frames["sign zzz"], "the zzz still move")

        val badBlink = PixelPeople.parse(text.replaceFirst("blink 150 4000", "blink 4000 150"))
        assertTrue(badBlink.problems.single().startsWith("face:"), "${badBlink.problems}")
        assertFalse(badBlink.moment("talk", 0, 0).blinking)
        assertNull(badBlink.nextChange("talk", 0, 0))

        val badFps = PixelPeople.parse(text.replaceFirst("fps 2", "fps 0"))
        assertTrue(badFps.problems.single().startsWith("sign dots: fps 0"), "${badFps.problems}")
        assertEquals(1, badFps.moment("think", 250, 0).frames["sign dots"], "the default, 4 a second")
    }
}
