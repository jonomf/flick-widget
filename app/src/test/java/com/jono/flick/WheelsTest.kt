package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelsTest {
    private fun ring(up: String = "null") = Doing.parse(
        """{"v":1,"at":1,"on":null,"up":$up,"groups":[
            {"name":"Body","acts":[{"id":3,"name":"Eat","emoji":"🍽"},{"id":4,"name":"Move","emoji":"🚶"}]},
            {"name":"Work","acts":[{"id":9,"name":"Work","emoji":"💼"}]}]}""",
    )!!
    private val step = """{"ref":"p/a","title":"Pack","line":"","phase":"CURRENT","tap":"DO"}"""

    @Test fun nowStartsAsItsOwnRing() {
        val w = Wheels.nowDefault(ring())
        val old = Doing.menu(ring(step), Slot.Folder("Apps"))
        assertEquals("the same places as before", old.slots.map { it != null }, w.slots.map { it != null })
        assertEquals("act:9", (w.slots[2] as Slot.Act).key)
        assertEquals("first one straight on", "act:3", ((w.slots[1] as Slot.Folder).slots[1] as Slot.Act).key)
    }

    /** "Something happened" takes a direction no group has; it opens Now's box, so no apps come after. */
    @Test fun eventsHaveAPlaceWhenThereIsRoom() {
        fun ring(groups: Int, more: String = ""","events":[]""") = Doing.parse(
            """{"v":1,"at":1,"groups":[${(1..groups).joinToString(",") { """{"name":"G$it","acts":[{"id":$it,"name":"A$it","emoji":""}]}""" }}]$more}""",
        )!!
        val apps = Slot.Folder("Flick").apply { slots[0] = Slot.App("p.a", "a") }
        assertEquals(Wheels.EVENT, Wheels.keyOf(Wheels.nowDefault(ring(4)).slots[Doing.EVENT_SLOT]))
        val f = Doing.menu(ring(4), apps).slots[Doing.EVENT_SLOT] as Slot.Folder
        assertEquals(Doing.Pick.EVENT, f.answer!!.pick)
        assertTrue(f.answer!!.pick.opens && f.slots.all { it == null })
        assertEquals("a fifth group keeps its place", "act:5", Wheels.keyOf(Wheels.nowDefault(ring(5)).slots[Doing.EVENT_SLOT]))
        assertTrue("still there to put on the wheel", Wheels.nowOptions(ring(5)).any { Wheels.keyOf(it) == Wheels.EVENT })
        assertNull("a Now that doesn't know events", Wheels.nowDefault(ring(4, "")).slots[Doing.EVENT_SLOT])
        assertEquals(Doing.Pick.EVENT, Wheels.answer(Wheels.EVENT, null)!!.pick)
    }

    @Test fun answers() {
        assertEquals(9L, Wheels.answer("act:9", ring())!!.act)
        assertNull("nothing planned", Wheels.answer(Wheels.UP, ring()))
        assertEquals("p/a", Wheels.answer(Wheels.UP, ring(step))!!.ref)
        assertNull(Wheels.answer(Wheels.PANEL, ring()))
    }

    @Test fun yourLayoutKeepsItsPlacesAndGetsFreshWords() {
        val mine = Slot.Folder("Now").apply {
            slots[5] = Slot.Act(Zone.NOW, "act:4", "Old name", "x")
            slots[6] = Slot.Act(Zone.NOW, "act:77", "Gone", "g")
            slots[7] = Slot.App("a.b", "An app")
        }
        val r = Wheels.resolve(mine, Wheels.nowOptions(ring()))
        assertEquals("Move", r.slots[5]!!.label)
        assertEquals("Gone", r.slots[6]!!.label)
        assertTrue(r.slots[7] is Slot.App)
        assertNull(r.slots[0])
    }

    /** The front door uses the same layout: answers lead on into the apps, and other things stay themselves. */
    @Test fun frontDoorFollowsYourLayout() {
        val apps = Slot.Folder("Flick").apply { slots[0] = Slot.App("p.a", "a") }
        val mine = Slot.Folder("Now").apply {
            slots[4] = Slot.Act(Zone.NOW, "act:9", "Work", "💼")
            slots[0] = Slot.Act(Zone.NOW, Wheels.UP, "Planned step", "▶")
            slots[2] = Slot.App("a.b", "An app")
        }
        val m = Doing.menu(ring(), apps, wheel = mine)
        assertEquals(9L, Doing.along(m, listOf(4, 0))!!.answer.act)
        assertNull("no plan, no step", m.slots[0])
        assertNotNull(Doing.menu(ring(step), apps, wheel = mine).slots[0])
        assertTrue(m.slots[2] is Slot.App)
    }

    private val media = """{"v":1,"at":1,"ring":[
        {"at":4,"key":"recent:books","label":"Books","glyph":"B","ring":[{"key":"play:a","label":"A"},{"key":"play:b","label":"B"}]},
        {"at":0,"key":"toggle","label":"Play"}],
        "options":[{"key":"toggle","label":"Play"},{"key":"next","label":"Next"}]}"""

    @Test fun listsAnAppFillsStayItsOwn() {
        val s = Zones.parse(Zone.MEDIA, media)!!
        assertEquals(listOf("toggle", "next", "recent:books"), s.options.map { Wheels.keyOf(it) })
        assertTrue(Wheels.insideLive(s.ring, listOf(4)))
        assertFalse(Wheels.insideLive(s.ring, emptyList()))
        // Moved to the east: its first item is straight on there too, whatever was saved inside.
        val mine = Slot.Folder("Media").apply { slots[2] = Slot.Act(Zone.MEDIA, "recent:books", "Books", "B") }
        val books = Wheels.resolve(mine, s.options).slots[2] as Slot.Folder
        assertEquals("play:a", (books.slots[2] as Slot.Act).key)
        assertEquals("recent:books", books.live!!.key)
        assertEquals(listOf(2), Wheels.places(Wheels.resolve(mine, s.options))["recent:books"])
        assertEquals("in the app's own ring too", "play:a", ((Wheels.resolve(s.ring, s.options).slots[4] as Slot.Folder).slots[4] as Slot.Act).key)
    }

    @Test fun mediasListsAreFoldersOfApps() {
        val apps = { k: String -> if (k == "recent:books") listOf(Slot.App("p.a", "A"), Slot.App("p.b", "B")) else emptyList() }
        val s = Zones.parse(Zone.MEDIA, media)!!
        val w = Wheels.resolve(Wheels.withAppFolders(s.ring, apps), s.options)
        val books = w.slots[4] as Slot.Folder
        assertNull("yours to edit", books.live)
        assertFalse(Wheels.insideLive(w, listOf(4)))
        assertEquals("Books", books.name)
        assertEquals("B", books.glyph)
        assertEquals("first one straight on", "p.a", (books.slots[4] as Slot.App).pkg)
        assertEquals(2, books.slots.count { it != null })
        assertEquals("toggle", (w.slots[0] as Slot.Act).key)

        // A layout saved while it was still a list, moved into a folder of yours.
        val mine = Slot.Folder("Media").apply {
            slots[1] = Slot.Folder("Mine").apply { slots[2] = Slot.Act(Zone.MEDIA, "recent:books", "Books", "B") }
        }
        val moved = (Wheels.withAppFolders(mine, apps).slots[1] as Slot.Folder).slots[2] as Slot.Folder
        assertEquals("p.a", (moved.slots[2] as Slot.App).pkg)

        // Once changed it stays as you left it.
        books.slots[4] = null
        assertNull((Wheels.withAppFolders(w, apps).slots[4] as Slot.Folder).slots[4])
        assertTrue(Wheels.withAppFolders(s.options, apps).none { it is Slot.Folder && it.live != null })
    }

    // ---------------------------------------------------------------- the media tiles

    private fun media(json: String) = Zones.parse(Zone.MEDIA, json)!!
    private val old = """{"v":1,"at":1,"state":{},"ring":[{"at":0,"key":"toggle","label":"Play"},{"at":1,"key":"fwd","label":"+30"},
        {"at":2,"key":"next","label":"Next"},{"at":3,"key":"recent:MUSIC","label":"Music"},{"at":4,"key":"recent:BOOKS","label":"Audiobooks"},
        {"at":5,"key":"recent:PODCASTS","label":"Podcasts"},{"at":6,"key":"prev","label":"Previous"},{"at":7,"key":"back","label":"-30"}],
        "tiles":[{"type":"MUSIC","key":"toggle:MUSIC","pkg":"m","title":"Song","on":true},{"type":"BOOKS","key":"toggle:BOOKS","pkg":"audible"},{"type":"FILM","key":"x"}]}"""

    @Test fun foldersGoWhereTheirTilesAreAndNothingIsLost() {
        val w = Wheels.towardsTiles(media(old).ring)
        assertEquals(listOf("recent:BOOKS", "fwd", "next", "prev", "toggle", "back", "recent:MUSIC", "recent:PODCASTS"), w.slots.map { Wheels.keyOf(it) })
        assertEquals("again changes nothing", w.slots.map { Wheels.keyOf(it) }, Wheels.towardsTiles(w).slots.map { Wheels.keyOf(it) })
    }

    @Test fun yourOwnFolderKeepsItsFirstAppStraightOn() {
        val mine = Slot.Folder("Media").apply {
            slots[3] = Slot.Folder("Tunes").also { f -> f.slots[3] = Slot.App("com.spotify.music", "Spotify"); f.slots[1] = Slot.App("other", "Other") }
            slots[6] = Slot.App("tv", "TV")
        }
        val w = Wheels.towardsTiles(mine)
        assertEquals("Spotify", (w.slots[6] as Slot.Folder).slots[6]!!.label)
        assertEquals("Other", (w.slots[6] as Slot.Folder).slots[4]!!.label)
        assertEquals("TV", w.slots[3]!!.label)
        assertEquals("the others are put back", "recent:PODCASTS", Wheels.keyOf(w.slots[7]))
    }

    @Test fun theTilesAppIsStraightOn() {
        val s = media(old)
        assertEquals(listOf("MUSIC", "BOOKS"), s.tiles.map { it.type })
        assertTrue(s.tiles[0].on)
        val w = Wheels.withAppFolders(Wheels.towardsTiles(s.ring)) { k -> if (k == "recent:BOOKS") listOf(Slot.App("libby", "Libby"), Slot.App("audible", "Audible")) else emptyList() }
        assertEquals("Libby", (w.slots[0] as Slot.Folder).slots[0]!!.label)
        val f = Wheels.tileAppsFirst(w, s.tiles).slots[0] as Slot.Folder
        assertEquals("Audible", f.slots[0]!!.label)
        assertEquals(1, f.slots.count { it?.label == "Libby" })
    }

    @Test fun tilesStayInTheirCorner() {
        for (t in listOf("MUSIC", "PODCASTS", "BOOKS")) {
            val (x, y) = MediaArc.at(t)!!
            for (cx in listOf(x, x + MediaArc.SIDE)) for (cy in listOf(y, y + MediaArc.SIDE)) assertEquals(t, Zone.MEDIA, Quad.at(cx * 1000, cy * 1000, 1000f))
        }
    }

    @Test fun whichOneItIsCanGoOnTheWheel() {
        val r = Doing.parse("""{"v":1,"at":1,"on":{"act":5,"name":"Game","emoji":"G","title":"Chess","ask":"Which game?","since":1}}""")!!
        assertEquals("Which game?", Wheels.nowOptions(r).first { Wheels.keyOf(it) == Wheels.WHICH }.label)
        assertEquals(Doing.Pick.WHICH, Wheels.answer(Wheels.WHICH, r)!!.pick)
        assertTrue(Wheels.answer(Wheels.WHICH, r)!!.pick.opens)
        // An older Now, or nothing on: not offered.
        val old = Doing.parse("""{"v":1,"at":1,"on":{"act":5,"name":"Game","emoji":"G","title":null,"since":1}}""")!!
        assertTrue(Wheels.nowOptions(old).none { Wheels.keyOf(it) == Wheels.WHICH })
    }
}
