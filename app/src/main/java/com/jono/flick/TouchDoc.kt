package com.jono.flick

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * The first-touch widget as a Remote Compose document (see [SwipeDoc] for the format): the five zones as
 * one picture; a finger on one brings up that zone's ring under it. From there it looks and works like
 * flicking from the middle of an open ring ([FlickView]): the ring fades behind the finger's trail, and a
 * bubble by the finger shows what letting go picks. A sharp turn goes into the folder pointed at, as many
 * times as there are folders ([Recognizer]); holding still on one opens its ring there. Lifting sends the
 * folder and the direction. Pure Kotlin.
 *
 * It has no loops or memory of the stroke, only numbers it can carry from one frame to the next. So
 * instead of looking back along the trail, a point is dragged behind the finger on a short leash: the
 * way from it to the finger is where the finger is heading now.
 */
object TouchDoc {
    /** The zones as the document counts them (its first nodes): the four corners, then the middle. */
    val ZONES = Quad.ZONES + Zone.APPS

    /** Not a swipe: a tap, or not far enough since the last turn. Else 0..7, a [Slot] direction. */
    const val TAP = 8

    /** The host action: a finger lifted. */
    const val PICKED = 9

    // The ring's sizes (dp), as FlickView has them.
    private const val REACH = 96f
    const val BUBBLE = 28f
    const val ICON = 40f
    const val HUB = 30f
    const val WORDS = 12f
    /** From a bubble's middle down to its name's. */
    const val LABEL = 13f
    /** One item's picture: its bubble with its name under it, and how far down the bubble's middle is. */
    const val TILE_W = 108f
    const val TILE_H = 82f
    const val TILE_MID = 30f
    /** Room the ring needs to each side. */
    private const val AROUND = 142f

    /** The first tiles: an empty spot in the ring, one by the finger, and nothing. The items' come after. */
    const val DOT = 0
    const val NONE = 1
    const val BLANK = 2
    const val ITEMS = 3

    /** Pixels per dp for the ring: smaller than [d] where it wouldn't fit. */
    fun scale(w: Int, h: Int, d: Float): Float = minOf(d, minOf(w, h) / (2 * AROUND))

    /** A picture, already PNG. */
    class Png(val w: Int, val h: Int, val bytes: ByteArray)

    /** Every item's picture, in rows of [cols], each [w] by [h]; [DOT], [NONE] and [BLANK] first. */
    class Tiles(val png: Png, val cols: Int, val w: Int, val h: Int)

    /**
     * One ring. [tiles]: its items'. [picks]: what letting go in each direction picks (straight on through folders).
     * [names]: that in words, then the ring's own name; [widths]: how wide they are, in pixels. [into]: where turns lead.
     */
    class Node(val zone: Zone, val path: List<Int>, val tiles: List<Int>, val picks: List<Int>, val names: List<String>, val widths: List<Float>, val into: List<Int>)

    /** [lit]: over a pressed button. */
    class Colors(val surface: Int, val ink: Int, val accent: Int, val highlight: Int, val lit: Int)

    /** [hold]: so many seconds still on a folder open it. [ticks]: a tick for each item pointed at. */
    class Feel(val hold: Float = 0.3f, val ticks: Boolean = true)

    /** The strip on top of the zones (its bars, one above the other), all the widget's width. [height]: the room it takes, in pixels, with the gap under it. */
    class Bar(val height: Int, val png: Png)

    /**
     * A button: tapping it (a finger that comes down in it and lifts without swiping) sends [id] instead of the
     * zone's tap. Its edges are parts, 0 to 1, of the strip ([bar]) or of the zones' square. On the square a finger
     * still brings up the zone's ring, so a swipe that starts on a button works as anywhere; the strip has no ring.
     * [gap]: how much of its lower end is only the gap under it, as a part too: it's still the button, but isn't lit.
     */
    class Tap(val id: String, val bar: Boolean, val l: Float, val t: Float, val r: Float, val b: Float, val gap: Float = 0f)

    /** No more than this many: the habits, the garden and the media tiles. */
    const val MOST_TAPS = 24
    private const val TAPPED_KEY = "tap"
    /** The [Tap] that sent [key]. */
    fun parseTap(key: String?): String? =
        key?.split(':')?.takeIf { it.size == 3 && it[0] == TAPPED_KEY && it[1].isNotEmpty() && it[2] == "$TAP" }?.get(1)

    /** After the direction, when a ring was held open: a folder lifted on is shown then, not gone through. */
    private const val HELD_OPEN = "o"
    /** What the document sends, like "apps:6.0:2", and back. */
    class Picked(val zone: Zone, val path: List<Int>, val pick: Int, val open: Boolean = false)
    fun key(zone: Zone, path: List<Int>, pick: Int) = prefix(zone, path) + pick
    private fun prefix(zone: Zone, path: List<Int>) = "${zone.id}:${path.joinToString(".")}:"
    fun parse(key: String?): Picked? {
        val p = key?.split(':')?.takeIf { it.size == 3 } ?: return null
        val zone = Zone.of(p[0])?.takeIf { it in ZONES } ?: return null
        val path = if (p[1].isEmpty()) emptyList() else p[1].split('.').map { s -> s.toIntOrNull()?.takeIf { it in 0 until Slot.SLOTS } ?: return null }
        val open = p[2].endsWith(HELD_OPEN)
        return Picked(zone, path, p[2].removeSuffix(HELD_OPEN).toIntOrNull()?.takeIf { it in 0..TAP } ?: return null, open)
    }

    // How a stroke is read (dp). Tried against Recognizer's own reading of thousands of made-up strokes.
    /** From the last corner, to point at something. */
    private const val POINT = 24f
    /** A segment this long can end in a turn. */
    private const val SEGMENT = 30f
    /** Past the corner before it counts as one, so a hook at the end of a flick isn't. */
    private const val AFTER = 20f
    private const val LEASH = 12f
    /** Not moving more than this, once pointing at a folder, opens it in a while ([Feel.hold]). */
    private const val STILL = 9f

    /** The trail: this many points, a new one every [STEP]. */
    private const val TRAIL = 64
    private const val STEP = 8f
    /** So many corners get a dot and a name; past that the last one moves. */
    private const val CORNERS = 5
    private val STRAIGHT = cos(Math.toRadians(25.0)).toFloat()
    private val TURNED = cos(Math.toRadians(55.0)).toFloat()

    // Variables.
    private const val TOUCH_X = 13
    private const val TOUCH_Y = 14
    private var last = 99
    private fun id() = ++last
    private val START_X = id(); private val START_Y = id()
    private val AT_X = id(); private val AT_Y = id()
    private val W = id(); private val H = id()
    private val SIDE = id()
    private val LEFT = id(); private val TOP = id(); private val RIGHT = id(); private val BOTTOM = id()
    private val OUT_X = id(); private val OUT_Y = id(); private val CORNER = id(); private val ZONE = id()
    /** Carried over frames: the last corner, the end of the leash, the newest point still in line, the ring we're in. */
    private val FROM_X = id(); private val FROM_Y = id()
    private val TAIL_X = id(); private val TAIL_Y = id()
    private val LINE_X = id(); private val LINE_Y = id()
    private val NODE = id()
    private val ACTIVE = id()
    private val PULL = id(); private val KEEP = id()
    private val VX = id(); private val VY = id(); private val VL = id()
    // Every value has a variable of its own: a frame only works out again what depends on something that changed.
    private val TX = id(); private val TY = id(); private val TAUT = id()
    private val DX = id(); private val DY = id(); private val DL = id()
    private val CORNER_X = id(); private val CORNER_Y = id(); private val NOW_X = id(); private val NOW_Y = id()
    private val MX = id(); private val MY = id(); private val GX = id(); private val GY = id()
    private val SAID = id()
    private val INLINE = id()
    private val SX = id(); private val SY = id(); private val SL = id()
    private val BEFORE = id(); private val INTO = id(); private val PAST = id(); private val TURN = id()
    private val PICK = id(); private val DIGIT = id()
    private val PREFIX = id(); private val SUFFIX = id(); private val KEY = id(); private val NAME = id()
    /** The ring shown: which, where, how strongly; the item it lights and where. */
    private val OPEN = id(); private val RING = id(); private val CX = id(); private val CY = id(); private val FADE = id()
    private val HOVER = id(); private val HX = id(); private val HY = id(); private val LIT = id()
    /** Holding still: where, how often it moved on, the same some time later, whether that opens a folder and which. */
    private val STILL_X = id(); private val STILL_Y = id(); private val MOVED = id(); private val MOVES = id(); private val LATE = id()
    private val HELD = id(); private val HELD_IN = id()
    private val GO = id(); private val DEPTH = id()
    private val WAS = id(); private val TICK = id(); private val TOCK = id()
    /** The trail's newest point and count. */
    private val STEP_X = id(); private val STEP_Y = id(); private val STEPPED = id(); private val COUNT = id()
    /** The bubble by the finger, its part of the picture, and its words. */
    private val BX = id(); private val BY = id(); private val SHORT = id()
    private val BL = id(); private val BT = id(); private val BR = id(); private val BB = id(); private val TILE = id()
    private val UL = id(); private val UT = id(); private val UR = id(); private val UB = id()
    private val WIDE = id(); private val WL = id(); private val WM = id(); private val WX = id(); private val WR = id(); private val WT = id(); private val WY = id(); private val WB = id()
    /** The ring's own name in its middle. */
    private val BUBBLED = id(); private val BEAT = id()
    /** Whether no ring is held open, and whether the one shown is a zone's own. */
    private val SHUT = id(); private val TOP_RING = id()
    private val HUB_NAME = id(); private val HUB_AT = id(); private val HUB_WIDE = id()
    private val FOLLOW = id()
    private val YES = id(); private val NO = id()
    /** Strokes begun, the last one the picture has caught up with, and whether that's behind. */
    private val BEGUN = id(); private val SEEN = id(); private val NEXT = id(); private val FRESH = id()
    /** Where the finger came down, as parts of the strip and of the zones' square. */
    private val BAR_X = id(); private val BAR_Y = id(); private val BOX_X = id(); private val BOX_Y = id()
    /** Which button that is (0: none), whether it's being tapped, whether the ring shows. */
    private val HIT = id(); private val TAPPED = id(); private val SHOWN = id()
    private val ROW = id(); private val BAR_TOP = id()
    /** The strip's lower edge; the lit button's middle and size. */
    private val PY = id(); private val PX = id(); private val PM = id(); private val PR = id()
    private val SLOT = id() // and on: nine for each of the eight
    private val CORNER_AT = SLOT + 9 * Slot.SLOTS // and on: eleven for each
    private val TRAIL_AT = CORNER_AT + 11 * CORNERS // and on: two for each point
    private val SPOKES = TRAIL_AT + 2 * TRAIL // and on: four for each
    private val NAMED = SPOKES + 4 * Slot.SLOTS // and on: one for each corner
    /** What whileMore compares with: 0, 0.5, 1.5 and on. */
    private val FLOORS = NAMED + CORNERS
    private const val PICTURE = 500
    private const val TILES = 501
    private const val STRIP = 502
    private const val PREFIXES = 510
    private const val DIGITS = 511
    private const val NAMES = 512
    private const val TEXT = 520 // and on

    /** Lists of numbers have their own range of ids. */
    private const val INTO_LIST = 0x200001
    private const val TILE_LIST = 0x200002
    private const val TAP_LIST = 0x200003
    private const val TAP_MIDDLES = 0x200004
    private const val TAP_SIZES = 0x200005
    private const val PICK_LIST = 0x200006
    private const val WIDTHS = 0x200007

    private const val ADD = 0x310001
    private const val SUB = 0x310002
    private const val MUL = 0x310003
    private const val DIV = 0x310004
    private const val MOD = 0x310005
    private const val MIN = 0x310006
    private const val MAX = 0x310007
    private const val SQRT = 0x310009
    private const val FLOOR = 0x31000E
    private const val ROUND = 0x310011
    private const val SIN = 0x310012
    private const val COS = 0x310013
    private const val ATAN2 = 0x310018
    private const val IFELSE = 0x31001A // a b c: b if c > 0, else a
    private const val ITEM = 0x310020 // list index

    private fun v(id: Int) = id or -0x800000
    private fun n(x: Float) = x.toRawBits()

    // Bits of expressions.
    private fun length(x: Int, y: Int) = intArrayOf(v(x), v(x), v(MUL), v(y), v(y), v(MUL), v(ADD), v(SQRT))
    /** Which slot ([x], [y]) points at: 0 = up, clockwise. */
    private fun slot(x: Int, y: Int) = intArrayOf(
        v(x), n(0f), v(y), v(SUB), v(ATAN2), n((PI / 4).toFloat()), v(DIV), v(ROUND), n(8f), v(ADD), n(8f), v(MOD),
    )
    /** The cosine of the angle between ([x], [y]) and where the finger is heading. */
    private fun along(x: Int, y: Int, l: Int) =
        intArrayOf(v(x), v(VX), v(MUL), v(y), v(VY), v(MUL), v(ADD), v(l), v(VL), v(MUL), v(DIV))

    /** [d]: pixels per dp. [nodes]: the [ZONES]' rings first. */
    fun build(w: Int, h: Int, d: Float, picture: Png, tiles: Tiles, nodes: List<Node>, colors: Colors, bar: Bar? = null, taps: List<Tap> = emptyList(), feel: Feel = Feel()): ByteArray {
        require(taps.size <= MOST_TAPS && taps.none { ':' in it.id || it.id.isEmpty() } && (bar != null || taps.none { it.bar }))
        val strip = (bar?.height ?: 0).toFloat()
        require(nodes.size in ZONES.size..TouchTree.MOST && ZONES.indices.all { nodes[it].zone == ZONES[it] && nodes[it].path.isEmpty() })
        require(nodes.all { it.names.size == TAP + 1 && it.widths.size == TAP + 1 && it.tiles.size == Slot.SLOTS && it.picks.size == Slot.SLOTS && it.into.size == Slot.SLOTS })
        val bytes = ByteArrayOutputStream()
        val o = DataOutputStream(bytes)
        fun op(code: Int, vararg ints: Int) { o.writeByte(code); ints.forEach(o::writeInt) }
        fun expr(id: Int, vararg f: Int) = op(81, id, f.size, *f)
        fun end() = op(214)
        val u = scale(w, h, d)
        /** Filled, for words too; then lines. */
        fun paint(color: Int, alpha: Int = color ushr 24) = op(40, 5, 4, color and 0xFFFFFF or (alpha shl 24), 1, n(WORDS * u), 8)
        fun pen(color: Int, dp: Float, round: Boolean = true) = op(40, 6, 4, color, 5, n(dp * u), 7 or ((if (round) 1 else 0) shl 16), 8 or (1 shl 16))
        fun alpha(x: Int) = op(40, 2, 12, x)
        /** What's in it is only drawn while [a] is more than [b], which is 0 or a half. */
        fun whileMore(a: Int, b: Float, draw: () -> Unit) { o.writeByte(178); o.writeByte(4); o.writeInt(v(a)); o.writeInt(v(FLOORS + ceil(b).toInt())); draw(); end() }
        fun png(id: Int, p: Png) { op(101, id, p.w, p.h, p.bytes.size); o.write(p.bytes) }
        val texts = HashMap<String, Int>()
        fun text(s: String) = texts.getOrPut(s) {
            val b = s.toByteArray()
            (TEXT + texts.size).also { op(102, it, b.size); o.write(b) }
        }
        fun texts(id: Int, all: List<String>) { val ids = all.map { text(it) }; op(146, id, ids.size, *ids.toIntArray()) }
        fun numbers(id: Int, all: List<Number>) = op(147, id, all.size, *all.map { n(it.toFloat()) }.toIntArray())

        op(0, 1, 0, 0, w, h, 0, 0)
        texts(PREFIXES, nodes.map { prefix(it.zone, it.path) } + taps.map { "$TAPPED_KEY:${it.id}:" })
        texts(DIGITS, (0..TAP).map { "$it" } + "-" + (0 until TAP).map { "$it$HELD_OPEN" } + "$TAP") // -: no finger down; then in a ring held open
        texts(NAMES, nodes.flatMap { it.names })
        numbers(INTO_LIST, nodes.flatMap { it.into })
        numbers(TILE_LIST, nodes.flatMap { it.tiles })
        numbers(PICK_LIST, nodes.flatMap { it.picks + BLANK })
        numbers(WIDTHS, nodes.flatMap { it.widths })
        png(PICTURE, picture)
        numbers(TAP_LIST, listOf(0f) + taps.map { if (it.bar) (it.l + it.r) / 2 else 0f })
        // In pixels: how far down the strip each one's middle is, and how big its light, clear of its neighbours.
        numbers(TAP_MIDDLES, listOf(0f) + taps.map { if (it.bar) (it.t + it.b - it.gap) / 2 * strip else 0f })
        numbers(TAP_SIZES, listOf(0f) + taps.map { if (it.bar) minOf((it.b - it.gap - it.t) * strip * 0.46f, (it.r - it.l) * w * 0.6f) else 0f })
        png(TILES, tiles.png)
        bar?.let { png(STRIP, it.png) }
        for (x in listOf(START_X, START_Y, FROM_X, FROM_Y, TAIL_X, TAIL_Y, LINE_X, LINE_Y, NODE, ACTIVE, BEGUN, SEEN, OPEN, STILL_X, STILL_Y, MOVES, DEPTH, WAS, STEP_X, STEP_Y, COUNT, BEAT) + (CORNER_AT until TRAIL_AT + 2 * TRAIL)) op(80, x, n(0f))

        op(200, -2) // root
        op(205, -3, -1) // canvas, filling it
        op(16, 1, n(1f))
        op(67, 1, n(1f))
        // 227 sets a variable from an expression, and only from one; expressions can't set that variable after.
        op(219); op(227, START_X, AT_X); op(227, START_Y, AT_Y); op(227, BEGUN, NEXT); op(227, ACTIVE, YES); end() // finger down
        op(220); op(216, PICKED, KEY); op(227, ACTIVE, NO); end() // finger up
        op(225); op(227, ACTIVE, NO); end() // the home screen took it: nothing picked
        op(201, -4)
        op(207, -5)

        op(150, 0, -3, W)
        op(150, 1, -3, H)
        expr(YES, n(1f))
        expr(NO, n(0f))
        expr(NEXT, v(SEEN), n(1f), v(ADD))
        expr(AT_X, v(TOUCH_X))
        expr(AT_Y, v(TOUCH_Y))
        // Nothing uses its value: it makes the player redraw while the finger moves, and keep the touch.
        op(157, FOLLOW, n(0f), n(-1e5f), n(1e5f), n(0f), 0, 1, v(TOUCH_X), 1 shl 16, 0)

        // The picture: a square in the middle, the strip right above it.
        expr(SIDE, v(W), v(H), n(strip), v(SUB), v(MIN))
        expr(LEFT, v(W), v(SIDE), v(SUB), n(2f), v(DIV))
        expr(TOP, v(H), v(SIDE), v(SUB), n(strip), v(ADD), n(2f), v(DIV))
        expr(BAR_TOP, v(TOP), n(strip), v(SUB))
        expr(RIGHT, v(LEFT), v(SIDE), v(ADD))
        expr(BOTTOM, v(TOP), v(SIDE), v(ADD))

        // Which zone the finger came down on, as Quad.at has it.
        expr(OUT_X, v(START_X), v(W), n(2f), v(DIV), v(SUB))
        expr(OUT_Y, v(START_Y), v(TOP), v(SUB), v(SIDE), n(2f), v(DIV), v(SUB))
        expr(
            CORNER,
            n(1f), n(0f), n(0f), v(OUT_X), v(SUB), v(IFELSE),
            n(2f), n(0f), n(0f), v(OUT_Y), v(SUB), v(IFELSE),
            v(ADD),
        )
        expr(ZONE, n(4f), v(CORNER), *length(OUT_X, OUT_Y), v(SIDE), n(Quad.CENTRE), v(MUL), v(SUB), v(IFELSE))
        // Which button, if any.
        expr(BAR_X, v(START_X), v(W), v(DIV))
        expr(BAR_Y, v(START_Y), v(BAR_TOP), v(SUB), n(maxOf(1f, strip)), v(DIV))
        expr(BOX_X, v(START_X), v(LEFT), v(SUB), v(SIDE), v(DIV))
        expr(BOX_Y, v(START_Y), v(TOP), v(SUB), v(SIDE), v(DIV))
        expr(HIT, n(0f))
        taps.forEachIndexed { k, t ->
            val (x, y) = if (t.bar) BAR_X to BAR_Y else BOX_X to BOX_Y
            expr(
                HIT, v(HIT), n(k + 1f),
                v(x), n(t.l), v(SUB), n(t.r), v(x), v(SUB), v(MIN), v(y), n(t.t), v(SUB), v(MIN), n(t.b), v(y), v(SUB), v(MIN),
                v(IFELSE),
            )
        }
        // A new stroke: everything starts where the finger came down.
        expr(FRESH, v(BEGUN), v(SEEN), v(SUB))
        expr(SEEN, v(BEGUN))
        for ((x, y) in listOf(FROM_X to FROM_Y, TAIL_X to TAIL_Y, LINE_X to LINE_Y, STEP_X to STEP_Y)) {
            expr(x, v(x), v(START_X), v(FRESH), v(IFELSE))
            expr(y, v(y), v(START_Y), v(FRESH), v(IFELSE))
        }
        expr(BEFORE, v(NODE), v(ZONE), v(FRESH), v(IFELSE))

        // The leash: its end follows only when it's taut.
        expr(TX, v(AT_X), v(TAIL_X), v(SUB))
        expr(TY, v(AT_Y), v(TAIL_Y), v(SUB))
        expr(PULL, *length(TX, DY))
        expr(KEEP, n(1f), n(LEASH * d), v(PULL), n(LEASH * d), v(MAX), v(DIV), v(SUB))
        expr(TAIL_X, v(TAIL_X), v(TX), v(KEEP), v(MUL), v(ADD))
        expr(TAIL_Y, v(TAIL_Y), v(TY), v(KEEP), v(MUL), v(ADD))
        expr(TAUT, v(PULL), n(LEASH * 0.98f * d), v(SUB)) // from here on: more than 0 when taut
        expr(VX, v(AT_X), v(TAIL_X), v(SUB))
        expr(VY, v(AT_Y), v(TAIL_Y), v(SUB))
        expr(VL, *length(VX, VY), n(0.01f), v(MAX))

        // Still heading away from the last corner: this is the newest point of that line.
        expr(DX, v(AT_X), v(FROM_X), v(SUB))
        expr(DY, v(AT_Y), v(FROM_Y), v(SUB))
        expr(DL, *length(DX, DY), n(0.01f), v(MAX))
        expr(INLINE, *along(DX, DY, DL), n(STRAIGHT), v(SUB), v(TAUT), v(MIN))
        expr(LINE_X, v(LINE_X), v(AT_X), v(INLINE), v(IFELSE))
        expr(LINE_Y, v(LINE_Y), v(AT_Y), v(INLINE), v(IFELSE))

        // Heading well away from that line, which pointed at a folder: into it, from the corner.
        expr(SX, v(LINE_X), v(FROM_X), v(SUB))
        expr(SY, v(LINE_Y), v(FROM_Y), v(SUB))
        expr(SL, *length(SX, SY), n(0.01f), v(MAX))
        expr(INTO, v(INTO_LIST), v(BEFORE), n(8f), v(MUL), *slot(SX, SY), v(ADD), v(ITEM))
        expr(CORNER_X, v(AT_X), v(LINE_X), v(SUB))
        expr(CORNER_Y, v(AT_Y), v(LINE_Y), v(SUB))
        expr(PAST, *length(CORNER_X, DY), n(AFTER * d), v(SUB))
        expr(
            TURN,
            n(TURNED), *along(SX, SY, SL), v(SUB), v(TAUT), v(MIN), v(PAST), v(MIN),
            v(SL), n(SEGMENT * d), v(SUB), v(MIN), v(INTO), n(0.5f), v(SUB), v(MIN),
        )
        expr(NODE, v(BEFORE), v(INTO), v(TURN), v(IFELSE))
        expr(FROM_X, v(FROM_X), v(LINE_X), v(TURN), v(IFELSE))
        expr(FROM_Y, v(FROM_Y), v(LINE_Y), v(TURN), v(IFELSE))

        // What the finger points at now.
        expr(NOW_X, v(AT_X), v(FROM_X), v(SUB))
        expr(NOW_Y, v(AT_Y), v(FROM_Y), v(SUB))
        expr(PICK, n(TAP.toFloat()), *slot(NOW_X, NOW_Y), *length(NOW_X, NOW_Y), n(POINT * d), v(SUB), v(IFELSE))
        // Holding still there: into it as well, and its ring shows from now on.
        expr(MX, v(AT_X), v(STILL_X), v(SUB))
        expr(MY, v(AT_Y), v(STILL_Y), v(SUB))
        expr(MOVED, *length(MX, MY), n(STILL * d), v(SUB), v(FRESH), v(MAX))
        expr(MOVES, v(MOVES), n(0f), n(1f), v(MOVED), v(IFELSE), v(ADD))
        expr(STILL_X, v(STILL_X), v(AT_X), v(MOVED), v(IFELSE))
        expr(STILL_Y, v(STILL_Y), v(AT_Y), v(MOVED), v(IFELSE))
        // Gets to MOVES in the hold's time, starting over each time that changes; the player redraws until it's there.
        op(81, LATE, 1 or (2 shl 16), v(MOVES), n(feel.hold), LINEAR)
        expr(HELD_IN, v(INTO_LIST), v(NODE), n(8f), v(MUL), v(PICK), n(7f), v(MIN), v(ADD), v(ITEM))
        expr(HELD, v(LATE), v(MOVES), v(SUB), n(0.1f), v(ADD), v(ACTIVE), n(0.5f), v(SUB), v(MIN), n(TAP - 0.5f), v(PICK), v(SUB), v(MIN), v(HELD_IN), n(0.5f), v(SUB), v(MIN))
        expr(NODE, v(NODE), v(HELD_IN), v(HELD), v(IFELSE))
        for ((x, y) in listOf(FROM_X to FROM_Y, LINE_X to LINE_Y)) {
            expr(x, v(x), v(AT_X), v(HELD), v(IFELSE))
            expr(y, v(y), v(AT_Y), v(HELD), v(IFELSE))
        }
        expr(PICK, v(PICK), n(TAP.toFloat()), v(HELD), v(IFELSE))
        expr(OPEN, v(OPEN), n(0f), v(FRESH), v(IFELSE), n(1f), v(HELD), v(IFELSE))
        // The corners so far.
        expr(GO, v(TURN), v(HELD), v(MAX))
        expr(DEPTH, v(DEPTH), n(0f), v(FRESH), v(IFELSE), n(0f), n(1f), v(GO), v(IFELSE), v(ADD))
        for (k in 1..CORNERS) {
            val at = CORNER_AT + 11 * (k - 1)
            val here = intArrayOf(v(GO), v(DEPTH), n(k - 0.5f), v(SUB), v(MIN), n(if (k == CORNERS) 1e6f else k + 0.5f), v(DEPTH), v(SUB), v(MIN))
            expr(at, v(at), v(FROM_X), *here, v(IFELSE))
            expr(at + 1, v(at + 1), v(FROM_Y), *here, v(IFELSE))
            expr(at + 2, v(at + 2), v(NODE), *here, v(IFELSE))
        }
        // The trail: points not reached yet sit under the finger.
        expr(GX, v(AT_X), v(STEP_X), v(SUB))
        expr(GY, v(AT_Y), v(STEP_Y), v(SUB))
        expr(STEPPED, *length(GX, GY), n(STEP * d), v(SUB))
        expr(COUNT, v(COUNT), n(0f), v(FRESH), v(IFELSE), n(0f), n(1f), v(STEPPED), v(IFELSE), v(ADD))
        expr(STEP_X, v(STEP_X), v(AT_X), v(STEPPED), v(IFELSE))
        expr(STEP_Y, v(STEP_Y), v(AT_Y), v(STEPPED), v(IFELSE))
        for (i in 0 until TRAIL) {
            val (x, y) = TRAIL_AT + 2 * i to TRAIL_AT + 2 * i + 1
            if (i == 0) { expr(x, v(START_X)); expr(y, v(START_Y)); continue }
            val open = if (i == TRAIL - 1) intArrayOf(n(1f)) else intArrayOf(n(i + 0.5f), v(COUNT), v(SUB))
            expr(x, v(x), v(AT_X), *open, v(IFELSE))
            expr(y, v(y), v(AT_Y), *open, v(IFELSE))
        }
        // Still where it came down, and never went into a folder: that's the button, if there is one.
        expr(
            TAPPED, n(0f), v(HIT),
            v(PICK), n(TAP - 0.5f), v(SUB), n(0.5f), v(NODE), v(ZONE), v(SUB), v(NODE), v(ZONE), v(SUB), v(MUL), v(SUB), v(MIN), v(IFELSE),
        )
        // The strip has no ring, and nothing for a swipe.
        if (bar == null) expr(SHOWN, v(ACTIVE)) else expr(SHOWN, v(ACTIVE), n(0f), v(TOP), v(START_Y), v(SUB), v(IFELSE))
        expr(DIGIT, n(TAP + 1f), v(PICK), v(OPEN), n(TAP + 2f), v(MUL), v(ADD), v(SHOWN), v(TAPPED), v(ACTIVE), v(MUL), v(MAX), v(IFELSE))
        expr(ROW, v(NODE), v(TAPPED), n(nodes.size - 1f), v(ADD), v(TAPPED), v(IFELSE))
        op(151, PREFIX, PREFIXES, v(ROW))
        op(151, SUFFIX, DIGITS, v(DIGIT))
        op(136, KEY, PREFIX, SUFFIX)
        expr(SAID, v(NODE), n(9f), v(MUL), v(PICK), v(ADD))
        op(151, NAME, NAMES, v(SAID))

        // A tick when it points at something else, and a stronger one going into a folder.
        expr(TOCK, n(0f), n(1f), v(PICK), v(WAS), v(SUB), v(PICK), v(WAS), v(SUB), v(MUL), n(TAP - 0.5f), v(PICK), v(SUB), v(MIN), v(SHOWN), n(0.5f), v(SUB), v(MIN), v(IFELSE))
        expr(TICK, v(TOCK), n(2f), v(GO), v(IFELSE))
        expr(WAS, v(PICK))

        // The ring: the zone's own where the finger came down (always whole), or a folder held open at its corner.
        expr(RING, v(ZONE), v(NODE), v(OPEN), v(IFELSE))
        val room = AROUND * u
        expr(CX, v(START_X), v(FROM_X), v(OPEN), v(IFELSE), n(room), v(MAX), v(W), n(room), v(SUB), v(MIN))
        expr(CY, v(START_Y), v(FROM_Y), v(OPEN), v(IFELSE), n(room), v(MAX), v(H), n(room), v(SUB), v(MIN))
        expr(FADE, n(1f), n(FAINT), n(TAP - 0.5f), v(PICK), v(SUB), v(DEPTH), n(0.5f), v(SUB), v(MAX), n(0.5f), v(OPEN), v(SUB), v(MIN), v(IFELSE))
        expr(HOVER, n(TAP.toFloat()), v(PICK), v(OPEN), n(0.5f), v(DEPTH), v(SUB), v(MAX), v(IFELSE))
        val turn = intArrayOf(v(HOVER), n((PI / 4).toFloat()), v(MUL))
        expr(HX, v(CX), n(REACH * u), *turn, v(SIN), v(MUL), v(ADD))
        expr(HY, v(CY), n(REACH * u), *turn, v(COS), v(MUL), v(SUB))
        expr(LIT, v(TILE_LIST), v(RING), n(8f), v(MUL), v(HOVER), n(7f), v(MIN), v(ADD), v(ITEM), n(ITEMS - 0.5f), v(SUB), n(TAP - 0.5f), v(HOVER), v(SUB), v(MIN))
        expr(HUB_AT, v(RING), n(9f), v(MUL), n(TAP.toFloat()), v(ADD))
        op(151, HUB_NAME, NAMES, v(HUB_AT))
        expr(HUB_WIDE, v(WIDTHS), v(HUB_AT), v(ITEM))

        // The bubble above the finger; near the top it slides aside, towards the side with more room.
        val r = BUBBLE * u
        val near = r + 4 * u
        expr(BY, v(AT_Y), n(ABOVE * u), v(SUB), n(near), v(MAX))
        expr(SHORT, v(BY), v(AT_Y), v(SUB), n(ABOVE * u), v(ADD), n(1.5f), v(MUL), n(ASIDE * u), v(MIN))
        expr(BX, v(AT_X), v(SHORT), n(-1f), n(1f), v(W), n(2f), v(DIV), v(START_X), v(SUB), v(IFELSE), v(MUL), v(ADD), n(near), v(MAX), v(W), n(near), v(SUB), v(MIN))
        val half = TILE_MID * u
        expr(BL, v(BX), n(half), v(SUB)); expr(BR, v(BX), n(half), v(ADD))
        expr(BT, v(BY), n(half), v(SUB)); expr(BB, v(BY), n(half), v(ADD))
        val per = tiles.w / TILE_W // the tiles' own pixels per dp
        expr(TILE, v(PICK_LIST), v(NODE), n(9f), v(MUL), v(PICK), v(ADD), v(ITEM))
        expr(UL, v(TILE), n(tiles.cols.toFloat()), v(MOD), n(tiles.w.toFloat()), v(MUL), n((TILE_W / 2 - TILE_MID) * per), v(ADD))
        expr(UT, v(TILE), n(tiles.cols.toFloat()), v(DIV), v(FLOOR), n(tiles.h.toFloat()), v(MUL))
        expr(UR, v(UL), n(2 * TILE_MID * per), v(ADD))
        expr(UB, v(UT), n(2 * TILE_MID * per), v(ADD))
        val tall = (WORDS + 6) * u
        val pad = 6 * u
        expr(WIDE, v(WIDTHS), v(SAID), v(ITEM))
        expr(WM, v(WIDE), n(2f), v(DIV), n(pad + 2 * u), v(ADD))
        expr(WX, v(BX), v(WM), v(MAX), v(W), v(WM), v(SUB), v(MIN))
        expr(WL, v(WX), v(WIDE), n(2f), v(DIV), v(SUB), n(pad), v(SUB))
        expr(WR, v(WX), v(WIDE), n(2f), v(DIV), v(ADD), n(pad), v(ADD))
        expr(WY, v(BY), n(r + 14 * u), v(ADD))
        expr(WT, v(WY), n(tall / 2), v(SUB)); expr(WB, v(WY), n(tall / 2), v(ADD))
        for (k in 1..CORNERS) {
            val at = CORNER_AT + 11 * (k - 1)
            expr(at + 3, v(at + 2), n(9f), v(MUL), n(TAP.toFloat()), v(ADD))
            op(151, at + 4, NAMES, v(at + 3))
            expr(at + 10, v(WIDTHS), v(at + 3), v(ITEM), n(2f), v(DIV), n(pad), v(ADD))
            expr(at + 6, v(at), v(at + 10), v(SUB))
            expr(at + 5, v(at), v(at + 10), v(ADD))
            expr(at + 7, v(at + 1), n(22 * u), v(SUB))
            expr(at + 8, v(at + 7), n(tall / 2), v(SUB))
            expr(at + 9, v(at + 7), n(tall / 2), v(ADD))
        }

        if (bar != null) {
            expr(PY, v(BAR_TOP), n(bar.png.h.toFloat()), v(ADD))
            expr(PX, n(AWAY), v(TAP_LIST), v(HIT), v(ITEM), v(W), v(MUL), v(TAPPED), v(ACTIVE), v(MUL), v(TOP), v(START_Y), v(SUB), v(MIN), v(IFELSE))
            expr(PM, v(BAR_TOP), v(TAP_MIDDLES), v(HIT), v(ITEM), v(ADD))
            expr(PR, v(TAP_SIZES), v(HIT), v(ITEM))
        }
        paint(colors.ink)
        op(149, PICTURE, n(0f), n(0f), n(picture.w.toFloat()), n(picture.h.toFloat()), v(LEFT), v(TOP), v(RIGHT), v(BOTTOM), 6, n(1f), 0)
        if (bar != null) {
            val high = bar.png.h.toFloat()
            op(149, STRIP, n(0f), n(0f), n(bar.png.w.toFloat()), n(high), n(0f), v(BAR_TOP), v(W), v(PY), 6, n(1f), 0)
            // A finger on one of its buttons lights it.
            paint(colors.lit)
            op(46, v(PX), v(PM), v(PR))
        }
        // Android 16 only looks at what's in a whileMore again when its own numbers change, so these do in every frame.
        expr(BEAT, n(1f), v(BEAT), v(SUB))
        for (k in 0..CORNERS) expr(FLOORS + k, n(if (k == 0) 0f else k - 0.5f), v(BEAT), n(0.001f), v(MUL), v(ADD))
        expr(SHUT, n(1f), v(OPEN), v(SUB))
        expr(TOP_RING, n(0f), n(1f), n(0.5f), v(HUB_WIDE), v(SUB), v(IFELSE))
        for (k in 1..CORNERS) {
            // Its name, unless that's in the middle of the ring held open there.
            expr(NAMED + k - 1, v(DEPTH), n(k - 0.5f), v(SUB), v(DEPTH), n(k + 0.5f), v(SUB), v(SHUT), n(0.5f), v(SUB), v(MAX), v(MIN))
        }
        expr(BUBBLED, n(0.5f), v(OPEN), v(SUB), n(TAP - 0.5f), v(PICK), v(SUB), v(MIN))
        for (k in 0 until Slot.SLOTS) {
            val a = (k + 0.5) * PI / 4
            listOf(6f, REACH + BUBBLE * 1.2f).forEachIndexed { i, out ->
                expr(SPOKES + 4 * k + 2 * i, v(CX), n(out * sin(a).toFloat() * u), v(ADD))
                expr(SPOKES + 4 * k + 2 * i + 1, v(CY), n(-out * cos(a).toFloat() * u), v(ADD))
            }
        }
        if (feel.ticks) {
            whileMore(TICK, 0.5f) { op(177, CLOCK_TICK) }
            whileMore(TICK, 1.5f) { op(177, CONFIRM) }
        }
        val tw = tiles.w.toFloat()
        val th = tiles.h.toFloat()
        for (i in 0 until Slot.SLOTS) {
            val (t, l, top) = List(3) { SLOT + 9 * i + it }
            val (right, b, x) = List(3) { SLOT + 9 * i + 3 + it }
            val (y, x2, y2) = List(3) { SLOT + 9 * i + 6 + it }
            val a = i * PI / 4
            expr(t, v(TILE_LIST), v(RING), n(8f), v(MUL), n(i.toFloat()), v(ADD), v(ITEM))
            expr(l, v(t), n(tiles.cols.toFloat()), v(MOD), n(tw), v(MUL))
            expr(top, v(t), n(tiles.cols.toFloat()), v(DIV), v(FLOOR), n(th), v(MUL))
            expr(right, v(l), n(tw), v(ADD))
            expr(b, v(top), n(th), v(ADD))
            expr(x, v(CX), n((REACH * sin(a).toFloat() - TILE_W / 2) * u), v(ADD))
            expr(y, v(CY), n((-REACH * cos(a).toFloat() - TILE_MID) * u), v(ADD))
            expr(x2, v(x), n(TILE_W * u), v(ADD))
            expr(y2, v(y), n(TILE_H * u), v(ADD))
        }
        fun ring() {
            whileMore(TOP_RING, 0.5f) {
                pen(0xFFFFFF or (30 shl 24), 1f)
                for (k in 0 until Slot.SLOTS) op(47, *IntArray(4) { v(SPOKES + 4 * k + it) })
            }
            whileMore(LIT, 0f) {
                paint(colors.accent)
                alpha(v(FADE))
                op(46, v(HX), v(HY), n((BUBBLE * 1.18f + 1.25f) * u))
                paint(colors.highlight)
                alpha(v(FADE))
                op(46, v(HX), v(HY), n((BUBBLE * 1.18f - 1.25f) * u))
            }
            whileMore(HUB_WIDE, 0f) {
                paint(colors.surface)
                op(46, v(CX), v(CY), n(HUB * u))
                paint(colors.ink)
                op(133, HUB_NAME, v(CX), v(CY), n(0f), n(0f), 0)
            }
            paint(colors.ink)
            alpha(v(FADE))
            for (i in 0 until Slot.SLOTS) op(149, TILES, *IntArray(4) { v(SLOT + 9 * i + 1 + it) }, *IntArray(4) { v(SLOT + 9 * i + 5 + it) }, 6, n(1f), 0)
        }
        /** Where the finger has been, and the folders it went into. See-through lines have flat ends, as those overlap. */
        fun trail(strong: Boolean) {
            pen(if (strong) colors.accent else colors.accent and 0xFFFFFF or (120 shl 24), 5f, round = strong)
            for (i in 0 until TRAIL - 1) op(47, *IntArray(4) { v(TRAIL_AT + 2 * i + it) })
            for (k in 1..CORNERS) {
                val at = CORNER_AT + 11 * (k - 1)
                whileMore(DEPTH, k - 0.5f) {
                    paint(colors.accent)
                    op(46, v(at), v(at + 1), n(6 * u))
                }
                whileMore(NAMED + k - 1, 0f) {
                    paint(colors.surface, CHIP)
                    op(51, v(at + 6), v(at + 8), v(at + 5), v(at + 9), n(tall / 2), n(tall / 2))
                    paint(colors.ink)
                    op(133, at + 4, v(at), v(at + 7), n(0f), n(0f), 0)
                }
            }
        }
        whileMore(SHOWN, 0.5f) {
            paint(0, DIM)
            op(51, n(0f), n(0f), v(W), v(H), n(ROUNDED * d), n(ROUNDED * d))
            // A ring held open is over the trail; else it's faint behind it, once the finger is on its way.
            whileMore(OPEN, 0.5f) { trail(false) }
            ring()
            whileMore(SHUT, 0.5f) { trail(true) }
            // What letting go picks; in an open ring that's lit instead.
            whileMore(BUBBLED, 0f) {
                op(149, TILES, v(UL), v(UT), v(UR), v(UB), v(BL), v(BT), v(BR), v(BB), 6, n(1f), 0)
                whileMore(WIDE, 0f) {
                    paint(colors.surface, CHIP)
                    op(51, v(WL), v(WT), v(WR), v(WB), n(tall / 2), n(tall / 2))
                    paint(colors.ink)
                    op(133, NAME, v(WX), v(WY), n(0f), n(0f), 0)
                }
            }
        }
        repeat(4) { end() } // canvas content, content, canvas, root
        return bytes.toByteArray()
    }

    private const val AWAY = -20000f
    /** The ring behind a stroke. */
    private const val FAINT = 90 / 255f
    /** The zones behind the ring, and words' backing: how strong (of 255). */
    private const val DIM = 228
    private const val CHIP = 225
    /** The widget's corners. */
    private const val ROUNDED = 28f
    /** How far above the finger its bubble is, and how far aside at the top. */
    private const val ABOVE = 64f
    private const val ASIDE = 76f
    // The player's numbers for these.
    private const val CONFIRM = 12
    private const val CLOCK_TICK = 4
    private const val LINEAR = 4
}
