package com.jono.flick

import org.json.JSONArray
import org.json.JSONObject

/**
 * The zones: the big home-screen widget split into areas, each showing how one part of life stands
 * now and opening that part's own ring. Other apps hand Flick theirs ready-made as JSON
 * (docs/ZONES.md) and get back the key of what was picked. Pure Kotlin + org.json, unit-tested.
 */
enum class Zone(val id: String, val title: String) {
    NOW("now", "Now"),
    MOMMA("momma", "Momma"),
    APPS("apps", "Apps"),
    FEEL("feel", "Feeling"),
    MEDIA("media", "Media"),
    ALL("all", "Everything");

    companion object {
        fun of(id: String?): Zone? = values().firstOrNull { it.id == id }
    }
}

object Zones {
    /** An app that provides a zone: its package, its certificates (SHA-256) and how it takes a pick. */
    class Provider(val zone: Zone, val pkg: String, val cert: String) {
        val pickAction = "$pkg.action.FLICK_PICK"
        val requestAction = "$pkg.action.ZONE_REQUEST"
    }

    const val ACTION_ZONE = "com.jono.flick.action.ZONE"
    const val ACTION_ZONE_WHEEL = "com.jono.flick.action.ZONE_WHEEL"
    const val EXTRA_ZONE = "zone"
    const val EXTRA_JSON = "json"
    const val EXTRA_KEY = "key"
    const val EXTRA_AT = "at"

    val PROVIDERS = listOf(
        Provider(Zone.MOMMA, "com.jono.mommawidget", "3460D82974E34E39C503639DD955DA031D8D4009196E54D7FE22A9901CF742AA"),
        Provider(Zone.MEDIA, "com.jono.audiobookwidget", "3F89159BCC57A8125131B6D49511BE9D54010D77B560B7450EEEC2681D140579"),
    )

    fun provider(z: Zone?): Provider? = PROVIDERS.firstOrNull { it.zone == z }

    // ---------------------------------------------------------------- what an app hands over

    /** How a zone stands: its big symbol (or picture), a title and one line. [on]: something's going on. */
    class State(val glyph: String, val title: String, val line: String, val art: String?, val on: Boolean, val pills: List<Pill> = emptyList())

    /** A small yes-or-no on the zone's picture: [icon] in colour once it's done, grey before that and again after [until]. */
    class Pill(val icon: String, val label: String, private val on: Boolean, private val until: Long) {
        fun done(at: Long) = on && at < until
    }

    private const val MOST_PILLS = 2
    /** The icons there are ([Landscape] draws them). */
    private val ICONS = setOf("video")

    private fun pills(a: JSONArray?): List<Pill> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
        .filter { it.optString("icon") in ICONS }.take(MOST_PILLS)
        .map { Pill(it.optString("icon"), it.optString("label"), it.optBoolean("on"), it.optLong("until", Long.MAX_VALUE)) }
    /** [ring]: its own arrangement. [options]: everything it offers, to build another from. */
    class Sent(val at: Long, val state: State, val ring: Slot.Folder, val options: List<Slot>, val tiles: List<Tile> = emptyList())
    /**
     * One of Media's tiles: the latest of its [type] (MUSIC, PODCASTS or BOOKS), played or paused by picking [key]. [pkg]: its app.
     * [title] is empty when nothing of that type has played yet.
     */
    class Tile(val type: String, val key: String, val pkg: String, val glyph: String, val title: String, val line: String, val art: String?, val on: Boolean)

    fun parse(zone: Zone, json: String?): Sent? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(json)
            if (o.optInt("v", 0) < 1) return null
            val s = o.optJSONObject("state") ?: JSONObject()
            val ring = folder(zone, zone.title, "", o.optJSONArray("ring") ?: JSONArray(), null, 0)
            Sent(
                o.optLong("at"),
                State(s.optString("glyph"), s.optString("title"), s.optString("line"), s.optStr("art"), s.optBoolean("on"), pills(s.optJSONArray("pills"))),
                ring, options(zone, o.optJSONArray("options"), ring), tiles(o.optJSONArray("tiles")),
            )
        }.getOrNull()
    }

    private fun tiles(a: JSONArray?): List<Tile> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map {
        Tile(
            it.optString("type"), it.optString("key"), it.optString("pkg"), it.optString("glyph"),
            it.optString("title"), it.optString("line"), it.optStr("art"), it.optBoolean("on"),
        )
    }.filter { it.key.isNotEmpty() && Wheels.tileSlot(it.type) != null }.distinctBy { it.type }

    /** The covers on offer besides the one playing, each once: recent books and albums. */
    fun covers(s: Sent): List<String> {
        val out = LinkedHashSet<String>()
        fun walk(x: Slot?) {
            when (x) {
                is Slot.Act -> x.art?.let { out += it }
                is Slot.Folder -> x.slots.forEach { walk(it) }
                else -> {}
            }
        }
        s.options.forEach { walk(it) }
        return out.filter { it != s.state.art }
    }

    private const val MAX_DEPTH = 4

    /** What [list] offers, then whatever the ring has besides (all there is, from an app that sends no list). */
    private fun options(zone: Zone, list: JSONArray?, ring: Slot.Folder): List<Slot> {
        val out = LinkedHashMap<String, Slot>()
        fun add(s: Slot?) { Wheels.keyOf(s)?.let { out.putIfAbsent(it, s!!) } }
        for (k in 0 until (list?.length() ?: 0)) list!!.optJSONObject(k)?.let { add(item(zone, it, 0, 0)) }
        fun walk(f: Slot.Folder) {
            f.slots.forEachIndexed { i, s ->
                if (s is Slot.Folder && s.live == null) walk(s)
                else if (s is Slot.Folder) add(Slot.Folder(s.name, MutableList(Slot.SLOTS) { s.slots[(it + i) % Slot.SLOTS] }, null, s.glyph, s.live))
                else add(s)
            }
        }
        walk(ring)
        return out.values.toList()
    }

    /** One item at direction [at]: an action (`key`), a folder (`ring`), or a list its app fills (both). */
    private fun item(zone: Zone, o: JSONObject, at: Int, depth: Int): Slot? {
        val label = o.optString("label")
        val sub = o.optJSONArray("ring")
        val key = o.optString("key")
        val g = o.optString("glyph").ifBlank { label.take(1) }
        return when {
            sub != null && sub.length() > 0 && depth < MAX_DEPTH -> folder(
                zone, label, g, sub, at, depth + 1, if (key.isEmpty()) null else Slot.Live(zone, key),
            )
            key.isNotEmpty() -> Slot.Act(zone, key, label, g, o.optStr("art"))
            else -> null
        }
    }

    /**
     * Top-level items say their direction (`at`, 0 = up, clockwise), so directions never move. Inside
     * a folder the first item is straight on, like Now's groups, then clear turns away.
     */
    private fun folder(zone: Zone, name: String, glyph: String, items: JSONArray, from: Int?, depth: Int, live: Slot.Live? = null): Slot.Folder {
        val f = Slot.Folder(name, glyph = glyph.ifEmpty { null }, live = live)
        for (k in 0 until minOf(items.length(), Slot.SLOTS)) {
            val o = items.optJSONObject(k) ?: continue
            val at = if (from == null) o.optInt("at", k) else Doing.actSlot(from, k)
            if (at !in 0 until Slot.SLOTS) continue
            f.slots[at] = item(zone, o, at, depth)
        }
        return f
    }

    private fun JSONObject.optStr(k: String): String? = if (has(k) && !isNull(k)) optString(k).ifEmpty { null } else null

    // ---------------------------------------------------------------- the ring of everything

    /** Where each zone sits in the "everything" ring. */
    val ALL_SLOTS = mapOf(Zone.NOW to 0, Zone.FEEL to 1, Zone.MEDIA to 2, Zone.APPS to 4, Zone.MOMMA to 6)

    /** [wheels]: your own layouts, where you've changed one. */
    fun everything(ring: Doing.Ring?, apps: Slot.Folder, sent: Map<Zone, Sent?>, wheels: Map<Zone, Slot.Folder> = emptyMap()): Slot.Folder {
        val root = Slot.Folder(Zone.ALL.title)
        fun put(z: Zone, f: Slot.Folder, glyph: String?) {
            if (f.slots.any { it != null }) root.slots[ALL_SLOTS.getValue(z)] = Slot.Folder(z.title, f.slots, null, glyph)
        }
        ring?.let {
            put(Zone.NOW, Doing.menu(it, apps, wheel = wheels[Zone.NOW]), it.on?.let { on -> on.emoji.ifBlank { on.name.take(1) } } ?: Doing.GLYPH_NOTHING)
            put(Zone.FEEL, Doing.feelMenu(day = true), Doing.faceGlyph(it.mood?.face ?: 4))
        }
        put(Zone.APPS, apps, null)
        sent.forEach { (z, s) -> if (s != null && z in ALL_SLOTS) put(z, wheels[z] ?: s.ring, s.state.glyph.ifBlank { z.title.take(1) }) }
        return root
    }

    // ---------------------------------------------------------------- which zones, in what order

    /** As shown on a tall widget (two columns): the ones used by thumb at the bottom. */
    val DEFAULT_ORDER = listOf(Zone.NOW, Zone.FEEL, Zone.MOMMA, Zone.MEDIA, Zone.APPS, Zone.ALL)
    /** On widgets too small for all six, the ones that stay. */
    private val KEEP = listOf(Zone.NOW, Zone.APPS, Zone.MOMMA, Zone.MEDIA, Zone.FEEL, Zone.ALL)

    fun parseOrder(s: String?): List<Zone> {
        val got = s.orEmpty().split(',').mapNotNull { Zone.of(it) }.distinct()
        return got + DEFAULT_ORDER.filter { it !in got }
    }

    /** The zones for [cells] places, in [order]. A single place is the ring of everything. */
    fun shown(order: List<Zone>, cells: Int): List<Zone> {
        if (cells <= 1) return listOf(Zone.ALL)
        val keep = KEEP.take(cells).toSet()
        return order.filter { it in keep }
    }
}

/** The touch spot in five zones, four corners and the middle: where the finger lands picks the ring. */
object Quad {
    /** The middle circle's radius, as a part of the spot's size. */
    const val CENTRE = 0.22f

    /** Top left, top right, bottom left, bottom right. */
    val ZONES = listOf(Zone.MEDIA, Zone.FEEL, Zone.MOMMA, Zone.NOW)

    /** The zone at ([x], [y]) in a spot [size] wide and tall. */
    fun at(x: Float, y: Float, size: Float): Zone =
        if (kotlin.math.hypot(x - size / 2, y - size / 2) <= size * CENTRE) Zone.APPS
        else ZONES[(if (y >= size / 2) 2 else 0) + (if (x >= size / 2) 1 else 0)]
}

/** Media's three tiles, in an arc round the middle circle: music at 9 o'clock, podcast at half past ten, audiobook at 12. */
object MediaArc {
    /** One tile's side, as a part of the zones' size. */
    const val SIDE = 0.225f
    private const val EDGE = 0.008f
    private const val NEAR = 0.49f - SIDE
    private val AT = mapOf("MUSIC" to (EDGE to NEAR), "PODCASTS" to (0.03f to 0.03f), "BOOKS" to (NEAR to EDGE))

    /** The left and top of [type]'s tile, as parts of the zones' size; null when it isn't one. */
    fun at(type: String): Pair<Float, Float>? = AT[type]
}

/** Where the zones are on screen (pixels): equal cells, left to right, top to bottom. */
data class ZoneGrid(val left: Int, val top: Int, val cellW: Int, val cellH: Int, val cols: Int, val rows: Int, val zones: List<Zone>) {
    val width get() = cellW * cols
    val height get() = cellH * rows

    fun index(x: Float, y: Float): Int? {
        if (x < left || y < top || x >= left + width || y >= top + height) return null
        val i = ((y - top) / cellH).toInt() * cols + ((x - left) / cellW).toInt()
        return i.takeIf { it < zones.size }
    }

    fun centre(i: Int): Pair<Float, Float> =
        (left + (i % cols + 0.5f) * cellW) to (top + (i / cols + 0.5f) * cellH)

    fun encode() = listOf(left, top, cellW, cellH, cols, rows).joinToString(",") + "|" + zones.joinToString(",") { it.id }

    /** The same place, give or take [slop] pixels. */
    fun near(o: ZoneGrid?, slop: Int): Boolean = o != null && cols == o.cols && rows == o.rows && zones == o.zones &&
        listOf(left - o.left, top - o.top, cellW - o.cellW, cellH - o.cellH).all { kotlin.math.abs(it) <= slop }

    companion object {
        fun decode(s: String?): ZoneGrid? = runCatching {
            val (n, z) = s!!.split('|')
            val v = n.split(',').map { it.toInt() }
            ZoneGrid(v[0], v[1], v[2], v[3], v[4], v[5], z.split(',').mapNotNull { Zone.of(it) })
                .takeIf { it.cellW > 0 && it.cellH > 0 && it.cols > 0 && it.rows > 0 }
        }.getOrNull()

        /** The whole grid from one tapped cell's place on screen; null when that can't be right. */
        fun from(l: Int, t: Int, r: Int, b: Int, cell: Int, cols: Int, rows: Int, zones: List<Zone>, screenW: Int, screenH: Int, slop: Int): ZoneGrid? {
            val w = r - l
            val h = b - t
            if (cols < 1 || rows < 1 || cell !in 0 until cols * rows || w < slop || h < slop) return null
            val g = ZoneGrid(l - (cell % cols) * w, t - (cell / cols) * h, w, h, cols, rows, zones)
            val fits = g.left >= -slop && g.top >= -slop && g.left + g.width <= screenW + slop && g.top + g.height <= screenH + slop
            return g.takeIf { fits }
        }
    }
}

/**
 * When Flick may take touches over the zones directly, so a swipe needs no tap first.
 *
 * Android never tells an app which home-screen page is showing, or that the app drawer is open, and
 * the touch layer must not lie over either. But neither can be reached without first touching
 * somewhere outside the zones. So: a tap on the widget itself proves it's showing (listen); any touch
 * outside may lead away from it (stop). When stopped, the widget's own taps work as always: tap, then
 * flick, and that tap starts the listening again. Opening an app with one tap and coming back lands on
 * the same page, so that resumes by itself.
 */
class ZoneArm(
    /** One touch, then an app within this long: that touch opened the app. */
    private val openMs: Long = 4000L,
) {
    var armed = false
        private set
    private var home = false
    private var resume = false
    private var touchAt: Long? = null

    fun widgetTapped() {
        armed = true
        touchAt = null
    }

    /** A touch on the home screen outside the zones. */
    fun outside(t: Long) {
        if (!home) return
        touchAt = if (armed) t else null
        armed = false
    }

    /** The home screen came to the front, or something else did (or the phone was locked). */
    fun home(on: Boolean, t: Long) {
        if (on == home) return
        home = on
        if (on) {
            if (resume) armed = true
        } else {
            resume = armed || touchAt?.let { t - it <= openMs } == true
            armed = false
        }
        touchAt = null
    }
}
