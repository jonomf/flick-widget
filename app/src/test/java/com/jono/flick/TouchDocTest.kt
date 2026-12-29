package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchDocTest {
    @Test fun keysComeBackAsSent() {
        for (z in TouchDoc.ZONES) for (p in 0..TouchDoc.TAP) assertEquals(z to p, TouchDoc.parse(TouchDoc.key(z, p)))
    }

    @Test fun anythingElseIsNothing() {
        listOf(null, "", "now", "now:", "now:9", "now:-1", "all:1", "nope:2", "now:x").forEach { assertNull(it, TouchDoc.parse(it)) }
    }

    @Test fun buildsWithARingPerZone() {
        val png = TouchDoc.Png(1, 1, ByteArray(10))
        val rings = TouchDoc.ZONES.map { TouchDoc.Ring(png, List(9) { "x" }) }
        val doc = TouchDoc.build(500, 500, 2f, png, rings, TouchDoc.Colors(0, 0, 0))
        assertEquals(0, doc[0].toInt()) // the header comes first
        assertTrue(doc.size > 1000)
    }
}
