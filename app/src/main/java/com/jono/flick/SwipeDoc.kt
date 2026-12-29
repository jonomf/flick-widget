package com.jono.flick

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.PI

/**
 * What the swipe test widget draws and does, as a Remote Compose document: the home screen plays it, so
 * the widget follows the finger from the first touch with none of Flick's own windows on screen.
 *
 * Written by hand in the oldest format (1.0.0), which Android 16 and 17 both read, so it needs no
 * library. Pure Kotlin. Numbers are raw float bits: a NaN carries a variable's id or an operator.
 */
object SwipeDoc {
    /** Clockwise from the right (as the angle goes on screen), then: not a swipe. */
    val NAMES = listOf("right", "down-right", "down", "down-left", "left", "up-left", "up", "up-right", "tap")
    private val SHOWN = listOf("→", "↘", "↓", "↙", "←", "↖", "↑", "↗", "Swipe here")

    /** Host actions: the finger lifted, or the home screen took the touch away. Both carry a name. */
    const val PICKED = 7
    const val TAKEN = 8

    // Variables. (Ids under 42 are Android's own; 13 and 14 are where the finger is.)
    private const val TOUCH_X = 13
    private const val TOUCH_Y = 14
    private const val START_X = 100
    private const val START_Y = 101
    private const val AT_X = 102
    private const val AT_Y = 103
    private const val W = 104
    private const val H = 105
    private const val DX = 106
    private const val DY = 107
    private const val PICK = 108
    private const val NAME = 109
    private const val ARROW = 110
    private const val CX = 111
    private const val CY = 112
    private const val DOT_X = 113
    private const val DOT_Y = 114
    private const val DOT_R = 115
    private const val FOLLOW = 116
    private const val NAME_LIST = 120
    private const val SHOWN_LIST = 121
    private const val LINES = 200
    private const val TEXTS = 300
    private const val SPOTS = 400

    private const val ADD = 0x310001
    private const val SUB = 0x310002
    private const val MUL = 0x310003
    private const val DIV = 0x310004
    private const val MOD = 0x310005
    private const val SQRT = 0x310009
    private const val ROUND = 0x310011
    private const val SIN = 0x310012
    private const val COS = 0x310013
    private const val ATAN2 = 0x310018
    private const val IFELSE = 0x31001A // a b c: b if c > 0, else a

    /** A variable or an operator, as float bits. */
    private fun v(id: Int) = id or -0x800000
    private fun n(x: Float) = x.toRawBits()

    /** [lines]: small print along the bottom. [d]: pixels per dp. */
    fun build(w: Int, h: Int, d: Float, lines: List<String>, bg: Int, ink: Int, accent: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        val o = DataOutputStream(bytes)
        fun op(code: Int, vararg ints: Int) { o.writeByte(code); ints.forEach(o::writeInt) }
        fun text(id: Int, s: String) { val b = s.toByteArray(); op(102, id, b.size); o.write(b) }
        fun expr(id: Int, vararg f: Int) = op(81, id, f.size, *f)
        fun end() = op(214)
        fun paint(color: Int, size: Float) = op(40, 4, 4, color, 1, n(size))
        fun label(id: Int, x: Int, y: Int) = op(133, id, x, y, n(0f), n(0f), 0)

        op(0, 1, 0, 0, w, h, 0, 0)
        NAMES.forEachIndexed { i, s -> text(TEXTS + i, s) }
        SHOWN.forEachIndexed { i, s -> text(TEXTS + 20 + i, s) }
        lines.forEachIndexed { i, s -> text(LINES + i, s) }
        op(146, NAME_LIST, NAMES.size, *IntArray(NAMES.size) { TEXTS + it })
        op(146, SHOWN_LIST, SHOWN.size, *IntArray(SHOWN.size) { TEXTS + 20 + it })
        op(80, START_X, n(0f))
        op(80, START_Y, n(0f))

        op(200, -2) // root
        op(205, -3, -1) // canvas, filling it
        op(16, 1, n(1f))
        op(67, 1, n(1f))
        op(219); op(227, START_X, AT_X); op(227, START_Y, AT_Y); end() // finger down: start here
        op(220); op(216, PICKED, NAME); end() // finger up
        op(225); op(216, TAKEN, NAME); end() // taken away
        op(201, -4)
        op(207, -5)

        op(150, 0, -3, W)
        op(150, 1, -3, H)
        expr(AT_X, v(TOUCH_X))
        expr(AT_Y, v(TOUCH_Y))
        // Nothing uses its value: it makes the player redraw while the finger moves, and keep the touch.
        op(157, FOLLOW, n(0f), n(-1e5f), n(1e5f), n(0f), 0, 1, v(TOUCH_X), 1 shl 16, 0)
        expr(DX, v(AT_X), v(START_X), v(SUB))
        expr(DY, v(AT_Y), v(START_Y), v(SUB))
        expr(
            PICK,
            n(8f),
            v(DY), v(DX), v(ATAN2), n((PI / 4).toFloat()), v(DIV), v(ROUND), n(8f), v(ADD), n(8f), v(MOD),
            v(DX), v(DX), v(MUL), v(DY), v(DY), v(MUL), v(ADD), v(SQRT), n(SLOP_DP * d), v(SUB),
            v(IFELSE),
        )
        op(151, NAME, NAME_LIST, v(PICK))
        op(151, ARROW, SHOWN_LIST, v(PICK))

        val small = LINE_DP * d
        expr(CX, v(W), n(2f), v(DIV))
        expr(CY, v(H), n(lines.size * small * 1.4f + 8 * d), v(SUB), n(2f), v(DIV))
        // The dot behind the direction pointed at; no size when it isn't a swipe.
        val turn = intArrayOf(v(PICK), n((PI / 4).toFloat()), v(MUL))
        expr(DOT_X, v(CX), v(CX), n(REACH), v(MUL), *turn, v(COS), v(MUL), v(ADD))
        expr(DOT_Y, v(CY), v(CY), n(REACH), v(MUL), *turn, v(SIN), v(MUL), v(ADD))
        expr(DOT_R, n(0f), n(20 * d), n(7.5f), v(PICK), v(SUB), v(IFELSE))

        paint(bg, small)
        op(51, n(0f), n(0f), v(W), v(H), n(20 * d), n(20 * d))
        paint(accent, small)
        op(46, v(DOT_X), v(DOT_Y), v(DOT_R))
        paint(ink, 22 * d)
        for (i in 0 until 8) {
            val a = i * PI / 4
            expr(SPOTS + 2 * i, v(CX), n((1 + REACH * Math.cos(a)).toFloat()), v(MUL))
            expr(SPOTS + 2 * i + 1, v(CY), n((1 + REACH * Math.sin(a)).toFloat()), v(MUL))
            label(TEXTS + 20 + i, v(SPOTS + 2 * i), v(SPOTS + 2 * i + 1))
        }
        label(ARROW, v(CX), v(CY))
        paint(ink, small)
        lines.forEachIndexed { i, _ ->
            val y = SPOTS + 40 + i
            expr(y, v(H), n((lines.size - i - 0.5f) * small * 1.4f + 8 * d), v(SUB))
            label(LINES + i, v(CX), v(y))
        }
        repeat(4) { end() } // canvas content, content, canvas, root
        return bytes.toByteArray()
    }

    /** Shorter than this is a tap. */
    private const val SLOP_DP = 16f
    private const val LINE_DP = 11f
    /** How far out the arrows sit, as a share of the way to the edge. */
    private const val REACH = 0.74f
}
