package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZonesTest {
    private val json = """{"v":1,"at":5,"state":{"glyph":"▶","title":"Song","line":"Band","on":true,"art":"content://x/1"},
        "ring":[{"at":0,"key":"toggle","label":"Pause","glyph":"⏸"},
                {"at":4,"label":"Books","glyph":"B","ring":[{"key":"play:a","label":"A"},{"key":"play:b","label":"B2","art":"content://x/2"}]},
                {"at":9,"key":"bad","label":"off the ring"},{"at":2,"label":"no key"}]}"""

    @Test fun readsAZone() {
        val s = Zones.parse(Zone.MEDIA, json)!!
        assertEquals("Song", s.state.title)
        assertTrue(s.state.on)
        val pause = s.ring.slots[0] as Slot.Act
        assertEquals("toggle", pause.key)
        assertNull("nothing without a key or a ring", s.ring.slots[2])
        val books = s.ring.slots[4] as Slot.Folder
        assertEquals("first item straight on", "play:a", (books.slots[4] as Slot.Act).key)
        assertEquals("A", (books.slots[4] as Slot.Act).glyph)
        assertEquals("content://x/2", books.slots.filterIsInstance<Slot.Act>().first { it.key == "play:b" }.art)
        assertEquals(2, s.ring.slots.count { it != null })
    }

    @Test fun aPillIsDoneUntilItsDayEnds() {
        val s = Zones.parse(Zone.MOMMA, """{"v":1,"at":1,"state":{"glyph":"x","title":"Away","line":"","pills":[
            {"icon":"video","label":"FaceTime","on":true,"until":100},{"icon":"new","on":true},{"icon":"video","on":false}]}}""")!!
        assertEquals("an icon Flick doesn't know is left out", 2, s.state.pills.size)
        assertTrue(s.state.pills[0].done(99))
        assertFalse(s.state.pills[0].done(100))
        assertFalse(s.state.pills[1].done(1))
        assertEquals("apps from before pills", 0, Zones.parse(Zone.MEDIA, json)!!.state.pills.size)
    }

    @Test fun refusesWhatIsNotAZone() {
        assertNull(Zones.parse(Zone.MEDIA, null))
        assertNull(Zones.parse(Zone.MEDIA, "nope"))
        assertNull(Zones.parse(Zone.MEDIA, "{}"))
    }

    @Test fun aFlickThroughAFolderTakesItsFirstItem() {
        val s = Zones.parse(Zone.MEDIA, json)!!
        val r = Recognizer(s.ring, Recognizer.Geometry(minStroke = 36f, minAfterTurn = 22f, still = 9f, dwellMs = 300))
        r.down(500f, 500f, 0)
        for (k in 1..12) r.move(500f, 500f + 12f * k, 10L * k)
        val res = r.up(500f, 644f, 130)
        assertTrue(res.toString(), res is Recognizer.Result.Open || res is Recognizer.Result.Launch)
    }

    @Test fun everythingHoldsTheZonesThere() {
        val ring = Doing.parse("""{"v":1,"at":1,"on":null,"up":null,"mood":{"face":2,"name":"meh","at":3},
            "groups":[{"name":"Body","acts":[{"id":3,"name":"Eat","emoji":"🍽"}]}]}""")!!
        assertEquals(2, ring.mood!!.face)
        val apps = Slot.Folder("Flick").apply { slots[1] = Slot.App("a.b", "A") }
        val all = Zones.everything(ring, apps, mapOf(Zone.MEDIA to Zones.parse(Zone.MEDIA, json), Zone.MOMMA to null))
        assertEquals(setOf(0, 1, 2, 4), all.slots.indices.filter { all.slots[it] != null }.toSet())
        assertNotNull(Doing.along(all, listOf(0, 1)))
        assertNull("an app isn't an answer", Doing.along(all, listOf(4, 1)))
        val alone = Zones.everything(null, apps, emptyMap())
        assertEquals(listOf(4), alone.slots.indices.filter { alone.slots[it] != null })
    }

    @Test fun whichZonesFit() {
        assertEquals(listOf(Zone.ALL), Zones.shown(Zones.DEFAULT_ORDER, 1))
        assertEquals(listOf(Zone.NOW, Zone.APPS), Zones.shown(Zones.DEFAULT_ORDER, 2))
        for (n in 2..6) assertEquals(n, Zones.shown(Zones.DEFAULT_ORDER, n).size)
        assertEquals(6, Zones.parseOrder("media,now,junk,media").size)
        assertEquals(listOf(Zone.MEDIA, Zone.NOW), Zones.parseOrder("media,now,junk").take(2))
    }

    @Test fun fourCorners() {
        assertEquals(Zone.MEDIA, Quad.at(1f, 1f, 100f))
        assertEquals(Zone.FEEL, Quad.at(99f, 49f, 100f))
        assertEquals(Zone.MOMMA, Quad.at(20f, 51f, 100f))
        assertEquals(Zone.NOW, Quad.at(80f, 50f, 100f))
    }

    @Test fun appsAreInTheMiddle() {
        assertEquals(Zone.APPS, Quad.at(50f, 50f, 100f))
        assertEquals(Zone.APPS, Quad.at(50f, 29f, 100f))
        assertEquals(Zone.MEDIA, Quad.at(33f, 33f, 100f))
        assertEquals(Zone.NOW, Quad.at(67f, 67f, 100f))
    }

    @Test fun recentCoversWithoutTheOnePlaying() {
        val s = Zones.parse(Zone.MEDIA, """{"v":1,"at":1,"state":{"glyph":"▶","title":"T","line":"L","art":"content://a","on":true},
            "ring":[{"at":4,"label":"Books","glyph":"B","ring":[{"key":"x","label":"X","glyph":"x","art":"content://a"},
            {"key":"y","label":"Y","glyph":"y","art":"content://b"},{"key":"z","label":"Z","glyph":"z","art":"content://b"}]}]}""")!!
        assertEquals(listOf("content://b"), Zones.covers(s))
    }

    @Test fun gridFromAnyCell() {
        val z = Zones.DEFAULT_ORDER
        val g = ZoneGrid(40, 300, 500, 400, 2, 3, z)
        for (i in 0 until 6) {
            val l = 40 + (i % 2) * 500
            val t = 300 + (i / 2) * 400
            assertEquals(g, ZoneGrid.from(l, t, l + 500, t + 400, i, 2, 3, z, 1080, 2400, 20))
            val (x, y) = g.centre(i)
            assertEquals(i, g.index(x, y))
        }
        assertNull(g.index(39f, 500f))
        assertNull(g.index(500f, 1500f))
        assertEquals(g, ZoneGrid.decode(g.encode()))
        assertNull(ZoneGrid.decode("junk"))
        assertNull("off the screen", ZoneGrid.from(600, 300, 1100, 700, 0, 2, 3, z, 1080, 2400, 20))
        assertTrue(g.near(g.copy(left = 45), 20))
        assertFalse(g.near(g.copy(cellW = 450), 20))
    }

    @Test fun listensOnlyWhileTheWidgetMustBeShowing() {
        val a = ZoneArm(openMs = 4000)
        a.home(true, 0)
        assertFalse("not before the first tap", a.armed)
        a.widgetTapped()
        assertTrue(a.armed)
        // A swipe on a zone opened an app; back home, it's still that page.
        a.home(false, 100); assertFalse(a.armed)
        a.home(true, 900); assertTrue(a.armed)
        // One touch outside that opened an app: the same page after.
        a.outside(1000); assertFalse(a.armed)
        a.home(false, 1800); a.home(true, 9000); assertTrue(a.armed)
        // Two touches (another page or the drawer, then an app): not known.
        a.outside(10_000); a.outside(10_500)
        a.home(false, 11_000); a.home(true, 20_000); assertFalse(a.armed)
        a.widgetTapped(); assertTrue(a.armed)
        // One touch, then nothing for a while: probably turned the page.
        a.outside(30_000); a.home(false, 60_000); a.home(true, 61_000); assertFalse(a.armed)
    }
}
