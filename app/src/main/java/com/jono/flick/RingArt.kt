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
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Draws the rings' items for the first-touch widget: each with its name under it, nothing behind. */
object RingArt {
    /** An item's size, as a part of its tile's width. */
    private const val ICON = 0.74f

    /** [ring]: the ring's width in pixels. [most]: bytes the picture may take; with many items they're drawn smaller. */
    fun tiles(ctx: Context, items: List<Slot>, ring: Float, most: Long): TouchDoc.Tiles {
        val n = items.size + 1
        val full = ring * TouchDoc.TILE_W * ring * TouchDoc.TILE_H * 4
        val f = minOf(1f, sqrt(most / (n * full)))
        val w = (ring * TouchDoc.TILE_W * f).toInt().coerceAtLeast(8)
        val h = (ring * TouchDoc.TILE_H * f).toInt().coerceAtLeast(8)
        val cols = ceil(sqrt(n * h.toFloat() / w)).toInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(cols * w, (n + cols - 1) / cols * h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val ink = ctx.getColor(R.color.btn_text)
        val mid = h * TouchDoc.TILE_MID / TouchDoc.TILE_H
        c.drawCircle(w / 2f, mid, w * 0.05f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; alpha = 90 })
        val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textAlign = Paint.Align.CENTER; textSize = w * 0.172f }
        items.forEachIndexed { k, s ->
            c.save()
            c.translate(((k + 1) % cols * w).toFloat(), ((k + 1) / cols * h).toFloat())
            c.clipRect(0, 0, w, h)
            item(ctx, c, s, w.toFloat(), mid, name)
            c.restore()
        }
        val png = png(b)
        b.recycle()
        return TouchDoc.Tiles(png, cols, w, h)
    }

    private fun item(ctx: Context, c: Canvas, s: Slot, w: Float, y: Float, name: TextPaint) {
        val x = w / 2
        val size = w * ICON
        val up = w * 0.048f // room for the name
        val glyph = ((s as? Slot.Folder)?.glyph ?: (s as? Slot.Act)?.takeIf { it.art == null }?.glyph)?.ifEmpty { "•" }
        val face = Doing.faceOf(glyph)
        when {
            face != null -> return face(c, x, y, size * 0.46f, face, name.color)
            glyph != null -> symbol(ctx, c, s, glyph, x, y - up, size, name.color)
            else -> Icons.draw(ctx, c, s, x - size / 2, y - size / 2 - up, size)
        }
        c.drawText(TextUtils.ellipsize(s.label, name, w * 0.96f, TextUtils.TruncateAt.END).toString(), x, y + size / 2 + w * 0.12f, name)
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

    /** What the middle says in [n] for each direction: what letting go would do; for none, the folder's own name. */
    fun names(n: TouchTree.Node, d: Float, ring: Float): List<String> {
        if (n.folder == null) return List(TouchDoc.TAP + 1) { "Not connected" }
        val t = TextPaint().apply { textSize = TouchDoc.WORDS_DP * d; typeface = Typeface.DEFAULT }
        val own = if (n.path.isEmpty()) n.zone.title else n.folder.name
        return ((0 until Slot.SLOTS).map { i ->
            when (val p = TouchTree.resolve(n.folder, emptyList(), i)) {
                is TouchTree.Pick.Do -> feeling(p.slot) ?: p.slot.label
                else -> "Empty"
            }
        } + own).map { TextUtils.ellipsize(it, t, ring * 0.44f, TextUtils.TruncateAt.END).toString() }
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
