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
        assertEquals(listOf("Chores + Family", "42m", "▸ at 6:05 · Pack bags"), Say.now(r, 43 * 60_000L))
    }

    @Test fun aloneAndTheLastPlaceAreOnlyWhatNowSays() {
        val said = Doing.parse("""{"v":1,"at":1,"on":{"act":3,"name":"Read","with":[],"alone":true},"lastPlace":{"name":"Library","emoji":""}}""")!!
        assertTrue(said.on!!.alone)
        assertEquals("Library", said.lastPlace!!.name)
        val r = Doing.parse(json)!!
        assertTrue(!r.on!!.alone && r.lastPlace == null)
    }

    @Test fun placesGetTheirIconFromTheirName() {
        fun k(s: String) = Places.kind(s)
        assertEquals(Places.Kind.HOME, k("Home"))
        assertEquals(Places.Kind.HOUSE, k("Ana's House"))
        assertEquals(Places.Kind.HOUSE, k("Ben’s place"))
        assertEquals(Places.Kind.HOUSE, k("Ana's home"))
        assertEquals(Places.Kind.CAFE, k("Corner Coffee Shop"))
        assertEquals(Places.Kind.WORK, k("Office"))
        assertEquals(Places.Kind.CARE, k("St. Mary Hospital"))
        assertEquals(Places.Kind.PIN, k("Springfield"))
        assertEquals(Places.Kind.PIN, k("Parkside")) // whole words only
        assertEquals(Places.Kind.PIN, k(""))
        assertEquals("Ana's", Places.short("Ana's House"))
        assertEquals("Office", Places.short("Office"))
        assertEquals("A", Places.letter("Ana's House"))
        assertEquals("S", Places.letter("Springfield"))
        assertNull(Places.letter("Home"))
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

    @Test fun theDayFitsWithoutItsShortestParts() {
        fun st(name: String, at: Long, to: Long?, who: String? = null, face: Int? = null) =
            Doing.Stretch(at, to, listOf(Doing.Thing(name, "")), listOfNotNull(who?.let { Doing.Thing(it, "") }), face)
        val day = listOf(st("Eat", 0, 30), st("Work", 30, 100), st("Work", 100, 200, face = 2), st("Walk", 200, 210), st("Eat", 210, 260, "Ana"), st("Rest", 299, null))
        fun names(n: Int) = Day.fit(day, n, 300).map { it.acts[0].name }
        assertEquals(listOf("Eat", "Work", "Walk", "Eat", "Rest"), names(9))
        val work = Day.fit(day, 9, 300)[1]
        assertEquals(30L, work.at)
        assertEquals(200L, work.to)
        assertEquals(2, work.face)
        assertEquals(listOf("Eat", "Work", "Eat", "Rest"), names(4))
        assertEquals("the latest always stays", listOf("Work", "Rest"), names(2))
        assertEquals(listOf("Rest"), names(1))
        assertEquals(listOf<String>(), names(0))
    }

    @Test fun theDayFromNow() {
        val r = Doing.parse("""{"v":1,"at":1,"on":null,"day":[{"at":5,"to":9,"acts":[{"name":"Eat","emoji":"🍽"}],"with":[{"name":"Ana","emoji":""}],
            "mood":{"face":4,"emoji":"🙂"}},{"at":9,"to":null,"acts":[],"with":[]},{"at":10,"to":null,"acts":[{"name":"Rest","emoji":""}],"with":[],"mood":null}]}""")!!
        assertEquals(listOf("🍽", "R"), r.day.map { it.acts[0].symbol })
        assertEquals(listOf(9L, null), r.day.map { it.to })
        assertEquals(listOf(4, null), r.day.map { it.face })
        assertEquals("Ana", r.day[0].with[0].name)
    }

    @Test fun eventsStandWhereTheyHappened() {
        val r = Doing.parse("""{"v":1,"at":1,"on":null,"day":[{"at":0,"to":600000,"acts":[{"name":"Eat","emoji":""}],"with":[]},
            {"at":600000,"to":null,"acts":[{"name":"Chores","emoji":"🧹"}],"with":[]}],
            "events":[{"at":700000,"act":{"name":"Phone","emoji":"📱"},"with":[{"name":"Sam","emoji":""}],"note":"her new number"},
            {"at":800000,"act":null,"with":[],"note":"x"},{"at":900000,"act":null,"with":[],"note":null}]}""")!!
        assertTrue(r.takesEvents)
        assertEquals("one that says nothing isn't there", 2, r.events.size)
        fun names(n: Int) = Day.fit(r.day, n, 1_000_000L, r.events).map { it.acts[0].symbol }
        assertEquals(listOf("E", "🧹", "📱", "✎"), names(9))
        assertEquals("the short stretch goes first", listOf("🧹", "📱", "✎"), names(3))
        assertEquals("what's going on stays", listOf("🧹", "✎"), names(2))
        assertEquals(listOf("✎"), names(1))
        val phone = Day.fit(r.day, 9, 1_000_000L, r.events)[2]
        assertTrue(phone.event && phone.note && phone.with[0].name == "Sam")
        assertTrue(!Doing.parse("""{"v":1,"at":1}""")!!.takesEvents)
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
        assertEquals("An", People.initials(" ana "))
        assertEquals("X", People.initials("x"))
        assertEquals("?", People.initials(" "))
        assertEquals(People.color("Ana"), People.color(" ana"))
    }
}
