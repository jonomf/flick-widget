package com.jono.flick

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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

/** Draws the rings' items for the first-touch widget as [FlickView] does: each in a bubble with its name under it. */
object RingArt {
    /** [u]: pixels per dp. [most]: bytes the picture may take; with many items they're drawn smaller. */
    fun tiles(ctx: Context, items: List<Slot>, u: Float, most: Long): TouchDoc.Tiles {
        val n = items.size + TouchDoc.ITEMS
        val full = TouchDoc.TILE_W * u * TouchDoc.TILE_H * u * 4
        val p = u * minOf(1f, sqrt(most / (n * full))) // pixels per dp here
        val w = (TouchDoc.TILE_W * p).toInt().coerceAtLeast(8)
        val h = (TouchDoc.TILE_H * p).toInt().coerceAtLeast(8)
        val cols = ceil(sqrt(n * h.toFloat() / w)).toInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(cols * w, (n + cols - 1) / cols * h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val ink = ctx.getColor(R.color.widget_text)
        val x = TouchDoc.TILE_W / 2
        val y = TouchDoc.TILE_MID
        fun tile(k: Int, draw: () -> Unit) {
            c.save()
            c.translate((k % cols * w).toFloat(), (k / cols * h).toFloat())
            c.clipRect(0, 0, w, h)
            c.scale(p, p) // in dp from here
            draw()
            c.restore()
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = ink; strokeWidth = 2.5f }
        tile(TouchDoc.DOT) {
            when (Store.dotStyle(ctx)) {
                Store.DOT_OFF -> {}
                Store.DOT_GREY -> {
                    c.drawCircle(x, y, 5f, fill.apply { color = ctx.getColor(R.color.widget_bg); alpha = 235 })
                    c.drawCircle(x, y, 5f, line.apply { alpha = 120 })
                }
                else -> {
                    c.drawCircle(x, y, 4.7f, fill.apply { color = Color.BLACK; alpha = 60 })
                    c.drawCircle(x, y, 3.5f, fill.apply { color = Color.WHITE; alpha = 240 })
                }
            }
        }
        // Over the dimmed zones its words' colour could be too dark to see, so white.
        tile(TouchDoc.NONE) { c.drawCircle(x, y, TouchDoc.BUBBLE * 0.6f, line.apply { color = Color.WHITE; alpha = 130 }) }
        val name = words(1f).apply { color = ink; textAlign = Paint.Align.CENTER }
        items.forEachIndexed { k, s ->
            tile(TouchDoc.ITEMS + k) {
                fill.color = ctx.getColor(R.color.widget_bg)
                c.drawCircle(x, y, TouchDoc.BUBBLE, fill)
                item(ctx, c, s, x, y, ink)
                val label = title(s).let { if (s is Slot.Folder && s.answer == null) "$it ›" else it }
                if (label.isNotEmpty()) {
                    val t = TextUtils.ellipsize(label, name, TouchDoc.TILE_W - 12f, TextUtils.TruncateAt.END).toString()
                    val half = name.measureText(t) / 2 + 6f
                    val my = y + TouchDoc.BUBBLE + TouchDoc.LABEL
                    fill.alpha = 225
                    c.drawRoundRect(x - half, my - 9f, x + half, my + 9f, 9f, 9f, fill)
                    c.drawText(t, x, my + TouchDoc.WORDS / 3, name)
                }
            }
        }
        val png = png(b)
        b.recycle()
        return TouchDoc.Tiles(png, cols, w, h)
    }

    private fun words(u: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = TouchDoc.WORDS * u; typeface = Typeface.DEFAULT }

    private fun item(ctx: Context, c: Canvas, s: Slot, x: Float, y: Float, ink: Int) {
        val size = TouchDoc.ICON
        val glyph = ((s as? Slot.Folder)?.glyph ?: (s as? Slot.Act)?.takeIf { it.art == null }?.glyph)?.ifEmpty { "•" }
        val face = Doing.faceOf(glyph)
        when {
            face != null -> face(c, x, y, size * 0.42f, face, ink)
            glyph != null -> symbol(ctx, c, s, glyph, x, y, size, ink)
            else -> Icons.draw(ctx, c, s, x - size / 2, y - size / 2, size)
        }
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

    /** Where letting go leads for direction [i] in [n], as words: the folders gone through, then the item. */
    private fun way(n: TouchTree.Node, i: Int): String {
        val via = mutableListOf<String>()
        var s = n.folder?.slots?.get(i)
        while (s is Slot.Folder && s.answer == null) {
            via += s.name
            s = s.slots[i]
        }
        if (s == null && via.isEmpty()) return ""
        return (via + (s?.let(::title) ?: "empty")).joinToString(" › ")
    }

    /** [n]'s words for [TouchDoc.Node.names]. A zone's own ring has no name in its middle. */
    fun names(n: TouchTree.Node, u: Float): List<String> {
        val t = words(u)
        fun cut(s: String, dp: Float) = TextUtils.ellipsize(s, t, dp * u, TextUtils.TruncateAt.END).toString()
        val own = if (n.folder == null) "Not set up" else if (n.path.isEmpty()) "" else n.folder.name
        return (0 until Slot.SLOTS).map { cut(way(n, it), 240f) } + cut(own, TouchDoc.HUB * 2.6f)
    }

    fun widths(names: List<String>, u: Float): List<Float> = words(u).let { t -> names.map { if (it.isEmpty()) 0f else t.measureText(it) } }

    /** The tile of what letting go picks. [tile]: the one of an item in a ring, if that ring is known. */
    fun target(n: TouchTree.Node, i: Int, tile: (Zone, List<Int>, Int) -> Int?): Int {
        var path = n.path
        var s = n.folder?.slots?.get(i) ?: return TouchDoc.NONE
        while (s is Slot.Folder && s.answer == null) {
            path = path + i
            s = s.slots[i] ?: return TouchDoc.NONE
        }
        return tile(n.zone, path, i) ?: TouchDoc.NONE
    }

    private fun title(s: Slot): String = feeling(s) ?: s.label

    private fun feeling(s: Slot): String? =
        (s as? Slot.Folder)?.answer?.takeIf { it.pick == Doing.Pick.FEEL }?.let { FEELINGS.getOrNull((it.feel ?: 0) - 1) }

    private val FEELINGS = listOf("Awful", "Low", "Okay", "Good", "Great")

    fun png(b: Bitmap): TouchDoc.Png {
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
        return TouchDoc.Png(b.width, b.height, out.toByteArray())
    }
}
