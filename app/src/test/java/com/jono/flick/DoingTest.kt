package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DoingTest {
    private val json = """
        {"v":1,"at":1000,
         "on":{"act":3,"name":"Chores","emoji":"🧹","title":"Pack bags","since":5000},
         "up":{"ref":"p1/a","title":"Pack bags","line":"until 5:20","phase":"CURRENT","tap":"DO"},
         "lock":false,
         "groups":[
           {"name":"Body","acts":[{"id":3,"name":"Eat","emoji":"🍽"},{"id":4,"name":"Move","emoji":"🚶"},{"id":5,"name":"Rest","emoji":"🛋"}]},
           {"name":"Work","acts":[{"id":9,"name":"Work","emoji":"💼"}]},
           {"name":"Empty","acts":[]}
         ],
         "spare":["NOTHING","NOTE"]}
    """.trimIndent()

    /** Apps: N = a, E = More { W = c }, S = d. */
    private fun apps() = Slot.Folder("Flick").apply {
        slots[0] = Slot.App("p.a", "a")
        slots[2] = Slot.Folder("More").apply { slots[6] = Slot.App("p.c", "c") }
        slots[4] = Slot.App("p.d", "d")
    }

    private fun ring() = Doing.parse(json)!!

    private val g = Recognizer.Geometry(minStroke = 40f, minAfterTurn = 24f, still = 8f, dwellMs = 300)

    private fun stroke(r: Recognizer, vararg pts: Pair<Float, Float>): Recognizer.Result {
        var t = 0L
        r.down(pts[0].first, pts[0].second, t)
        for (k in 1 until pts.size) {
            val (x0, y0) = pts[k - 1]
            val (x1, y1) = pts[k]
            for (s in 1..10) {
                t += 8
                r.move(x0 + (x1 - x0) * s / 10, y0 + (y1 - y0) * s / 10, t)
                r.tick(t)
            }
        }
        val last = pts.last()
        return r.up(last.first, last.second, t + 8)
    }

    /** A folder tapped on the widget: its apps come after the answer, in one stroke too. */
    @Test fun answerThenAnAppInTheTappedFolder() {
        val more = apps().slots[2] as Slot.Folder
        val m = Doing.menu(ring(), more)
        val res = Recognizer(m, g).let { stroke(it, 0f to 0f, 0f to -100f, -100f to -100f) }
        val al = Doing.along(m, (res as Recognizer.Result.Launch).path)!!
        assertEquals(Doing.Pick.UP, al.answer.pick)
        assertEquals(listOf(6), al.rest)
        assertEquals("c", res.app.label)
    }

    // ---------------------------------------------------------------- parsing

    @Test fun parsesTheContract() {
        val r = ring()
        assertEquals(1000L, r.at)
        assertEquals("Chores", r.on!!.name)
        assertEquals("Pack bags", r.on!!.title)
        assertEquals("p1/a", r.up!!.ref)
        assertEquals("DO", r.up!!.tap)
        assertEquals(3, r.groups.size)
        assertEquals(listOf(3L, 4L, 5L), r.groups[0].acts.map { it.id })
        assertEquals(listOf(Doing.Pick.NOTHING, Doing.Pick.NOTE), r.spare)
    }

    @Test fun nullsAndJunk() {
        assertNull(Doing.parse(null))
        assertNull(Doing.parse(""))
        assertNull(Doing.parse("not json"))
        assertNull(Doing.parse("""{"groups":[]}""")) // no version
        val r = Doing.parse("""{"v":1,"at":5,"on":null,"up":null,"groups":[]}""")!!
        assertNull(r.on)
        assertNull(r.up)
        assertEquals(listOf(Doing.Pick.NOTHING, Doing.Pick.NOTE), r.spare) // default
    }

    @Test fun atMostFiveGroups() {
        val groups = (1..7).joinToString(",") { """{"name":"G$it","acts":[{"id":$it,"name":"A$it","emoji":""}]}""" }
        val r = Doing.parse("""{"v":1,"at":1,"groups":[$groups]}""")!!
        assertEquals(5, r.groups.size)
    }

    // ---------------------------------------------------------------- ring layout

    @Test fun layout() {
        val a = apps()
        val m = Doing.menu(ring(), a)
        val up = m.slots[0] as Slot.Folder
        assertEquals(Doing.Pick.UP, up.answer!!.pick)
        assertEquals("Start Pack bags · until 5:20", up.name)
        assertSame("answers lead on into the apps", a.slots, up.slots)

        // Body at NE: Eat straight on (NE), Move a clear turn left (N... -2 = NW), Rest +2 (SE).
        val body = m.slots[1] as Slot.Folder
        assertNull(body.answer)
        assertEquals("Eat", body.slots[1]!!.label)
        assertEquals("Move", body.slots[7]!!.label)
        assertEquals("Rest", body.slots[3]!!.label)
        assertEquals(3L, (body.slots[1] as Slot.Folder).answer!!.act)

        // A group of one is the activity itself.
        val work = m.slots[2] as Slot.Folder
        assertEquals(9L, work.answer!!.act)
        assertEquals("Work", work.name)

        // An empty group leaves its direction empty; spares at W and NW.
        assertNull(m.slots[3])
        assertNull(m.slots[4])
        assertNull(m.slots[5])
        assertEquals(Doing.Pick.NOTHING, (m.slots[6] as Slot.Folder).answer!!.pick)
        assertEquals(Doing.Pick.NOTE, (m.slots[7] as Slot.Folder).answer!!.pick)
        assertTrue("a note has nothing after it", (m.slots[7] as Slot.Folder).slots.all { it == null })
    }

    @Test fun actSlots() {
        assertEquals(listOf(5, 3, 7, 1, 2, 0, 4, 6), (0 until 8).map { Doing.actSlot(5, it) })
        assertEquals(6, Doing.actSlot(0, 1))
    }

    @Test fun upLabels() {
        val up = ring().up!!
        assertEquals("Start Pack bags · until 5:20", Doing.upLabel(up, false))
        assertEquals("Start planned step · until 5:20", Doing.upLabel(up, true))
        val done = Doing.Up("p/s", "Shower", "due 3:10", "DOING", "DONE")
        assertEquals("Done: Shower · due 3:10", Doing.upLabel(done, false))
        assertEquals("Back to Shower", Doing.upLabel(Doing.Up("p/s", "Shower", "", "PAUSED", "RESUME"), false))
    }

    @Test fun lockScreenHidesTitles() {
        val r = ring()
        val clock = { _: Long -> "3:10" }
        assertEquals(listOf("🧹 Chores", "Pack bags", "since 3:10"), Doing.onLines(r, false, clock))
        assertEquals(listOf("🧹 Chores", "since 3:10"), Doing.onLines(r, true, clock))
        val m = Doing.menu(r, apps(), overLock = true)
        assertEquals("Start planned step · until 5:20", m.slots[0]!!.label)
        val allowed = Doing.parse(json.replace("\"lock\":false", "\"lock\":true"))!!
        assertEquals(listOf("🧹 Chores", "Pack bags", "since 3:10"), Doing.onLines(allowed, true, clock))
        assertEquals(listOf("Nothing on"), Doing.onLines(Doing.parse("""{"v":1,"at":1}""")!!, false, clock))
    }

    @Test fun theDayIsInTheFeelingZonesRingOnly() {
        assertEquals(null, Doing.feelMenu().slots[Doing.DAY_SLOT])
        val f = Doing.feelMenu(day = true)
        assertEquals(Wheels.DAY, Wheels.keyOf(f.slots[Doing.DAY_SLOT]))
        assertEquals(null, Doing.along(f, listOf(Doing.DAY_SLOT))) // not an answer for Now
    }

    @Test fun feelRing() {
        val f = Doing.feelMenu()
        assertEquals(listOf(1, 2, 3, 4, 5), Doing.FEEL_SLOTS.map { (f.slots[it] as Slot.Folder).answer!!.feel })
        assertEquals(3, Doing.faceOf((f.slots[0] as Slot.Folder).glyph))
        assertNull(Doing.faceOf("✎"))
        assertEquals(3, f.slots.count { it == null })
    }

    // ---------------------------------------------------------------- strokes through the ring

    @Test fun flickUpAnswersTheStep() {
        val m = Doing.menu(ring(), apps())
        val res = stroke(Recognizer(m, g), 0f to 0f, 0f to -80f)
        assertTrue(res is Recognizer.Result.Open)
        res as Recognizer.Result.Open
        val al = Doing.along(m, res.path)!!
        assertEquals(Doing.Pick.UP, al.answer.pick)
        assertEquals("p1/a", al.answer.ref)
        assertEquals(emptyList<Int>(), al.rest)
    }

    @Test fun flickThroughAGroupPicksItsFirstActivity() {
        val m = Doing.menu(ring(), apps())
        val res = stroke(Recognizer(m, g), 0f to 0f, 60f to -60f) as Recognizer.Result.Open
        assertEquals(listOf(1, 1), res.path)
        assertEquals(3L, Doing.along(m, res.path)!!.answer.act)
    }

    @Test fun zigzagAnswersThenOpensAnApp() {
        val m = Doing.menu(ring(), apps())
        // Up (the step), then a sharp turn down: d, the app at S.
        val res = stroke(Recognizer(m, g), 0f to 0f, 0f to -80f, 0f to 0f)
        assertTrue(res is Recognizer.Result.Launch)
        res as Recognizer.Result.Launch
        assertEquals("p.d", (res.app as Slot.App).pkg)
        val al = Doing.along(m, res.path)!!
        assertEquals(Doing.Pick.UP, al.answer.pick)
        assertEquals(listOf(4), al.rest)
    }

    @Test fun zigzagFromAnActivityIntoAnApp() {
        val m = Doing.menu(ring(), apps())
        // Work (E), then a sharp turn up: Work's ring is the apps, and up there is a.
        val res = stroke(Recognizer(m, g), 0f to 0f, 80f to 0f, 80f to -80f)
        res as Recognizer.Result.Launch
        assertEquals("p.a", (res.app as Slot.App).pkg)
        val al = Doing.along(m, res.path)!!
        assertEquals(9L, al.answer.act)
        assertEquals(listOf(0), al.rest)
    }

    @Test fun answerFlickPreviewStopsAtTheAnswer() {
        val m = Doing.menu(ring(), apps())
        val r = Recognizer(m, g)
        r.down(0f, 0f, 0)
        for (k in 1..10) r.move(0f, -8f * k, 8L * k)
        val (s, via) = r.flickTarget()
        assertEquals(Doing.Pick.UP, (s as Slot.Folder).answer!!.pick)
        assertEquals(emptyList<String>(), via)
    }

    @Test fun alongWithoutAnAnswer() {
        val m = Doing.menu(ring(), apps())
        assertNull(Doing.along(m, listOf(1))) // the group itself
        assertNull(Doing.along(m, listOf(3))) // nothing there
    }

    // ---------------------------------------------------------------- what goes to Now

    @Test fun picksToExtras() {
        assertEquals(
            mapOf("pick" to "UP", "ref" to "p1/a", "tap" to "DO", "at" to 7L),
            Doing.extras(Doing.Answer(Doing.Pick.UP, ref = "p1/a", tap = "DO"), 7L),
        )
        assertEquals(mapOf("pick" to "ACT", "act" to 3L, "at" to 7L), Doing.extras(Doing.Answer(Doing.Pick.ACT, act = 3L), 7L))
        assertEquals(mapOf("pick" to "NOTHING", "at" to 7L), Doing.extras(Doing.Answer(Doing.Pick.NOTHING), 7L))
        assertEquals(mapOf("pick" to "NOTE", "at" to 7L), Doing.extras(Doing.Answer(Doing.Pick.NOTE), 7L))
        val feel = Doing.extras(Doing.Answer(Doing.Pick.FEEL, feel = 4), 7L)
        assertEquals(4, feel["feel"])
        assertTrue(feel["feel"] is Int)
        assertTrue(Doing.extras(Doing.Answer(Doing.Pick.ACT, act = 3L), 7L)["act"] is Long)
    }

    @Test fun answersFromTheBuiltRing() {
        val m = Doing.menu(ring(), apps())
        val eat = (m.slots[1] as Slot.Folder).slots[1] as Slot.Folder
        assertEquals(mapOf("pick" to "ACT", "act" to 3L, "at" to 1L), Doing.extras(eat.answer!!, 1L))
        val up = m.slots[0] as Slot.Folder
        assertEquals(mapOf("pick" to "UP", "ref" to "p1/a", "tap" to "DO", "at" to 1L), Doing.extras(up.answer!!, 1L))
    }

    // ---------------------------------------------------------------- where rings go

    @Test fun laterRingsOpenAtTheFirstTouch() {
        val first = Doing.P(200f, 900f)
        val end = Doing.P(420f, 400f)
        val p = Doing.nextRingAt(first, end)
        assertEquals(200f, p.x, 0f)
        assertEquals(900f, p.y, 0f)
        val none = Doing.nextRingAt(null, end)
        assertEquals(420f, none.x, 0f)
        assertEquals(400f, none.y, 0f)
    }

    @Test fun ringsStayOnScreen() {
        // 1080×2000 screen, ring needs 150 around it, 60 clear at the top, 200 at the bottom.
        val c = Doing.clamp(Doing.P(20f, 1990f), 1080f, 2000f, 150f, 60f, 200f)
        assertEquals(150f, c.x, 0f)
        assertEquals(1650f, c.y, 0f)
        val ok = Doing.clamp(Doing.P(500f, 900f), 1080f, 2000f, 150f, 60f, 200f)
        assertEquals(500f, ok.x, 0f)
        assertEquals(900f, ok.y, 0f)
        val top = Doing.clamp(Doing.P(500f, 0f), 1080f, 2000f, 150f, 60f, 200f)
        assertEquals(210f, top.y, 0f)
        assertNotNull(top)
    }
}
