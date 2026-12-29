package com.jono.flick

import org.json.JSONArray
import org.json.JSONObject

/**
 * The "what are you doing?" ring: Now (com.jono.nowwidget) hands Flick a ready-made ring as JSON
 * (docs/FLICK.md in the Now repo is the contract), Flick shows it as the first ring and sends back
 * what was picked. Flick never keeps activities or a log. Pure Kotlin + org.json, unit-tested.
 */
object Doing {
    const val NOW_PKG = "com.jono.nowwidget"
    /** Now → Flick, extra [EXTRA_RING]. */
    const val ACTION_RING = "com.jono.flick.action.RING"
    const val EXTRA_RING = "ring"
    /** Flick → Now: please push a fresh ring. */
    const val ACTION_RING_REQUEST = "com.jono.nowwidget.action.RING_REQUEST"
    /** Flick → Now: open the note entry (an activity, started while Flick is in front). */
    const val ACTION_NOTE = "com.jono.nowwidget.action.NOTE"
    /** Flick → Now: open the event box, for something that just happened (an activity too). */
    const val ACTION_EVENT = "com.jono.nowwidget.action.EVENT"
    /** Flick → Now: open the box that says which one it is that's on, the game or the movie (an activity too). */
    const val ACTION_TITLE = "com.jono.nowwidget.action.TITLE"
    /** Flick → Now: open the full panel (an activity too). */
    const val ACTION_PANEL = "com.jono.nowwidget.action.PANEL"
    /** Flick → Now: the answer. */
    const val ACTION_DOING = "com.jono.nowwidget.action.DOING"

    /** Now → Flick: Now's widget opens the ring (the NowWheel alias of FlickActivity). */
    const val ACTION_WHEEL = "com.jono.flick.action.WHEEL"

    /** SHA-256 of Now's signing certificate (from the Now repo's committed keystore/now.jks). */
    const val NOW_CERT_SHA256 = "4C87AE7C4427F5906EAC2B5C025C9F704CBA56BB0FBBE02E98817912DC2590B8"

    enum class Pick {
        UP, ACT, NOTHING, NOTE, EVENT, WHICH, FEEL;

        /** Opens a box of Now's, rather than telling it something: no apps come after. */
        val opens: Boolean get() = this == NOTE || this == EVENT || this == WHICH
    }

    class Answer(
        val pick: Pick,
        val act: Long? = null,
        val ref: String? = null,
        val tap: String? = null,
        val feel: Int? = null,
    )

    /** Something with a name and maybe an emoji: another activity, a person, a place, a feeling's word. */
    class Thing(val name: String, val emoji: String) {
        val symbol: String get() = emoji.ifBlank { name.take(1).uppercase() }
        val label: String get() = listOf(emoji, name).filter { it.isNotBlank() }.joinToString(" ")
    }
    /**
     * [also]: the other activities on it; [with]: who's there. (Only from a Now that says.) [alone]: you said
     * there's no one; without it, nobody in [with] only means it wasn't said.
     */
    class On(
        val act: Long, val name: String, val emoji: String, val title: String?, val since: Long,
        val also: List<Thing> = emptyList(), val with: List<Thing> = emptyList(), val place: Thing? = null, val context: Thing? = null,
        val alone: Boolean = false,
        /** How to ask which one it is ("Which game?"); null: not something to ask, or an older Now. */
        val ask: String? = null,
    )
    class Up(val ref: String, val title: String, val line: String, val phase: String, val tap: String)
    class Act(val id: Long, val name: String, val emoji: String)
    class Group(val name: String, val acts: List<Act>)
    class Ring(
        val at: Long,
        val on: On?,
        val up: Up?,
        val lock: Boolean,
        val groups: List<Group>,
        val spare: List<Pick>,
        /** The last feeling noted today, if Now says. */
        val mood: Mood? = null,
        /** Nothing on: since when. */
        val idle: Long? = null,
        /** Today so far, oldest first. */
        val day: List<Stretch> = emptyList(),
        /** Today's one-off events, oldest first. */
        val events: List<Event> = emptyList(),
        /** This Now knows events (it sends them, even when there are none). */
        val takesEvents: Boolean = false,
        /** The last place said, when what's on (or nothing) has none. */
        val lastPlace: Thing? = null,
    )
    /** Something that happened at [at] while what was on went on ("messaged Sam"). [act]: null when it's only words. */
    class Event(val at: Long, val act: Thing?, val with: List<Thing>, val note: String?)
    /** Part of the day: what, who, and how it felt. [to]: null while it's going on. */
    class Stretch(
        val at: Long, val to: Long?, val acts: List<Thing>, val with: List<Thing>, val face: Int? = null, val feel: String = "",
        /** Not a stretch at all but a one-off [Event], made to stand in the same row; [note]: it has words. */
        val event: Boolean = false, val note: Boolean = false,
    )
    /** [face]: 1 (frown) to 5 (smile). */
    class Mood(val face: Int, val name: String, val at: Long, val emoji: String = "", val tags: List<Thing> = emptyList())

    // ---------------------------------------------------------------- reading Now's ring

    /** Now's ring JSON, or null if it isn't one (then Flick behaves as if Now weren't there). */
    fun parse(json: String?): Ring? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(json)
            if (o.optInt("v", 0) < 1) return null
            val on = o.optJSONObject("on")?.let {
                On(
                    it.optLong("act"), it.optString("name"), it.optString("emoji"),
                    it.optStr("title"), it.optLong("since"),
                    things(it, "also"), things(it, "with"), thing(it.optJSONObject("place")), thing(it.optJSONObject("context")),
                    it.optBoolean("alone"), it.optStr("ask"),
                )
            }
            val up = o.optJSONObject("up")?.let {
                val ref = it.optStr("ref") ?: return@let null
                Up(ref, it.optString("title"), it.optString("line"), it.optString("phase"), it.optString("tap", "DO"))
            }
            val groups = (o.optJSONArray("groups") ?: JSONArray()).objects().map { g ->
                Group(
                    g.optString("name"),
                    (g.optJSONArray("acts") ?: JSONArray()).objects()
                        .filter { it.has("id") }
                        .map { Act(it.getLong("id"), it.optString("name"), it.optString("emoji")) },
                )
            }.take(MAX_GROUPS)
            val spareArr = o.optJSONArray("spare")
            val spare = if (spareArr == null) listOf(Pick.NOTHING, Pick.NOTE)
            else (0 until spareArr.length()).mapNotNull { i ->
                when (spareArr.optString(i)) {
                    "NOTHING" -> Pick.NOTHING
                    "NOTE" -> Pick.NOTE
                    else -> null
                }
            }.distinct().take(2)
            val mood = o.optJSONObject("mood")?.let { m ->
                m.optInt("face").takeIf { it in 1..5 }?.let { Mood(it, m.optString("name"), m.optLong("at"), m.optString("emoji"), things(m, "tags")) }
            }
            Ring(o.optLong("at"), on, up, o.optBoolean("lock", false), groups, spare, mood, o.optLong("idle").takeIf { it > 0 }, day(o.optJSONArray("day")),
                events(o.optJSONArray("events")), o.has("events"), thing(o.optJSONObject("lastPlace")))
        }.getOrNull()
    }

    private fun day(a: JSONArray?): List<Stretch> = a?.objects().orEmpty().map { s ->
        val m = s.optJSONObject("mood")
        Stretch(
            s.optLong("at"), s.optLong("to").takeIf { it > 0 }, things(s, "acts"), things(s, "with"),
            m?.optInt("face")?.takeIf { it in 1..5 }, m?.optString("emoji").orEmpty(),
        )
    }.filter { it.acts.isNotEmpty() }
    private fun events(a: JSONArray?): List<Event> = a?.objects().orEmpty().map { e ->
        Event(e.optLong("at"), thing(e.optJSONObject("act")), things(e, "with"), e.optStr("note"))
    }.filter { it.act != null || it.with.isNotEmpty() || it.note != null }
    private fun thing(o: JSONObject?): Thing? =
        o?.let { Thing(it.optString("name"), it.optString("emoji")) }?.takeIf { it.name.isNotBlank() || it.emoji.isNotBlank() }
    private fun things(o: JSONObject, k: String): List<Thing> = o.optJSONArray(k)?.objects().orEmpty().mapNotNull { thing(it) }
    private fun JSONObject.optStr(k: String): String? = if (has(k) && !isNull(k)) optString(k).ifEmpty { null } else null
    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    // ---------------------------------------------------------------- the rings

    const val MAX_GROUPS = 5
    const val UP_SLOT = 0
    /** Groups go clockwise after Up; the two spare answers always sit at W and NW. */
    val GROUP_SLOTS = listOf(1, 2, 3, 4, 5)
    val SPARE_SLOTS = listOf(6, 7)
    /**
     * Inside a group, where its activities go, relative to the group's own direction: the first
     * straight on (a flick through picks it), then clear turns away, the near ones last.
     */
    val ACT_OFFSETS = listOf(0, -2, 2, 4, -3, 3, -1, 1)
    /** The five faces, 1 (bad) to 5 (good), from W round to E over the top. */
    val FEEL_SLOTS = listOf(6, 7, 0, 1, 2)

    const val GLYPH_PLAY = "▶"
    const val GLYPH_DONE = "✓"
    const val GLYPH_NOTHING = "○"
    const val GLYPH_NOTE = "✎"
    const val GLYPH_EVENT = "✦"
    const val GLYPH_WHICH = "🏷️"
    /** A Now with room to spare (fewer than five groups) has "Something happened" here. */
    const val EVENT_SLOT = 5
    /** Faces are drawn, not typed: glyph "face:N". */
    fun faceGlyph(n: Int) = "face:$n"
    fun faceOf(glyph: String?): Int? =
        if (glyph != null && glyph.startsWith("face:")) glyph.substring(5).toIntOrNull() else null

    /** Slot index for the [k]th activity of the group at [groupSlot]. */
    fun actSlot(groupSlot: Int, k: Int): Int = ((groupSlot + ACT_OFFSETS[k]) % 8 + 8) % 8

    /** Whether step titles must be hidden: shown over the lock screen and Now says not to. */
    fun hideTitles(ring: Ring, overLock: Boolean) = overLock && !ring.lock

    /** Up's label: what tapping it does, then the step (or just "planned step" when titles are hidden). */
    fun upLabel(up: Up, hide: Boolean): String {
        val title = if (hide || up.title.isBlank()) "planned step" else up.title
        val verb = when (up.tap) {
            "DONE" -> "Done:"
            "RESUME" -> "Back to"
            "NEXT" -> "Next:"
            else -> "Start"
        }
        return listOf("$verb $title", up.line).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /**
     * The first ring. Every answer except "Add a note" is a folder whose slots are the app ring
     * ([apps]' own slots), so one stroke can answer and go on into an app.
     */
    fun menu(ring: Ring, apps: Slot.Folder, overLock: Boolean = false, wheel: Slot.Folder? = null): Slot.Folder {
        val root = Slot.Folder("Doing")
        fun answer(name: String, a: Answer, glyph: String) =
            Slot.Folder(name, if (a.pick.opens) MutableList(Slot.SLOTS) { null } else apps.slots, a, glyph)
        if (wheel != null) {
            // Your own Now wheel (Wheels.kt): the same places, each answer leading on into the apps.
            fun walk(f: Slot.Folder, into: Slot.Folder): Slot.Folder {
                f.slots.forEachIndexed { i, s ->
                    into.slots[i] = when (s) {
                        is Slot.Act -> Wheels.answer(s.key, ring)?.let { a ->
                            val step = ring.up?.takeIf { a.pick == Pick.UP }
                            answer(step?.let { upLabel(it, hideTitles(ring, overLock)) } ?: s.label, a, s.glyph)
                        }
                        is Slot.Folder -> walk(s, Slot.Folder(s.name, glyph = s.glyph ?: s.name.take(1).uppercase()))
                        else -> s
                    }
                }
                return into
            }
            return walk(wheel, root)
        }
        ring.up?.let { up ->
            root.slots[UP_SLOT] = answer(
                upLabel(up, hideTitles(ring, overLock)),
                Answer(Pick.UP, ref = up.ref, tap = up.tap),
                if (up.tap == "DONE") GLYPH_DONE else GLYPH_PLAY,
            )
        }
        ring.groups.forEachIndexed { gi, g ->
            val slot = GROUP_SLOTS.getOrNull(gi) ?: return@forEachIndexed
            val acts = g.acts.take(Slot.SLOTS)
            when (acts.size) {
                0 -> {}
                // A group of one: the activity itself, straight there.
                1 -> root.slots[slot] = answer(acts[0].name, Answer(Pick.ACT, act = acts[0].id), acts[0].emoji.ifBlank { acts[0].name.take(1) })
                else -> {
                    val f = Slot.Folder(g.name, glyph = g.name.take(1).uppercase())
                    acts.forEachIndexed { k, a ->
                        f.slots[actSlot(slot, k)] = answer(a.name, Answer(Pick.ACT, act = a.id), a.emoji.ifBlank { a.name.take(1) })
                    }
                    root.slots[slot] = f
                }
            }
        }
        ring.spare.forEachIndexed { k, p ->
            val slot = SPARE_SLOTS.getOrNull(k) ?: return@forEachIndexed
            root.slots[slot] = when (p) {
                Pick.NOTHING -> answer("Nothing right now", Answer(Pick.NOTHING), GLYPH_NOTHING)
                else -> answer("Add a note", Answer(Pick.NOTE), GLYPH_NOTE)
            }
        }
        if (ring.takesEvents && root.slots[EVENT_SLOT] == null) root.slots[EVENT_SLOT] = answer("Something happened", Answer(Pick.EVENT), GLYPH_EVENT)
        return root
    }

    /** Flick → Now: the day as a panel (an activity too), with [EXTRA_PICTURES]. */
    const val ACTION_DAY = "com.jono.nowwidget.action.DAY"
    const val EXTRA_PICTURES = "pictures"
    /** Where the day is in the feeling ring: down, clear of the faces. */
    const val DAY_SLOT = 4

    /**
     * The optional third ring: five faces. Each face is an answer with nothing after it. [day]: the way into
     * the day's panel too (the feeling zone's own ring; not the one that asks after an app opens).
     */
    fun feelMenu(day: Boolean = false): Slot.Folder {
        val f = Slot.Folder("How is it?")
        FEEL_SLOTS.forEachIndexed { i, s ->
            val n = i + 1
            f.slots[s] = Slot.Folder(n.toString(), MutableList(Slot.SLOTS) { null }, Answer(Pick.FEEL, feel = n), faceGlyph(n))
        }
        if (day) f.slots[DAY_SLOT] = Wheels.day()
        return f
    }

    /** Where a stroke's path (slot indexes from [root]) answered: the answer, and the path after it. */
    class Along(val answer: Answer, val index: Int, val rest: List<Int>)

    fun along(root: Slot.Folder, path: List<Int>): Along? {
        var f: Slot.Folder = root
        path.forEachIndexed { n, i ->
            val s = f.slots.getOrNull(i) as? Slot.Folder ?: return null
            s.answer?.let { return Along(it, n, path.drop(n + 1)) }
            f = s
        }
        return null
    }

    /** The extras of the DOING broadcast for [a], picked at [at] (ms). */
    fun extras(a: Answer, at: Long): Map<String, Any> {
        val m = LinkedHashMap<String, Any>()
        m["pick"] = a.pick.name
        when (a.pick) {
            Pick.ACT -> a.act?.let { m["act"] = it }
            Pick.UP -> {
                a.ref?.let { m["ref"] = it }
                a.tap?.let { m["tap"] = it }
            }
            Pick.FEEL -> a.feel?.let { m["feel"] = it }
            Pick.NOTHING, Pick.NOTE, Pick.EVENT, Pick.WHICH -> {}
        }
        m["at"] = at
        return m
    }

    /** Lines for the centre of the first ring: what's on and since when ([clock] formats a time). */
    fun onLines(ring: Ring, overLock: Boolean, clock: (Long) -> String): List<String> {
        val on = ring.on ?: return listOf("Nothing on")
        val out = mutableListOf(listOf(on.emoji, on.name).filter { it.isNotBlank() }.joinToString(" "))
        if (!hideTitles(ring, overLock)) on.title?.takeIf { it.isNotBlank() }?.let { out += it }
        if (on.since > 0) out += "since " + clock(on.since)
        return out
    }

    // ---------------------------------------------------------------- where rings go

    class P(val x: Float, val y: Float)

    /**
     * Every ring after the first opens where the first touch began ([anchor]), not where the
     * last flick ended ([end]), so the rings never wander out of reach. No anchor: at [end].
     */
    fun nextRingAt(anchor: P?, end: P): P = anchor ?: end

    /** Keeps a ring centre [margin] inside a [w]×[h] screen, clear of [top] and [bottom] bands. */
    fun clamp(p: P, w: Float, h: Float, margin: Float, top: Float, bottom: Float): P {
        fun cl(v: Float, lo: Float, hi: Float) = if (lo > hi) (lo + hi) / 2 else v.coerceIn(lo, hi)
        return P(cl(p.x, margin, w - margin), cl(p.y, margin + top, h - margin - bottom))
    }
}
