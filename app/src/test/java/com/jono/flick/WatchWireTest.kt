package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchWireTest {
    private fun trip(a: Doing.Answer) = WatchWire.parseAnswer(WatchWire.answerJson(a, 1234L))

    @Test fun answersSurviveTheTrip() {
        val act = trip(Doing.Answer(Doing.Pick.ACT, act = 9L))!!
        assertEquals(Doing.Pick.ACT, act.answer.pick)
        assertEquals(9L, act.answer.act)
        assertEquals(1234L, act.at)
        val up = trip(Doing.Answer(Doing.Pick.UP, ref = "p1/a", tap = "DO"))!!
        assertEquals("p1/a", up.answer.ref)
        assertEquals("DO", up.answer.tap)
        assertEquals(Doing.Pick.NOTHING, trip(Doing.Answer(Doing.Pick.NOTHING))!!.answer.pick)
        assertEquals(4, trip(Doing.Answer(Doing.Pick.FEEL, feel = 4))!!.answer.feel)
    }

    @Test fun incompleteOrUnknownAnswersAreIgnored() {
        assertNull(trip(Doing.Answer(Doing.Pick.NOTE)))
        for (j in listOf("", "{}", """{"pick":"ACT","at":1}""", """{"pick":"ACT","act":3}""",
            """{"pick":"FEEL","feel":9,"at":1}""", """{"pick":"DANCE","at":1}""")) assertNull(j, WatchWire.parseAnswer(j))
    }

    @Test fun lateAnswersAreNotFresh() {
        assertTrue(WatchWire.fresh(1_000_000, 1_060_000))
        assertFalse(WatchWire.fresh(1_000_000, 1_200_000))
    }
}
