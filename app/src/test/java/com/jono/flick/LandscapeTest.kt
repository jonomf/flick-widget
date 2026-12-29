package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LandscapeTest {
    private val json = """{"v":1,"at":9,
        "on":{"act":3,"name":"Chores","emoji":"🧹","title":null,"since":60000,
              "also":[{"name":"Family","emoji":"🏡"}],"with":[{"name":"Ana","emoji":""},{"name":"Ben","emoji":"🦊"},{"name":"","emoji":""}],
              "place":{"name":"Home","emoji":"🏠"},"context":null},
        "up":{"ref":"p/a","title":"Pack bags","line":"at 6:05","phase":"NEXT","tap":"DO"},
        "mood":{"face":4,"name":"good","at":5,"emoji":"🙂","tags":[{"name":"calm","emoji":"🌊"}]}}"""

    @Test fun whatNowSaysIsAllThere() {
        val r = Doing.parse(json)!!
        val on = r.on!!
        assertEquals(listOf("🧹", "🏡"), Say.emoji(on))
        assertEquals(listOf("Ana", "Ben"), on.with.map { it.name })
        assertEquals("A", on.with[0].symbol)
        assertEquals("Home", on.place!!.name)
        assertNull(on.context)
        assertEquals("🙂", r.mood!!.emoji)
        assertEquals(listOf("🌊"), r.mood!!.tags.map { it.emoji })
        assertEquals(listOf("Chores + Family", "42m · 🏠 Home", "▸ at 6:05 · Pack bags"), Say.now(r, 43 * 60_000L))
    }

    @Test fun anOlderNowStillWorks() {
        val r = Doing.parse("""{"v":1,"at":1,"on":{"act":3,"name":"Eat","emoji":"","title":"Lunch","since":0},"mood":{"face":2,"name":"meh","at":5}}""")!!
        assertEquals(listOf("Lunch"), Say.now(r, 100))
        assertEquals(listOf("E"), Say.emoji(r.on!!))
        assertTrue(r.on!!.with.isEmpty() && r.mood!!.tags.isEmpty())
        assertNull(r.idle)
    }

    @Test fun nothingOnSaysSinceWhen() {
        val r = Doing.parse("""{"v":1,"at":1,"on":null,"idle":60000}""")!!
        assertEquals(listOf("Nothing on", "5m"), Say.now(r, 6 * 60_000L))
        assertEquals(listOf("Now isn't connected"), Say.now(null, 0))
    }

    @Test fun shortTimes() {
        val m = 60_000L
        assertEquals(
            listOf("just now", "just now", "59m", "1h", "1h 20m", "7h", "2d"),
            listOf(-5L, 0L, 59 * m, 60 * m, 80 * m, 7 * 60 * m + 5 * m, 49 * 60 * m).map { Say.ago(it) },
        )
    }

    @Test fun theRightPicture() {
        val have = listOf("Ana Lopez", "Ben", "Cleo Diaz", "Cleo Park")
        assertEquals("Ana Lopez", People.match("ana", have))
        assertEquals("Ben", People.match(" Ben ", have))
        assertNull("two of them: not a guess", People.match("Cleo", have))
        assertEquals("Cleo Park", People.match("cleo park", have))
        assertNull(People.match("Dan", have))
        assertNull(People.match("", have))
        assertEquals("AL", People.initials("Ana Lopez"))
        assertEquals(People.color("Ana"), People.color(" ana"))
    }
}
