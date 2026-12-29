package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Test

class ZoneAppsTest {
    private fun app(p: String) = Slot.App(p, p)
    private val chat = Slot.Contact("Ana", "1", Slot.Contact.WHATSAPP)
    private val ring = Slot.Folder("Flick").apply {
        slots[0] = app("up"); slots[1] = app("ne"); slots[2] = app("right"); slots[4] = chat; slots[6] = app("left")
    }
    private fun names(recent: List<Slot>, chosen: Map<String, Boolean> = emptyMap()) = ZoneApps.pick(recent, ring, chosen).map { it.label }

    @Test fun withNothingElseTheMainFour() {
        val out = listOf("com.jono.nowwidget", "com.jono.anything", "com.android.vending", "com.audible.application")
        assertEquals(listOf("up", "right", "Ana", "left"), names(out.map { app(it) }))
    }

    @Test fun recentFirstEachOnceAtMostSix() {
        assertEquals(listOf("maps", "Ana", "up", "right", "left"), names(listOf(app("maps"), app("com.jono.x"), chat, app("up"))))
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), names("abcdefg".map { app(it.toString()) }))
    }

    @Test fun yourChoiceWins() {
        assertEquals(
            listOf("com.jono.x", "up", "right", "Ana", "left"),
            names(listOf(app("com.jono.x"), app("maps")), mapOf("com.jono.x" to true, "maps" to false)),
        )
    }
}
