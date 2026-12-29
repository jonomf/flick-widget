package com.jono.flick

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import java.io.ByteArrayOutputStream
import kotlin.math.cos
import kotlin.math.sin

/** Draws a zone's ring as a picture for the first-touch widget: eight items with their names, nothing behind them. */
object RingArt {
    private const val ICON = 0.185f

    fun draw(ctx: Context, ring: Slot.Folder, px: Int): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val ink = ctx.getColor(R.color.btn_text)
        val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textAlign = Paint.Align.CENTER; textSize = px * 0.043f }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; alpha = 90 }
        val size = px * ICON
        ring.slots.forEachIndexed { i, s ->
            val a = Math.toRadians(i * 45.0)
            val x = px / 2f + px * TouchDoc.REACH * sin(a).toFloat()
            val y = px / 2f - px * TouchDoc.REACH * cos(a).toFloat()
            if (s == null) {
                c.drawCircle(x, y, px * 0.012f, dot)
                return@forEachIndexed
            }
            val glyph = ((s as? Slot.Folder)?.glyph ?: (s as? Slot.Act)?.takeIf { it.art == null }?.glyph)?.ifEmpty { "•" }
            val face = Doing.faceOf(glyph)
            when {
                face != null -> return@forEachIndexed face(c, x, y, size * 0.46f, face, ink)
                glyph != null -> symbol(ctx, c, s, glyph, x, y - px * 0.012f, size, ink)
                else -> Icons.draw(ctx, c, s, x - size / 2, y - size / 2 - px * 0.012f, size)
            }
            // The ones at the sides have less room before the edge.
            val label = TextUtils.ellipsize(s.label, name, px * (if (i % 4 == 0) 0.26f else 0.23f), TextUtils.TruncateAt.END)
            c.drawText(label.toString(), x, y + size / 2 + px * 0.030f, name)
        }
        return b
    }

    private fun symbol(ctx: Context, c: Canvas, s: Slot, glyph: String, x: Float, y: Float, size: Float, ink: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ctx.getColor(R.color.folder_bg) }
        c.drawCircle(x, y, size / 2, fill)
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textAlign = Paint.Align.CENTER; textSize = size * 0.5f }
        val w = t.measureText(glyph)
        if (w > size * 0.8f) t.textSize *= size * 0.8f / w
        c.drawText(glyph, x, y - (t.ascent() + t.descent()) / 2, t)
        // A group: a faint dot towards each of its items.
        if (s !is Slot.Folder || s.answer != null) return
        fill.color = ink
        fill.alpha = 150
        for (k in 0 until Slot.SLOTS) if (s.slots[k] != null) {
            val a = Math.toRadians(k * 45.0)
            c.drawCircle(x + size * 0.41f * sin(a).toFloat(), y - size * 0.41f * cos(a).toFloat(), size * 0.035f, fill)
        }
    }

    /** Feeling [n], 1 to 5, from a frown to a smile. */
    private fun face(c: Canvas, x: Float, y: Float, r: Float, n: Int, ink: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; strokeWidth = r * 0.09f; strokeCap = Paint.Cap.ROUND }
        c.drawCircle(x - r * 0.36f, y - r * 0.2f, r * 0.1f, p)
        c.drawCircle(x + r * 0.36f, y - r * 0.2f, r * 0.1f, p)
        p.style = Paint.Style.STROKE
        c.drawCircle(x, y, r, p)
        val bend = (n - 3) * r * 0.2f
        c.drawPath(
            Path().apply {
                moveTo(x - r * 0.42f, y + r * 0.36f - bend * 0.5f)
                quadTo(x, y + r * 0.36f + bend * 1.3f, x + r * 0.42f, y + r * 0.36f - bend * 0.5f)
            },
            p,
        )
    }

    /** What the middle says for each direction, short enough to fit between the items; [title] when not swiping. */
    fun names(ring: Slot.Folder, title: String, d: Float, ringPx: Float): List<String> {
        val t = TextPaint().apply { textSize = TouchDoc.WORDS_DP * d; typeface = Typeface.DEFAULT }
        return (ring.slots.map { s -> s?.let { feeling(it) ?: it.label } ?: "Empty" } + title)
            .map { TextUtils.ellipsize(it, t, ringPx * 0.44f, TextUtils.TruncateAt.END).toString() }
    }

    private fun feeling(s: Slot): String? =
        (s as? Slot.Folder)?.answer?.takeIf { it.pick == Doing.Pick.FEEL }?.let { FEELINGS.getOrNull((it.feel ?: 0) - 1) }

    private val FEELINGS = listOf("Awful", "Low", "Okay", "Good", "Great")

    fun png(b: Bitmap): TouchDoc.Png {
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
        return TouchDoc.Png(b.width, b.height, out.toByteArray())
    }
}
