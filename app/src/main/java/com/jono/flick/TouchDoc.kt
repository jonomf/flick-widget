package com.jono.flick

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The first-touch widget as a Remote Compose document (see [SwipeDoc] for the format): the five zones as
 * one picture; a finger on one brings up that zone's ring under it. A sharp turn goes into the folder
 * pointed at, as many times as there are folders, like the touch spot ([Recognizer]); lifting sends the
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

    /** The ring's width, as a part of the widget's shorter side. */
    const val RING = 0.70f

    /** As parts of the ring's width: how far out its items sit, and one item's picture with its name. */
    const val REACH = 0.345f
    const val TILE_W = 0.25f
    const val TILE_H = 0.245f
    /** How far down its picture the item's middle is. */
    const val TILE_MID = 0.106f

    /** The words in the ring's middle. */
    const val WORDS_DP = 16f

    /** A picture, already PNG. */
    class Png(val w: Int, val h: Int, val bytes: ByteArray)

    /** Every item's picture, in rows of [cols], each [w] by [h]. The first is an empty spot's. */
    class Tiles(val png: Png, val cols: Int, val w: Int, val h: Int)

    /** One ring: its items' tiles, what the middle says for each direction (then for none), where turns lead. */
    class Node(val zone: Zone, val path: List<Int>, val tiles: List<Int>, val names: List<String>, val into: List<Int>)

    class Colors(val panel: Int, val ink: Int, val accent: Int)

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

    /** What the document sends, like "apps:6.0:2", and back. */
    class Picked(val zone: Zone, val path: List<Int>, val pick: Int)
    fun key(zone: Zone, path: List<Int>, pick: Int) = prefix(zone, path) + pick
    private fun prefix(zone: Zone, path: List<Int>) = "${zone.id}:${path.joinToString(".")}:"
    fun parse(key: String?): Picked? {
        val p = key?.split(':')?.takeIf { it.size == 3 } ?: return null
        val zone = Zone.of(p[0])?.takeIf { it in ZONES } ?: return null
        val path = if (p[1].isEmpty()) emptyList() else p[1].split('.').map { s -> s.toIntOrNull()?.takeIf { it in 0 until Slot.SLOTS } ?: return null }
        return Picked(zone, path, p[2].toIntOrNull()?.takeIf { it in 0..TAP } ?: return null)
    }

    // How a stroke is read (dp). Tried against Recognizer's own reading of thousands of made-up strokes.
    /** From the last corner, to point at something. */
    private const val POINT = 24f
    /** A segment this long can end in a turn. */
    private const val SEGMENT = 30f
    /** Past the corner before it counts as one, so a hook at the end of a flick isn't. */
    private const val AFTER = 20f
    private const val LEASH = 12f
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
    private val DX = id(); private val DY = id(); private val DL = id()
    private val INLINE = id()
    private val SX = id(); private val SY = id(); private val SL = id()
    private val BEFORE = id(); private val INTO = id(); private val PAST = id(); private val TURN = id()
    private val PICK = id(); private val DIGIT = id()
    private val PREFIX = id(); private val SUFFIX = id(); private val KEY = id(); private val NAME = id()
    private val R = id(); private val CX = id(); private val CY = id()
    private val HX = id(); private val HY = id(); private val HR = id()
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
    private const val PICTURE = 300
    private const val TILES = 301
    private const val STRIP = 302
    private const val PREFIXES = 310
    private const val DIGITS = 311
    private const val NAMES = 312
    private const val TEXT = 320 // and on

    /** Lists of numbers have their own range of ids. */
    private const val INTO_LIST = 0x200001
    private const val TILE_LIST = 0x200002
    private const val TAP_LIST = 0x200003
    private const val TAP_MIDDLES = 0x200004
    private const val TAP_SIZES = 0x200005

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
    fun build(w: Int, h: Int, d: Float, picture: Png, tiles: Tiles, nodes: List<Node>, colors: Colors, bar: Bar? = null, taps: List<Tap> = emptyList()): ByteArray {
        require(taps.size <= MOST_TAPS && taps.none { ':' in it.id || it.id.isEmpty() } && (bar != null || taps.none { it.bar }))
        val strip = (bar?.height ?: 0).toFloat()
        require(nodes.size in ZONES.size..TouchTree.MOST && ZONES.indices.all { nodes[it].zone == ZONES[it] && nodes[it].path.isEmpty() })
        require(nodes.all { it.names.size == TAP + 1 && it.tiles.size == Slot.SLOTS && it.into.size == Slot.SLOTS })
        val bytes = ByteArrayOutputStream()
        val o = DataOutputStream(bytes)
        fun op(code: Int, vararg ints: Int) { o.writeByte(code); ints.forEach(o::writeInt) }
        fun expr(id: Int, vararg f: Int) = op(81, id, f.size, *f)
        fun end() = op(214)
        fun paint(color: Int, size: Float) = op(40, 4, 4, color, 1, n(size))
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
        texts(DIGITS, (0..TAP).map { "$it" } + "-") // the last: no finger down
        texts(NAMES, nodes.flatMap { it.names })
        numbers(INTO_LIST, nodes.flatMap { it.into })
        numbers(TILE_LIST, nodes.flatMap { it.tiles })
        png(PICTURE, picture)
        numbers(TAP_LIST, listOf(0f) + taps.map { if (it.bar) (it.l + it.r) / 2 else 0f })
        // In pixels: how far down the strip each one's middle is, and how big its light, clear of its neighbours.
        numbers(TAP_MIDDLES, listOf(0f) + taps.map { if (it.bar) (it.t + it.b - it.gap) / 2 * strip else 0f })
        numbers(TAP_SIZES, listOf(0f) + taps.map { if (it.bar) minOf((it.b - it.gap - it.t) * strip * 0.46f, (it.r - it.l) * w * 0.6f) else 0f })
        png(TILES, tiles.png)
        bar?.let { png(STRIP, it.png) }
        for (x in listOf(START_X, START_Y, FROM_X, FROM_Y, TAIL_X, TAIL_Y, LINE_X, LINE_Y, NODE, ACTIVE, BEGUN, SEEN)) op(80, x, n(0f))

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
        for ((x, y) in listOf(FROM_X to FROM_Y, TAIL_X to TAIL_Y, LINE_X to LINE_Y)) {
            expr(x, v(x), v(START_X), v(FRESH), v(IFELSE))
            expr(y, v(y), v(START_Y), v(FRESH), v(IFELSE))
        }
        expr(BEFORE, v(NODE), v(ZONE), v(FRESH), v(IFELSE))

        // The leash: its end follows only when it's taut.
        expr(DX, v(AT_X), v(TAIL_X), v(SUB))
        expr(DY, v(AT_Y), v(TAIL_Y), v(SUB))
        expr(PULL, *length(DX, DY))
        expr(KEEP, n(1f), n(LEASH * d), v(PULL), n(LEASH * d), v(MAX), v(DIV), v(SUB))
        expr(TAIL_X, v(TAIL_X), v(DX), v(KEEP), v(MUL), v(ADD))
        expr(TAIL_Y, v(TAIL_Y), v(DY), v(KEEP), v(MUL), v(ADD))
        expr(PULL, v(PULL), n(LEASH * 0.98f * d), v(SUB)) // from here on: more than 0 when taut
        expr(VX, v(AT_X), v(TAIL_X), v(SUB))
        expr(VY, v(AT_Y), v(TAIL_Y), v(SUB))
        expr(VL, *length(VX, VY), n(0.01f), v(MAX))

        // Still heading away from the last corner: this is the newest point of that line.
        expr(DX, v(AT_X), v(FROM_X), v(SUB))
        expr(DY, v(AT_Y), v(FROM_Y), v(SUB))
        expr(DL, *length(DX, DY), n(0.01f), v(MAX))
        expr(INLINE, *along(DX, DY, DL), n(STRAIGHT), v(SUB), v(PULL), v(MIN))
        expr(LINE_X, v(LINE_X), v(AT_X), v(INLINE), v(IFELSE))
        expr(LINE_Y, v(LINE_Y), v(AT_Y), v(INLINE), v(IFELSE))

        // Heading well away from that line, which pointed at a folder: into it, from the corner.
        expr(SX, v(LINE_X), v(FROM_X), v(SUB))
        expr(SY, v(LINE_Y), v(FROM_Y), v(SUB))
        expr(SL, *length(SX, SY), n(0.01f), v(MAX))
        expr(INTO, v(INTO_LIST), v(BEFORE), n(8f), v(MUL), *slot(SX, SY), v(ADD), v(ITEM))
        expr(DX, v(AT_X), v(LINE_X), v(SUB))
        expr(DY, v(AT_Y), v(LINE_Y), v(SUB))
        expr(PAST, *length(DX, DY), n(AFTER * d), v(SUB))
        expr(
            TURN,
            n(TURNED), *along(SX, SY, SL), v(SUB), v(PULL), v(MIN), v(PAST), v(MIN),
            v(SL), n(SEGMENT * d), v(SUB), v(MIN), v(INTO), n(0.5f), v(SUB), v(MIN),
        )
        expr(NODE, v(BEFORE), v(INTO), v(TURN), v(IFELSE))
        expr(FROM_X, v(FROM_X), v(LINE_X), v(TURN), v(IFELSE))
        expr(FROM_Y, v(FROM_Y), v(LINE_Y), v(TURN), v(IFELSE))

        // What the finger points at now.
        expr(DX, v(AT_X), v(FROM_X), v(SUB))
        expr(DY, v(AT_Y), v(FROM_Y), v(SUB))
        expr(PICK, n(TAP.toFloat()), *slot(DX, DY), *length(DX, DY), n(POINT * d), v(SUB), v(IFELSE))
        // Still where it came down, and never went into a folder: that's the button, if there is one.
        expr(
            TAPPED, n(0f), v(HIT),
            v(PICK), n(TAP - 0.5f), v(SUB), n(0.5f), v(NODE), v(ZONE), v(SUB), v(NODE), v(ZONE), v(SUB), v(MUL), v(SUB), v(MIN), v(IFELSE),
        )
        // The strip has no ring, and nothing for a swipe.
        if (bar == null) expr(SHOWN, v(ACTIVE)) else expr(SHOWN, v(ACTIVE), n(0f), v(TOP), v(START_Y), v(SUB), v(IFELSE))
        expr(DIGIT, n(TAP + 1f), v(PICK), v(SHOWN), v(TAPPED), v(ACTIVE), v(MUL), v(MAX), v(IFELSE))
        expr(ROW, v(NODE), v(TAPPED), n(nodes.size - 1f), v(ADD), v(TAPPED), v(IFELSE))
        op(151, PREFIX, PREFIXES, v(ROW))
        op(151, SUFFIX, DIGITS, v(DIGIT))
        op(136, KEY, PREFIX, SUFFIX)
        expr(INLINE, v(NODE), n(9f), v(MUL), v(PICK), v(ADD))
        op(151, NAME, NAMES, v(INLINE))

        // The ring, round the last corner but always whole; far away while there's no finger.
        expr(R, v(SIDE), n(RING / 2), v(MUL))
        expr(CX, n(AWAY), v(FROM_X), v(R), v(MAX), v(W), v(R), v(SUB), v(MIN), v(SHOWN), v(IFELSE))
        expr(CY, v(FROM_Y), v(R), v(MAX), v(H), v(R), v(SUB), v(MIN))
        val turn = intArrayOf(v(PICK), n((PI / 4).toFloat()), v(MUL))
        expr(HX, v(CX), v(R), n(REACH * 2), v(MUL), *turn, v(SIN), v(MUL), v(ADD))
        expr(HY, v(CY), v(R), n(REACH * 2), v(MUL), *turn, v(COS), v(MUL), v(SUB))
        expr(HR, n(0f), v(R), n(LIT), v(MUL), n(TAP - 0.5f), v(PICK), v(SUB), v(IFELSE))

        if (bar != null) {
            expr(PY, v(BAR_TOP), n(bar.png.h.toFloat()), v(ADD))
            expr(PX, n(AWAY), v(TAP_LIST), v(HIT), v(ITEM), v(W), v(MUL), v(TAPPED), v(ACTIVE), v(MUL), v(TOP), v(START_Y), v(SUB), v(MIN), v(IFELSE))
            expr(PM, v(BAR_TOP), v(TAP_MIDDLES), v(HIT), v(ITEM), v(ADD))
            expr(PR, v(TAP_SIZES), v(HIT), v(ITEM))
        }
        val words = WORDS_DP * d
        paint(colors.ink, words)
        op(149, PICTURE, n(0f), n(0f), n(picture.w.toFloat()), n(picture.h.toFloat()), v(LEFT), v(TOP), v(RIGHT), v(BOTTOM), 6, n(1f), 0)
        if (bar != null) {
            val tall = bar.png.h.toFloat()
            op(149, STRIP, n(0f), n(0f), n(bar.png.w.toFloat()), n(tall), n(0f), v(BAR_TOP), v(W), v(PY), 6, n(1f), 0)
            // A finger on one of its buttons lights it.
            paint(colors.accent, words)
            op(46, v(PX), v(PM), v(PR))
        }
        paint(colors.panel, words)
        op(46, v(CX), v(CY), v(R))
        paint(colors.accent, words)
        op(46, v(HX), v(HY), v(HR))
        paint(colors.ink, words)
        val tw = tiles.w.toFloat()
        val th = tiles.h.toFloat()
        for (i in 0 until Slot.SLOTS) {
            val (t, l, u) = List(3) { SLOT + 9 * i + it }
            val (r, b, x) = List(3) { SLOT + 9 * i + 3 + it }
            val (y, x2, y2) = List(3) { SLOT + 9 * i + 6 + it }
            val a = i * PI / 4
            expr(t, v(TILE_LIST), v(NODE), n(8f), v(MUL), n(i.toFloat()), v(ADD), v(ITEM))
            expr(l, v(t), n(tiles.cols.toFloat()), v(MOD), n(tw), v(MUL))
            expr(u, v(t), n(tiles.cols.toFloat()), v(DIV), v(FLOOR), n(th), v(MUL))
            expr(r, v(l), n(tw), v(ADD))
            expr(b, v(u), n(th), v(ADD))
            expr(x, v(CX), v(R), n((2 * REACH * sin(a)).toFloat() - TILE_W), v(MUL), v(ADD))
            expr(y, v(CY), v(R), n((-2 * REACH * cos(a)).toFloat() - 2 * TILE_MID), v(MUL), v(ADD))
            expr(x2, v(x), v(R), n(2 * TILE_W), v(MUL), v(ADD))
            expr(y2, v(y), v(R), n(2 * TILE_H), v(MUL), v(ADD))
            op(149, TILES, v(l), v(u), v(r), v(b), v(x), v(y), v(x2), v(y2), 6, n(1f), 0)
        }
        op(133, NAME, v(CX), v(CY), n(0f), n(0f), 0)
        repeat(4) { end() } // canvas content, content, canvas, root
        return bytes.toByteArray()
    }

    /** The disc behind the item pointed at, as a part of the ring's radius. */
    private const val LIT = 0.27f
    private const val AWAY = -20000f
}
