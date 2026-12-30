package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GardenTest {
    private fun json(n: Int, count: Int = n) = """{"v":1,"at":5,"count":$count,"people":[""" +
        (1..n).joinToString(",") { """{"id":$it,"name":"P$it","emoji":"","state":"BLOOM","hue":40,"grown":7}""" } + "]}"

    @Test fun readsWhatNowSends() {
        val g = Garden.parse(json(2))!!
        val p = g.plants[0]
        assertEquals(listOf(1L, "P1", Plant.State.BLOOM, 40, 0.7f), listOf(p.id, p.name, p.state, p.hue, p.grown))
        assertEquals(5L, g.at)
        // A state from a newer Now is still a plant; no name isn't anyone.
        val odd = Garden.parse("""{"v":1,"people":[{"id":1,"name":"A","state":"NEW"},{"id":2,"name":" "}]}""")!!
        assertEquals(listOf(Plant.State.GROW), odd.plants.map { it.state })
        listOf(null, "", "x", "{}", """{"v":1}""").forEach { assertNull(it, Garden.parse(it)) }
    }

    @Test fun whoFits() {
        val all = Garden.parse(json(12))!!.shown(360f)
        assertEquals(12 to 0, all.plants.size to all.more)
        val some = Garden.parse(json(20, 30))!!.shown(360f)
        assertEquals(11 to 19, some.plants.size to some.more)
        assertEquals(12, some.spots)
        val narrow = Garden.parse(json(12))!!.shown(250f)
        assertEquals(7 to 5, narrow.plants.size to narrow.more)
        assertEquals(0, Garden.parse(json(0))!!.shown(360f).spots)
    }

    @Test fun barsShareTheSpareHeight() {
        fun of(w: Float, h: Float, g: Boolean = true, b: Boolean = true) = Bars.of(w, h, g, b).let { it.garden to it.habits }
        assertEquals(52f to 52f, of(360f, 360f))
        assertEquals(58f to 52f, of(360f, 470f))
        assertEquals(76f to 76f, of(360f, 600f))
        assertEquals(0f to 76f, of(360f, 470f, g = false)) // as before there was a garden
        assertEquals(76f to 0f, of(360f, 470f, b = false))
        assertEquals(0f to 52f, of(250f, 250f))
        assertEquals(0f to 0f, of(150f, 400f))
    }

    @Test fun allTheButtonsFit() = assertTrue(Habits.MOST + Garden.MOST + 3 <= TouchDoc.MOST_TAPS)
}
