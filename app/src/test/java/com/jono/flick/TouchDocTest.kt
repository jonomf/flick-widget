package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchDocTest {
    private val claude = Slot.App("c", "Claude")
    private val ai = Slot.Folder("AI").apply { slots[0] = claude }
    private val ring = Slot.Folder("Apps").apply {
        slots[0] = ai
        slots[2] = Slot.Folder("Recents", live = Slot.Live(Zone.MEDIA, "k")).apply { slots[1] = Slot.App("x", "X") }
        slots[4] = Slot.App("m", "Maps")
    }

    @Test fun keysComeBackAsSent() {
        for (z in TouchDoc.ZONES) for (path in listOf(emptyList(), listOf(3), listOf(0, 7, 2))) for (p in 0..TouchDoc.TAP) {
            val got = TouchDoc.parse(TouchDoc.key(z, path, p))!!
            assertEquals(listOf(z, path, p), listOf(got.zone, got.path, got.pick))
        }
    }

    @Test fun anythingElseIsNothing() {
        listOf(null, "", "now", "now:1", "now::", "now::9", "now::-", "now:8:1", "now:1.:1", "all::1", "nope::2").forEach { assertNull(it, TouchDoc.parse(it)) }
    }

    @Test fun straightOnGoesThroughFolders() {
        val p = TouchTree.resolve(ring, emptyList(), 0) as TouchTree.Pick.Do
        assertSame(claude, p.slot)
        assertEquals(listOf(0, 0), p.path)
        assertSame(claude, (TouchTree.resolve(ring, listOf(0), 0) as TouchTree.Pick.Do).slot)
    }

    @Test fun emptySpotsAndRings() {
        val spot = TouchTree.resolve(ring, listOf(0), 3) as TouchTree.Pick.Spot
        assertEquals(listOf(0, 3), spot.path)
        assertTrue(!spot.live)
        assertTrue((TouchTree.resolve(ring, emptyList(), 2) as TouchTree.Pick.Spot).live)
        assertEquals(listOf(0), (TouchTree.resolve(ring, listOf(0), TouchDoc.TAP) as TouchTree.Pick.Ring).path)
        assertNull(TouchTree.resolve(ring, listOf(5), 0))
    }

    @Test fun turnsLeadIntoFoldersOnly() {
        val t = TouchTree.of(TouchDoc.ZONES.map { it to if (it == Zone.APPS) ring else null })
        assertEquals(7, t.nodes.size)
        assertSame(ai, t.nodes[t.nodes[4].into[0]].folder)
        assertEquals(0, t.nodes[4].into[4])
    }

    @Test fun buttonsComeBackAsSent() {
        assertEquals("habit/com.x/es", TouchDoc.parseTap("tap:habit/com.x/es:8"))
        listOf(null, "", "tap::8", "tap:a:3", "tap:a:-", "now:1:8").forEach { assertNull(it, TouchDoc.parseTap(it)) }
        assertNull(TouchDoc.parse("tap:a:8"))
    }

    @Test fun builds() {
        val png = TouchDoc.Png(1, 1, ByteArray(10))
        val nodes = TouchDoc.ZONES.map { TouchDoc.Node(it, emptyList(), List(8) { 0 }, List(8) { 0 }, List(9) { "x" }, List(9) { 5f }, List(8) { 0 }) }
        val doc = TouchDoc.build(500, 500, 2f, png, TouchDoc.Tiles(png, 1, 1, 1), nodes, TouchDoc.Colors(0, 0, 0, 0, 0))
        assertEquals(0, doc[0].toInt()) // the header comes first
        assertTrue(doc.size > 1000)
    }

    @Test fun aRingHeldOpenShowsAFolderInsteadOfGoingThrough() {
        val inner = Slot.Folder("Inner").also { it.slots[2] = Slot.App("a.b", "B") }
        val ring = Slot.Folder("Apps").also { it.slots[2] = inner }
        val p = TouchDoc.parse("apps::2o")!!
        assertEquals(listOf(2), (TouchTree.resolve(ring, p.path, p.pick, p.open) as TouchTree.Pick.Ring).path)
        assertTrue(TouchTree.resolve(ring, emptyList(), 2) is TouchTree.Pick.Do)
        listOf("apps::o", "apps::9o", "apps::-o").forEach { assertNull(it, TouchDoc.parse(it)) }
    }

    @Test fun buildsWithTwoBarsOfButtons() {
        val png = TouchDoc.Png(1, 1, ByteArray(10))
        val nodes = TouchDoc.ZONES.map { TouchDoc.Node(it, emptyList(), List(8) { 0 }, List(8) { 0 }, List(9) { "x" }, List(9) { 5f }, List(8) { 0 }) }
        val taps = List(TouchDoc.MOST_TAPS) { TouchDoc.Tap("garden/$it", true, it / 24f, 0f, (it + 1) / 24f, 0.5f, 0.07f) }
        val doc = TouchDoc.build(500, 700, 2f, png, TouchDoc.Tiles(png, 1, 1, 1), nodes, TouchDoc.Colors(0, 0, 0, 0, 0), TouchDoc.Bar(220, png), taps)
        assertTrue(String(doc, Charsets.ISO_8859_1).contains("tap:garden/23:"))
    }
}
