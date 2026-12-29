package com.jono.flick

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.PI

/**
 * The first-touch widget as a Remote Compose document (see [SwipeDoc] for the format): the five zones as
 * one picture; a finger on one brings up that zone's ring under it, and lifting it sends "zone:direction".
 * Pure Kotlin.
 */
object TouchDoc {
    /** The zones as the document counts them: the four corners, then the middle. */
    val ZONES = Quad.ZONES + Zone.APPS

    /** Not a swipe: a tap, or back where it started. Else 0..7, a [Slot] direction. */
    const val TAP = 8

    /** The host action: a finger lifted. */
    const val PICKED = 9

    /** The ring's width, as a part of the widget's shorter side. */
    const val RING = 0.70f

    /** How far out a ring's items sit, as a part of its width. */
    const val REACH = 0.345f

    /** The words in the ring's middle. */
    const val WORDS_DP = 16f

    /** A picture, already PNG. */
    class Png(val w: Int, val h: Int, val bytes: ByteArray)

    /** One zone's ring: its items' picture (see-through), and what the middle says for each direction, then for none. */
    class Ring(val items: Png, val names: List<String>)

    class Colors(val panel: Int, val ink: Int, val accent: Int)

    /** What the document sends for [pick] in [zone], and back. */
    fun key(zone: Zone, pick: Int) = "${zone.id}:$pick"
    fun parse(key: String?): Pair<Zone, Int>? {
        val zone = Zone.of(key?.substringBefore(':')) ?: return null
        val pick = key!!.substringAfter(':', "").toIntOrNull() ?: return null
        return if (zone in ZONES && pick in 0..TAP) zone to pick else null
    }

    private const val TOUCH_X = 13
    private const val TOUCH_Y = 14
    private const val START_X = 100
    private const val START_Y = 101
    private const val AT_X = 102
    private const val AT_Y = 103
    private const val W = 104
    private const val H = 105
    private const val SIDE = 106
    private const val LEFT = 107
    private const val TOP = 108
    private const val OUT_X = 109
    private const val OUT_Y = 133
    private const val ZONE = 110
    private const val DX = 111
    private const val DY = 112
    private const val PICK = 113
    private const val KEY = 114
    private const val NAME = 115
    private const val R = 116
    private const val CX = 117
    private const val CY = 118
    private const val HX = 119
    private const val HY = 120
    private const val HR = 121
    private const val FOLLOW = 122
    private const val RIGHT = 123
    private const val BOTTOM = 124
    private const val CORNER = 125
    private const val ACTIVE = 126
    private const val YES = 127
    private const val NO = 128
    private const val RING_T = 130
    private const val RING_B = 131
    private const val WHICH = 132
    private const val KEYS = 140
    private const val NAMES = 141
    private const val RING_X = 150
    private const val KEY_TEXT = 200
    private const val NAME_TEXT = 300
    private const val PICTURE = 400

    private const val ADD = 0x310001
    private const val SUB = 0x310002
    private const val MUL = 0x310003
    private const val DIV = 0x310004
    private const val MOD = 0x310005
    private const val MIN = 0x310006
    private const val MAX = 0x310007
    private const val SQRT = 0x310009
    private const val ABS = 0x31000A
    private const val ROUND = 0x310011
    private const val SIN = 0x310012
    private const val COS = 0x310013
    private const val ATAN2 = 0x310018
    private const val IFELSE = 0x31001A // a b c: b if c > 0, else a

    private fun v(id: Int) = id or -0x800000
    private fun n(x: Float) = x.toRawBits()

    /** [d]: pixels per dp. [rings]: one per [ZONES]. */
    fun build(w: Int, h: Int, d: Float, picture: Png, rings: List<Ring>, colors: Colors): ByteArray {
        require(rings.size == ZONES.size && rings.all { it.names.size == TAP + 1 })
        val bytes = ByteArrayOutputStream()
        val o = DataOutputStream(bytes)
        fun op(code: Int, vararg ints: Int) { o.writeByte(code); ints.forEach(o::writeInt) }
        fun text(id: Int, s: String) { val b = s.toByteArray(); op(102, id, b.size); o.write(b) }
        fun expr(id: Int, vararg f: Int) = op(81, id, f.size, *f)
        fun end() = op(214)
        fun paint(color: Int, size: Float) = op(40, 4, 4, color, 1, n(size))
        fun png(id: Int, p: Png) { op(101, id, p.w, p.h, p.bytes.size); o.write(p.bytes) }
        fun image(id: Int, p: Png, l: Int, t: Int, r: Int, b: Int) =
            op(149, id, n(0f), n(0f), n(p.w.toFloat()), n(p.h.toFloat()), l, t, r, b, 6, n(1f), 0)

        op(0, 1, 0, 0, w, h, 0, 0)
        ZONES.forEachIndexed { z, zone ->
            for (p in 0..TAP) {
                text(KEY_TEXT + z * 9 + p, key(zone, p))
                text(NAME_TEXT + z * 9 + p, rings[z].names[p])
            }
        }
        val all = ZONES.size * 9
        op(146, KEYS, all, *IntArray(all) { KEY_TEXT + it })
        op(146, NAMES, all, *IntArray(all) { NAME_TEXT + it })
        png(PICTURE, picture)
        rings.forEachIndexed { z, r -> png(PICTURE + 1 + z, r.items) }
        op(80, START_X, n(0f))
        op(80, START_Y, n(0f))
        op(80, ACTIVE, n(0f))

        op(200, -2) // root
        op(205, -3, -1) // canvas, filling it
        op(16, 1, n(1f))
        op(67, 1, n(1f))
        op(219); op(227, START_X, AT_X); op(227, START_Y, AT_Y); op(227, ACTIVE, YES); end() // finger down
        op(220); op(216, PICKED, KEY); op(227, ACTIVE, NO); end() // finger up
        op(225); op(227, ACTIVE, NO); end() // the home screen took it: nothing picked
        op(201, -4)
        op(207, -5)

        op(150, 0, -3, W)
        op(150, 1, -3, H)
        // (227 above sets from expressions only, so these are ones too.)
        expr(YES, n(1f))
        expr(NO, n(0f))
        expr(AT_X, v(TOUCH_X))
        expr(AT_Y, v(TOUCH_Y))
        // Nothing uses its value: it makes the player redraw while the finger moves, and keep the touch.
        op(157, FOLLOW, n(0f), n(-1e5f), n(1e5f), n(0f), 0, 1, v(TOUCH_X), 1 shl 16, 0)

        // The picture: a square in the middle.
        expr(SIDE, v(W), v(H), v(MIN))
        expr(LEFT, v(W), v(SIDE), v(SUB), n(2f), v(DIV))
        expr(TOP, v(H), v(SIDE), v(SUB), n(2f), v(DIV))
        expr(RIGHT, v(LEFT), v(SIDE), v(ADD))
        expr(BOTTOM, v(TOP), v(SIDE), v(ADD))

        // Which zone the finger came down on, as Quad.at has it.
        expr(OUT_X, v(START_X), v(W), n(2f), v(DIV), v(SUB))
        expr(OUT_Y, v(START_Y), v(H), n(2f), v(DIV), v(SUB))
        expr(
            CORNER,
            n(1f), n(0f), n(0f), v(OUT_X), v(SUB), v(IFELSE),
            n(2f), n(0f), n(0f), v(OUT_Y), v(SUB), v(IFELSE),
            v(ADD),
        )
        expr(
            ZONE,
            n(4f), v(CORNER),
            v(OUT_X), v(OUT_X), v(MUL), v(OUT_Y), v(OUT_Y), v(MUL), v(ADD), v(SQRT), v(SIDE), n(Quad.CENTRE), v(MUL), v(SUB),
            v(IFELSE),
        )

        // Which way it went since: 0 = up, clockwise.
        expr(DX, v(AT_X), v(START_X), v(SUB))
        expr(DY, v(AT_Y), v(START_Y), v(SUB))
        expr(
            PICK,
            n(TAP.toFloat()),
            v(DX), n(0f), v(DY), v(SUB), v(ATAN2), n((PI / 4).toFloat()), v(DIV), v(ROUND), n(8f), v(ADD), n(8f), v(MOD),
            v(DX), v(DX), v(MUL), v(DY), v(DY), v(MUL), v(ADD), v(SQRT), n(SLOP_DP * d), v(SUB),
            v(IFELSE),
        )
        expr(WHICH, v(ZONE), n(9f), v(MUL), v(PICK), v(ADD))
        op(151, KEY, KEYS, v(WHICH))
        op(151, NAME, NAMES, v(WHICH))

        // The ring, round where the finger came down but always whole; far away while there's no finger.
        val radius = RING / 2
        expr(R, v(SIDE), n(radius), v(MUL))
        expr(CX, n(AWAY), v(START_X), v(R), v(MAX), v(W), v(R), v(SUB), v(MIN), v(ACTIVE), v(IFELSE))
        expr(CY, v(START_Y), v(R), v(MAX), v(H), v(R), v(SUB), v(MIN))
        val turn = intArrayOf(v(PICK), n((PI / 4).toFloat()), v(MUL))
        expr(HX, v(CX), v(R), n(REACH * 2), v(MUL), *turn, v(SIN), v(MUL), v(ADD))
        expr(HY, v(CY), v(R), n(REACH * 2), v(MUL), *turn, v(COS), v(MUL), v(SUB))
        expr(HR, n(0f), v(R), n(LIT), v(MUL), n(TAP - 0.5f), v(PICK), v(SUB), v(IFELSE))
        expr(RING_T, v(CY), v(R), v(SUB))
        expr(RING_B, v(CY), v(R), v(ADD))

        val words = WORDS_DP * d
        paint(colors.ink, words)
        image(PICTURE, picture, v(LEFT), v(TOP), v(RIGHT), v(BOTTOM))
        paint(colors.panel, words)
        op(46, v(CX), v(CY), v(R))
        paint(colors.accent, words)
        op(46, v(HX), v(HY), v(HR))
        paint(colors.ink, words)
        rings.forEachIndexed { z, r ->
            // Only the zone's own; the others stay far away.
            val l = RING_X + 2 * z
            expr(l, n(AWAY), v(CX), v(R), v(SUB), n(0.5f), v(ZONE), n(z.toFloat()), v(SUB), v(ABS), v(SUB), v(IFELSE))
            expr(l + 1, v(l), v(R), n(2f), v(MUL), v(ADD))
            image(PICTURE + 1 + z, r.items, v(l), v(RING_T), v(l + 1), v(RING_B))
        }
        op(133, NAME, v(CX), v(CY), n(0f), n(0f), 0)
        repeat(4) { end() } // canvas content, content, canvas, root
        return bytes.toByteArray()
    }

    /** Shorter than this isn't a swipe. */
    private const val SLOP_DP = 16f
    /** The disc behind the item pointed at, as a part of the ring's radius. */
    private const val LIT = 0.27f
    private const val AWAY = -20000f
}
