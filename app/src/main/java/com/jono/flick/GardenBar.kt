package com.jono.flick

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws the garden bar: a small plant per person, growing out of a pill with their picture, name or initials.
 * The plant says how things stand (sprout, bud, flower, drooping, bare); a coloured rim says who's asking for something.
 */
class GardenBar(private val d: Float, panel: Int, private val ink: Int, private val clear: Boolean) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true }
    private val back = panel
    private val onDark = clear || 0.299f * Color.red(panel) + 0.587f * Color.green(panel) + 0.114f * Color.blue(panel) < 140
    private val leaf = if (onDark) 0xFF8FD19E.toInt() else 0xFF2F7D46.toInt()
    private val dry = if (onDark) 0xFFD9C27A.toInt() else 0xFF8F7A2C.toInt()
    private val twig = if (onDark) 0xFFB79A7C.toInt() else 0xFF7A5B3A.toInt()
    private val glass = if (onDark) 0xD9EBF5FF.toInt() else 0xFF5B8CA8.toInt()

    /** In a strip [w] by [h]. [photo]: someone's picture. */
    fun draw(c: Canvas, w: Float, h: Float, garden: Garden, photo: (String) -> Bitmap?) {
        fill.color = back
        fill.alpha = if (clear) 150 else 215
        c.drawRoundRect(0f, 0f, w, h, h * 0.36f, h * 0.36f, fill)
        val shown = garden.shown(w / d)
        if (shown.spots == 0) return invite(c, w, h)
        val each = w / shown.spots
        val pad = h * 0.07f
        val pill = h * 0.42f
        val y = h - pad - pill / 2
        shown.plants.forEachIndexed { k, p ->
            val x = each * (k + 0.5f)
            val top = y - pill / 2
            plant(c, p, x, top + d, top + d - pad)
            label(c, p, photo(p.name), x, y, pill, each - 5 * d)
        }
        if (shown.more > 0) {
            words.color = if (clear) Color.WHITE else ink
            words.textAlign = Paint.Align.CENTER
            words.textSize = 13 * d
            c.drawText("+${shown.more}", each * (shown.spots - 0.5f), y - (words.ascent() + words.descent()) / 2, words)
        }
    }

    /** Nobody planted yet. */
    private fun invite(c: Canvas, w: Float, h: Float) {
        words.color = if (clear) Color.WHITE else ink
        words.textAlign = Paint.Align.LEFT
        words.textSize = 13 * d
        val s = "Plant your people"
        val tall = h * 0.6f
        val from = (w - tall - words.measureText(s)) / 2
        plant(c, Plant(0, "", "", Plant.State.GROW, 0, 1f), from + tall / 2, h * 0.8f, tall)
        c.drawText(s, from + tall, h / 2 - (words.ascent() + words.descent()) / 2, words)
    }

    /** Their picture, with the name next to it where it fits; without one, the name, or else their emoji or initials. */
    private fun label(c: Canvas, p: Plant, photo: Bitmap?, x: Float, y: Float, high: Float, most: Float) {
        val e = 1.5f * d
        val r = high / 2
        words.textSize = high * 0.58f
        words.textAlign = Paint.Align.LEFT
        words.color = Color.WHITE
        val sign = photo != null || p.emoji.isNotBlank()
        val name = p.name.substringBefore(' ')
        val before = if (sign) high * 1.02f else high * 0.42f
        val room = most - before - high * 0.42f
        // The whole name, or most of a long one: else a circle.
        val named = room >= min(words.measureText(name), high * 2.2f)
        val text = if (named) TextUtils.ellipsize(name, words, room, TextUtils.TruncateAt.END).toString() else ""
        val wide = if (named) before + words.measureText(text) + high * 0.42f else min(high, most)
        val l = x - wide / 2
        fill.color = when (p.state) {
            Plant.State.BLOOM -> 0xFFF2B134.toInt()
            Plant.State.WILT -> 0xFFE07A3F.toInt()
            Plant.State.THIRSTY -> 0xFFC9B071.toInt()
            Plant.State.DORMANT -> 0xFF8B7A6A.toInt()
            else -> Color.WHITE
        }
        c.drawRoundRect(l, y - r, l + wide, y + r, r, r, fill)
        fill.color = People.color(p.name)
        c.drawRoundRect(l + e, y - r + e, l + wide - e, y + r - e, r, r, fill)
        val mid = if (named) l + r else x
        if (photo != null) round(c, photo, mid, y, r - e)
        val base = y - (words.ascent() + words.descent()) / 2
        if (named) c.drawText(text, l + before, base, words)
        if (photo == null && (sign || !named)) {
            val own = if (sign) p.emoji else People.initials(p.name)
            words.textAlign = Paint.Align.CENTER
            words.textSize = high * (if (sign) 0.6f else 0.5f)
            val fit = high * 0.74f / words.measureText(own)
            if (fit < 1) words.textSize *= fit
            c.drawText(own, mid, y - (words.ascent() + words.descent()) / 2, words)
        }
    }

    private fun round(c: Canvas, b: Bitmap, x: Float, y: Float, r: Float) {
        val side = min(b.width, b.height)
        val l = (b.width - side) / 2
        val t = (b.height - side) / 2
        c.save()
        c.clipPath(Path().apply { addCircle(x, y, r, Path.Direction.CW) })
        c.drawBitmap(b, Rect(l, t, l + side, t + side), RectF(x - r, y - r, x + r, y + r), picture)
        c.restore()
    }

    // ---------------------------------------------------------------- the plants: drawn 24 high, standing on (0, 0)

    private fun stroke(c: Canvas, color: Int, wide: Float, b: Path.() -> Unit) {
        line.color = color
        line.strokeWidth = wide
        c.drawPath(Path().apply(b), line)
    }

    private fun shape(c: Canvas, color: Int, b: Path.() -> Unit) {
        fill.color = color
        c.drawPath(Path().apply(b), fill)
    }

    /** A leaf from ([x], [y]), [long] out to one [side] (±1) and [up]. */
    private fun leaf(c: Canvas, color: Int, x: Float, y: Float, side: Int, long: Float, up: Float) = shape(c, color) {
        val dx = side * long
        // As fat on one side of its middle as on the other.
        val bx = up * 0.55f
        val by = dx * 0.55f
        moveTo(x, y)
        quadTo(x + dx / 2 + bx, y - up / 2 + by, x + dx, y - up)
        quadTo(x + dx / 2 - bx, y - up / 2 - by, x, y)
        close()
    }

    private fun flower(c: Canvas, x: Float, y: Float, r: Float, petals: Int, of: Int, color: Int, heart: Int) {
        fill.color = color
        for (i in 0 until petals) {
            val a = i.toDouble() / of * Math.PI * 2
            c.drawCircle(x + (sin(a) * r).toFloat(), y - (cos(a) * r).toFloat(), r * 0.72f, fill)
        }
        fill.color = heart
        c.drawCircle(x, y, r * 0.62f, fill)
    }

    /** [p]'s plant standing at ([x], [y]), [tall] at most. */
    private fun plant(c: Canvas, p: Plant, x: Float, y: Float, tall: Float) {
        val petal = hsl(p.hue, 0.72f, if (onDark) 0.70f else 0.58f)
        c.save()
        c.translate(x, y)
        c.scale(tall / 24f, tall / 24f)
        when (p.state) {
            Plant.State.GROW -> sprout(c, 10f + 8f * p.grown, 0f)
            Plant.State.BUD -> {
                sprout(c, 15f, 0f, tip = false)
                shape(c, petal) { moveTo(0f, -23.5f); quadTo(4.6f, -18f, 0f, -13.5f); quadTo(-4.6f, -18f, 0f, -23.5f); close() }
                stroke(c, leaf, 1.5f) { moveTo(-2.6f, -17f); quadTo(-2f, -13.8f, 0f, -13.2f); quadTo(2f, -13.8f, 2.6f, -17f) }
            }
            Plant.State.BLOOM -> {
                stroke(c, leaf, 2f) { moveTo(0f, 0f); lineTo(0f, -13f) }
                leaf(c, leaf, 0f, -2.5f, -1, 7f, 3f)
                leaf(c, leaf, 0f, -4f, 1, 7f, 3f)
                flower(c, 0f, -16.2f, 4.5f, 6, 6, petal, GOLD)
            }
            Plant.State.WILT -> {
                val faded = hsl(p.hue, 0.30f, if (onDark) 0.68f else 0.52f)
                stroke(c, dry, 2f) { moveTo(-2f, 0f); quadTo(-3f, -19f, 5.5f, -15f) }
                leaf(c, dry, -2f, -4f, -1, 6.5f, -0.5f)
                flower(c, 6.5f, -11.8f, 3.4f, 4, 6, faded, 0xFFC79A3A.toInt())
                fill.color = faded
                c.drawOval(RectF(8f, -2.2f, 11.4f, -0.4f), fill) // a petal that fell
            }
            Plant.State.THIRSTY -> {
                stroke(c, dry, 2f) { moveTo(0f, 0f); quadTo(-0.5f, -15f, 5f, -13f) }
                leaf(c, dry, -0.2f, -6.5f, -1, 6f, -3.5f)
                leaf(c, dry, 4.4f, -13.2f, 1, 4f, -6f)
            }
            Plant.State.DORMANT -> stroke(c, twig, 1.8f) {
                moveTo(0f, 0f); lineTo(0f, -10f); moveTo(0f, -4.5f); lineTo(-4.5f, -9f); moveTo(0f, -7f); lineTo(3.6f, -11.5f)
            }
            Plant.State.REST -> {
                sprout(c, 11f, 0f)
                val dome: Path.() -> Unit = { moveTo(-9f, -0.6f); lineTo(-9f, -11f); quadTo(-9f, -21f, 0f, -21f); quadTo(9f, -21f, 9f, -11f); lineTo(9f, -0.6f) }
                shape(c, 0x33DCF0FF, dome)
                stroke(c, glass, 1.4f, dome)
            }
            Plant.State.PLAN -> {
                sprout(c, 12f, -3f)
                stroke(c, twig, 1.8f) { moveTo(5f, 0f); lineTo(5f, -22f) }
                shape(c, GOLD) { moveTo(5f, -22.8f); lineTo(13f, -19f); lineTo(5f, -15.2f); close() }
            }
        }
        c.restore()
    }

    /** A stem [high] with leaves at its [tip], and lower ones once it's tall. */
    private fun sprout(c: Canvas, high: Float, x: Float, tip: Boolean = true) {
        stroke(c, leaf, 2f) { moveTo(x, 0f); lineTo(x, -high) }
        if (high >= 14f) {
            leaf(c, leaf, x, -high * 0.32f, -1, 6.5f, 2.5f)
            leaf(c, leaf, x, -high * 0.46f, 1, 6.5f, 2.5f)
        }
        if (tip) {
            leaf(c, leaf, x, -high + 0.5f, -1, 6.5f, 3f)
            leaf(c, leaf, x, -high + 0.5f, 1, 6.5f, 3f)
        }
    }

    /** As in Now, so a person's petals are the same there. */
    private fun hsl(hue: Int, s: Float, l: Float): Int {
        val c = (1 - abs(2 * l - 1)) * s
        val h = Math.floorMod(hue, 360) / 60f
        val x = c * (1 - abs(h % 2 - 1))
        val (r, g, b) = when (h.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = l - c / 2
        return Color.rgb(((r + m) * 255).toInt(), ((g + m) * 255).toInt(), ((b + m) * 255).toInt())
    }

    private companion object {
        const val GOLD = 0xFFF2B134.toInt()
    }
}
