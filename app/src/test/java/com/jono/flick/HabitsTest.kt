package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HabitsTest {
    private val pkg = "com.jono.duowidget"
    private val json = """{"v":1,"items":[
        {"key":"es","label":"Spanish","glyph":"E","done":true,"until":1000,"text":"+35","todo":"Spanish"},
        {"key":"ja","label":"Japanese","done":false,"until":1000,"known":false},
        {"key":"no:good","label":"X"}]}"""

    @Test fun readsWhatWasSent() {
        val (es, ja) = Habits.parse(pkg, json, 500)!!.also { assertEquals(2, it.size) }
        assertTrue(es.done && es.known)
        assertEquals("+35", es.text)
        assertFalse(ja.done || ja.known)
        assertEquals("J", ja.glyph)
        assertEquals("Japanese", ja.text)
    }

    @Test fun doneEndsWithTheDay() {
        val es = Habits.parse(pkg, json, 1000)!![0]
        assertFalse(es.done)
        assertEquals("Spanish", es.text)
    }

    @Test fun notReadable() = listOf(null, "", "x", "{}", """{"v":1}""").forEach { assertNull(it, Habits.parse(pkg, it, 0)) }

    @Test fun tapsNameTheirApp() {
        val (p, key) = Habits.tapped(Habits.parse(pkg, json, 0)!![0].tap)!!
        assertEquals(pkg to "es", p.pkg to key)
        listOf("", "habit/", "habit/com.other/es", "media/es", "habit/$pkg").forEach { assertNull(it, Habits.tapped(it)) }
    }

    @Test fun checkInComesFirstUnderItsFlap() {
        val p = Habits.PROVIDERS.first().pkg
        assertEquals("com.jono.todoistwidget", p)
        val sent = """{"v":1,"items":[{"key":"checkin","label":"Todoist check-in","done":true,"until":1000,"flap":true,"text":"Reviewed","todo":"Check in"}]}"""
        assertTrue(Habits.parse(p, sent, 500)!![0].let { it.done && it.flap && it.text == "Reviewed" })
        assertTrue(Habits.parse(p, sent, 1000)!![0].let { !it.done && it.flap && it.text == "Check in" })
        assertFalse(Habits.parse(pkg, json, 0)!![0].flap)
    }

    @Test fun barTakesTheSpareHeight() {
        assertEquals(76f, Habits.height(360f, 470f), 0f)
        assertEquals(60f, Habits.height(360f, 420f), 0f)
        assertEquals(52f, Habits.height(360f, 360f), 0f)
        assertEquals(0f, Habits.height(150f, 400f), 0f)
    }
}
