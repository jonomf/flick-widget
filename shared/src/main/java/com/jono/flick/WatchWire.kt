package com.jono.flick

import org.json.JSONObject
import kotlin.math.abs

/**
 * What Flick on the phone and Flick on the watch say to each other over the Wearable Data Layer (which
 * only connects apps with the same package name and signing key). The phone keeps Now's last ring in a data
 * item; the watch asks for a fresh one and sends back what was picked as messages. Pure, unit-tested.
 */
object WatchWire {
    /** Data item, phone → watch: Now's ring JSON as sent, under [KEY_RING]. Deleted when there's no Now. */
    const val PATH_RING = "/now/ring"
    const val KEY_RING = "ring"
    /** Message, watch → phone: please push a fresh ring. No payload. */
    const val PATH_REQUEST = "/now/request"
    /** Message, watch → phone: the answer, as [answerJson]. */
    const val PATH_ANSWER = "/now/answer"
    /** What the phone's Flick says it can do (its res/values/wear.xml), so the watch finds the right device. */
    const val CAPABILITY_PHONE = "flick_phone"

    /**
     * Answers older than this are dropped: Now logs an activity from when it hears about it, so a late
     * one would be logged at the wrong time.
     */
    const val MAX_AGE_MS = 2 * 60_000L

    fun answerJson(a: Doing.Answer, at: Long): String =
        JSONObject().apply { for ((k, v) in Doing.extras(a, at)) put(k, v) }.toString()

    class Received(val answer: Doing.Answer, val at: Long)

    /** An answer from the watch, or null if it isn't a complete one. Notes can't come from a watch yet. */
    fun parseAnswer(json: String): Received? = runCatching {
        val o = JSONObject(json)
        val at = o.getLong("at")
        val a = when (Doing.Pick.valueOf(o.getString("pick"))) {
            Doing.Pick.ACT -> Doing.Answer(Doing.Pick.ACT, act = o.getLong("act"))
            Doing.Pick.UP -> Doing.Answer(Doing.Pick.UP, ref = o.getString("ref"), tap = o.getString("tap"))
            Doing.Pick.NOTHING -> Doing.Answer(Doing.Pick.NOTHING)
            Doing.Pick.FEEL -> Doing.Answer(Doing.Pick.FEEL, feel = o.getInt("feel").also { require(it in 1..5) })
            Doing.Pick.NOTE -> return null
        }
        Received(a, at)
    }.getOrNull()

    fun fresh(at: Long, now: Long) = abs(now - at) <= MAX_AGE_MS
}
