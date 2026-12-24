package com.jono.flick.wear

import com.jono.flick.Doing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** On a Pixel Watch 1: 384 px across, 2 px to a dp. */
class WheelTest {
    private fun ring(at: Long = 1) = Doing.Ring(
        at, null, Doing.Up("p1/a", "Pack bags", "until 5:20", "CURRENT", "DO"), false,
        listOf(
            Doing.Group("Body", listOf(Doing.Act(3, "Eat", ""), Doing.Act(4, "Move", ""), Doing.Act(5, "Rest", ""))),
            Doing.Group("Work", listOf(Doing.Act(9, "Work", ""))),
        ),
        listOf(Doing.Pick.NOTHING, Doing.Pick.NOTE),
    )

    private fun wheel(r: Float = 192f) = Wheel(r, 2f).apply { use(ring()) }

    private var t = 0L

    /** Draws through [pts] (offsets from the centre) and lifts; [hold] keeps still at the end first. */
    private fun Wheel.stroke(vararg pts: Pair<Float, Float>, hold: Boolean = false, lift: Boolean = true): Wheel.Out {
        fun x(v: Float) = centre.x + v
        down(x(pts[0].first), x(pts[0].second), t)
        for (k in 1 until pts.size) for (s in 1..10) {
            t += 8
            val (x0, y0) = pts[k - 1]
            val (x1, y1) = pts[k]
            move(x(x0 + (x1 - x0) * s / 10), x(y0 + (y1 - y0) * s / 10), t)
            tick(t)
        }
        val (lx, ly) = pts.last()
        var out: Wheel.Out = Wheel.Out.None
        if (hold) {
            t += 400
            out = tick(t)
        }
        return if (lift) up(x(lx), x(ly), t + 8) else out
    }

    private fun Wheel.item(i: Int) = slotAt(i).let { it.x - centre.x to it.y - centre.y }
    private fun act(o: Wheel.Out) = (o as Wheel.Out.Answered).answer.act

    @Test fun fitsEveryWatch() {
        for (r in listOf(192f, 204f, 228f)) {
            val w = wheel(r)
            for (i in 0 until 8) {
                val p = w.slotAt(i)
                assertTrue(Math.hypot((p.x - r).toDouble(), (p.y - r).toDouble()) + w.bubbleR * Wheel.GROW <= r)
            }
            val apart = Math.hypot((w.slotAt(0).x - w.slotAt(1).x).toDouble(), (w.slotAt(0).y - w.slotAt(1).y).toDouble())
            assertTrue(apart > w.bubbleR * (1 + Wheel.GROW))
            assertTrue("fingertip-sized", w.bubbleR * 2 >= 44 * 2f)
        }
    }

    @Test fun flickUpStartsThePlannedStep() {
        val o = wheel().stroke(0f to 0f, 0f to -90f) as Wheel.Out.Answered
        assertEquals(Doing.Pick.UP, o.answer.pick)
        assertEquals("p1/a", o.answer.ref)
    }

    /** The direction counts, not where in the middle the flick started. */
    @Test fun offCentreFlickGoesByDirection() {
        for ((x, y) in listOf(60f to 0f, -60f to 0f, 0f to 60f, 40f to 40f)) {
            val o = wheel().stroke(x to y, x to y - 80f) as Wheel.Out.Answered
            assertEquals(Doing.Pick.UP, o.answer.pick)
        }
    }

    @Test fun flickRightIsAnAnswerToo() = assertEquals(9L, act(wheel().stroke(0f to 0f, 90f to 0f)))

    @Test fun aHookAtTheEndIsStillThatAnswer() = assertEquals(9L, act(wheel().stroke(0f to 0f, 90f to 0f, 90f to 60f)))

    @Test fun tapPicks() {
        val w = wheel()
        assertEquals(9L, act(w.stroke(w.item(2))))
        assertEquals(Doing.Pick.NOTHING, (w.stroke(w.item(6)) as Wheel.Out.Answered).answer.pick)
    }

    @Test fun tapOpensAGroupThenPicks() {
        val w = wheel()
        assertSame(Wheel.Out.Ring, w.stroke(w.item(1)))
        assertEquals(listOf(1), w.path)
        assertEquals(3L, act(w.stroke(w.item(1))))
    }

    /** Body is NE; straight on is Eat, and a turn to the W-NW side (slot 7) is Move. */
    @Test fun zigzagIntoAGroup() {
        assertEquals(3L, act(wheel().stroke(0f to 0f, 70f to -70f)))
        assertEquals(4L, act(wheel().stroke(0f to 0f, 60f to -60f, 0f to -120f)))
    }

    /** The group opens in the middle, under a finger that's still down: lifting must not pick anything. */
    @Test fun holdOpensAGroupCentredAndLiftingPicksNothing() {
        val w = wheel()
        assertSame(Wheel.Out.Ring, w.stroke(w.item(1), hold = true, lift = false))
        assertEquals(listOf(1), w.path)
        val (x, y) = w.item(1)
        assertSame(Wheel.Out.None, w.up(w.centre.x + x, w.centre.y + y, t + 9))
        assertEquals(listOf(1), w.path)
    }

    @Test fun holdThenSlideToAnItem() {
        val w = wheel()
        w.stroke(w.item(1), hold = true, lift = false)
        val p = w.slotAt(7)
        w.move(p.x, p.y, t + 20)
        assertEquals(4L, act(w.up(p.x, p.y, t + 30)))
    }

    @Test fun holdingOnAnAnswerStillPicksItOnLift() = assertEquals(9L, act(wheel().run { stroke(item(2), hold = true) }))

    @Test fun slidingBackToTheMiddleCancels() {
        val w = wheel()
        assertSame(Wheel.Out.None, w.stroke(w.item(2), 10f to 0f))
        assertTrue(w.path.isEmpty())
    }

    @Test fun emptySpotsDoNothing() = assertSame(Wheel.Out.None, wheel().run { stroke(item(4)) })

    @Test fun middleGoesBackOut() {
        val w = wheel()
        w.stroke(w.item(1))
        assertSame(Wheel.Out.Ring, w.stroke(0f to 0f))
        assertTrue(w.path.isEmpty())
        assertSame(Wheel.Out.None, w.stroke(0f to 0f))
        assertFalse(w.back())
    }

    @Test fun noNoteOnTheWatch() = assertNull(Wheel.menu(ring()).slots[7])

    @Test fun aNewRingWaitsForTheFinger() {
        val w = wheel()
        val (x, y) = w.item(4)
        w.down(w.centre.x + x, w.centre.y + y, 0)
        w.use(ring(2))
        assertEquals(1L, w.ring!!.at)
        w.up(w.centre.x + x, w.centre.y + y, 9)
        assertEquals(2L, w.ring!!.at)
    }

    @Test fun wraps() {
        val m = { s: String -> s.length.toFloat() }
        assertEquals(listOf("Start Pack", "bags"), Wheel.wrap("Start Pack bags", 10f, 3, m))
        assertEquals(listOf("Start Pack", "bags unti…"), Wheel.wrap("Start Pack bags until 5:20", 10f, 2, m))
        assertEquals(listOf("Extraordi…"), Wheel.wrap("Extraordinary", 10f, 1, m))
        assertTrue(Wheel.wrap("", 10f, 1, m).isEmpty())
    }
}
