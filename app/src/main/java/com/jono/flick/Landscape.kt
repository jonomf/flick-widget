package com.jono.flick

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Everything the five zones of the touch spot show, ready to draw: gathered on a background thread
 * (SceneLoader), drawn by [Landscape].
 */
class Scene(
    val now: Doing.Ring? = null,
    /** People's pictures by name ([People.key]); the others get their emoji or initials. */
    val photos: Map<String, Bitmap> = emptyMap(),
    val media: Zones.State? = null,
    /** What's playing first, then recent ones. The first is null when what's playing has no cover. */
    val cover: Bitmap? = null,
    val recent: List<Bitmap> = emptyList(),
    /** Music, podcast and audiobook, each with its cover. */
    val tiles: List<Pair<Zones.Tile, Bitmap?>> = emptyList(),
    val momma: Zones.State? = null,
    val mommaPhoto: Bitmap? = null,
    /** The Apps ring, one per direction, clockwise from up. */
    val apps: List<Bitmap?> = emptyList(),
)

/** What the zones say, worked out from the data. Pure, unit-tested. */
object Say {
    /** "4m", "1h 20m", "3h", "2d": short, for next to a name. */
    fun ago(ms: Long): String {
        val m = (ms / 60_000L).coerceAtLeast(0)
        return when {
            m < 1 -> "just now"
            m < 60 -> "${m}m"
            m < 24 * 60 -> if (m % 60 == 0L || m >= 6 * 60) "${m / 60}h" else "${m / 60}h ${m % 60}m"
            else -> "${m / (24 * 60)}d"
        }
    }

    /** What's on: the emoji to stack, the main activity first. */
    fun emoji(on: Doing.On): List<String> =
        (listOf(Doing.Thing(on.name, on.emoji)) + on.also).map { it.symbol }.distinct()

    /**
     * The Now zone's lines, the most telling first: what (your own words, else "Chores + Family"),
     * how long (and the trip or event it's part of), then the planned step. Where is a pill of its own.
     */
    fun now(r: Doing.Ring?, at: Long): List<String> {
        if (r == null) return listOf("Now isn't connected")
        val on = r.on
        val out = mutableListOf<String>()
        if (on == null) {
            out += "Nothing on"
            r.idle?.let { out += ago(at - it) }
        } else {
            out += on.title?.takeIf { it.isNotBlank() } ?: (listOf(on.name) + on.also.map { it.name }).joinToString(" + ")
            listOfNotNull(on.since.takeIf { it > 0 }?.let { ago(at - it) }, on.context?.label)
                .takeIf { it.isNotEmpty() }?.let { out += it.joinToString(" · ") }
        }
        // While you're doing the step, its title is already what's on: only its time is news.
        r.up?.let { u ->
            val step = if (u.phase == "DOING") u.line else listOf(u.line, u.title).filter { it.isNotBlank() }.joinToString(" · ") // the time never cut off
            if (step.isNotBlank()) out += "▸ $step"
        }
        return out
    }

    /** Whether a planned step is waiting for you. */
    fun waiting(r: Doing.Ring?): Boolean = r?.up?.phase == "CURRENT" || r?.up?.phase == "LATE"

    fun lines(s: Zones.State?, zone: Zone): List<String> =
        if (s == null) listOf("${zone.title} isn't connected") else listOf(s.title, s.line).filter { it.isNotBlank() }
}

/**
 * Draws the touch spot: four corners and your apps in the middle, each corner a small pile of
 * pictures (stacked emoji, people, covers, the day) with a few words on its outer edge.
 */
class Landscape(
    private val density: Float, private val colors: Colors, private val clear: Boolean,
    /** Media as three tiles that each play and pause: only where they can be tapped. */
    private val mediaTiles: Boolean = false,
    private val clock: (Long) -> String,
) {
    class Colors(val panel: Int, val ink: Int, val accent: Int)

    private fun dp(v: Float) = v * density
    private val main = if (clear) Color.WHITE else colors.ink

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x73FFFFFF
        strokeWidth = dp(1.5f)
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
        setShadowLayer(dp(1.5f), 0f, 0f, 0x40000000)
    }
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.panel; alpha = 215 }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = main
        if (clear) setShadowLayer(dp(3f), 0f, dp(0.5f), 0xCC000000.toInt())
    }
    private val glyphs = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = main
        textAlign = Paint.Align.CENTER
        if (clear) setShadowLayer(dp(3f), 0f, dp(1f), 0x80000000.toInt())
    }
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { setShadowLayer(dp(2f), 0f, dp(1f), 0x66000000) }
    private val path = Path()
    private val places = PlaceArt()
    private val pillWords = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; isFakeBoldText = true }
    private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = 0xB3FFFFFF.toInt()
    }

    /** One corner's room: [l].. are its edges, outer ones on the [left] and [top] sides or opposite. */
    private inner class Corner(size: Float, val left: Boolean, val top: Boolean) {
        val half = size / 2
        val gap = dp(4f)
        val l = if (left) 0f else half + gap
        val r = if (left) half - gap else size
        val t = if (top) 0f else half + gap
        val b = if (top) half - gap else size
        /** From the outer edge inwards: 0 is the outer edge. */
        fun x(inward: Float) = if (left) l + inward else r - inward
        fun y(inward: Float) = if (top) t + inward else b - inward
    }

    fun draw(c: Canvas, size: Float, s: Scene, at: Long) {
        val hub = size * Quad.CENTRE
        val half = size / 2
        // Words only where there's room for them; the pictures take the rest.
        val rows = when {
            size < dp(150f) -> 0
            size < dp(200f) -> 1
            size < dp(250f) -> 2
            else -> 3
        }
        val corners = Quad.ZONES.mapIndexed { k, z -> z to Corner(size, k % 2 == 0, k < 2) }
        if (clear) {
            val end = dp(4f)
            c.drawLine(half, end, half, half - hub, line)
            c.drawLine(half, half + hub, half, size - end, line)
            c.drawLine(end, half, half - hub, half, line)
            c.drawLine(half + hub, half, size - end, half, line)
            c.drawCircle(half, half, hub, line)
        } else {
            path.reset()
            corners.forEach { (_, q) -> path.addRoundRect(q.l, q.t, q.r, q.b, dp(18f), dp(18f), Path.Direction.CW) }
            val hole = Path().apply { addCircle(half, half, hub + dp(4f), Path.Direction.CW) }
            path.op(hole, Path.Op.DIFFERENCE)
            c.drawPath(path, panel)
            c.drawCircle(half, half, hub, panel)
        }
        corners.forEach { (z, q) ->
            if (z == Zone.MEDIA && mediaTiles && s.tiles.isNotEmpty()) {
                s.tiles.forEach { (t, art) -> drawTile(c, size, t, art) }
                return@forEach
            }
            val text = when (z) {
                Zone.NOW -> Say.now(s.now, at)
                Zone.MOMMA -> Say.lines(s.momma, z)
                Zone.MEDIA -> Say.lines(s.media, z)
                // (The feeling has its words next to its face.)
                else -> emptyList()
            }.take(rows)
            val used = say(c, q, text, size)
            // The band between the words and the middle, where the pictures go.
            val from = used + (if (used > 0) dp(3f) else if (clear) 0f else dp(8f))
            val tall = q.b - q.t - from
            when (z) {
                Zone.NOW -> drawNow(c, q, from, tall, s)
                Zone.MOMMA -> drawMomma(c, q, from, tall, s, at)
                Zone.MEDIA -> drawMedia(c, q, from, tall, s)
                else -> drawFeeling(c, q, half, hub, s, at)
            }
            val lit = when (z) {
                Zone.NOW -> Say.waiting(s.now)
                Zone.MOMMA -> s.momma?.on == true
                Zone.MEDIA -> s.media?.on == true
                else -> false
            }
            if (lit) {
                fill.color = if (clear) Color.WHITE else colors.accent
                c.drawCircle(q.x(q.half * 0.94f), q.y(dp(7f)), dp(3.5f), fill)
            }
        }
        drawApps(c, half, hub, s.apps)
    }

    /** The words, along the corner's outer edge. Returns how much height they took. */
    private fun say(c: Canvas, q: Corner, lines: List<String>, size: Float): Float {
        if (lines.isEmpty()) return 0f
        val scale = (size / dp(264f)).coerceIn(0.85f, 1.25f)
        val pad = if (clear) dp(2f) else dp(9f)
        val wide = q.r - q.l - pad - dp(4f)
        val sizes = lines.indices.map { dp(if (it == 0) 13f else 11.5f) * scale }
        val steps = sizes.map { it * 1.22f }
        val total = steps.sum()
        var y = if (q.top) q.t + pad else q.b - pad - total
        lines.forEachIndexed { i, s ->
            words.textSize = sizes[i]
            words.isFakeBoldText = i == 0
            words.alpha = if (i == 0) 255 else 225
            val room = if (i == (if (q.top) 0 else lines.size - 1)) wide - dp(10f) else wide // the dot's place
            words.textAlign = if (q.left) Paint.Align.LEFT else Paint.Align.RIGHT
            c.drawText(fit(s, room), q.x(pad), y + sizes[i], words)
            y += steps[i]
        }
        return total + pad
    }

    /** [s] cut to [room] wide, as [p] is set now. */
    private fun fit(s: String, room: Float, p: Paint = words): String {
        if (p.measureText(s) <= room) return s
        var n = p.breakText(s, true, (room - p.measureText("…")).coerceAtLeast(0f), null)
        if (n > 0 && Character.isHighSurrogate(s[n - 1])) n-- // never half an emoji
        return s.take(n).trimEnd() + "…"
    }

    /** A symbol centred at ([x], [y]), [size] big. ▶ and ⏸ are drawn: some phones only have them as emoji in a coloured box. */
    private fun symbol(c: Canvas, s: String, x: Float, y: Float, size: Float, p: Paint = glyphs) {
        val g = s.removeSuffix("\uFE0E").removeSuffix("\uFE0F")
        val h = size * 0.38f
        if (g == "▶") {
            path.reset()
            path.moveTo(x - h * 0.7f, y - h)
            path.lineTo(x + h, y)
            path.lineTo(x - h * 0.7f, y + h)
            path.close()
            c.drawPath(path, p)
            return
        }
        if (g == "⏸") {
            c.drawRoundRect(x - h * 0.8f, y - h, x - h * 0.2f, y + h, h * 0.15f, h * 0.15f, p)
            c.drawRoundRect(x + h * 0.2f, y - h, x + h * 0.8f, y + h, h * 0.15f, h * 0.15f, p)
            return
        }
        p.textSize = size
        // Names' first letters and long signs stay inside their square.
        val w = p.measureText(s)
        if (w > size * 1.3f) p.textSize = size * size * 1.3f / w
        c.drawText(s, x, y - (p.ascent() + p.descent()) / 2, p)
    }

    // ---------------------------------------------------------------- Now: what, who, where

    /**
     * What's on, big, with the others behind it; across its foot a row that's always there: who's with you
     * from the outer edge (or that you're alone, or that it wasn't said), and where you are next to them.
     */
    private fun drawNow(c: Canvas, q: Corner, from: Float, tall: Float, s: Scene) {
        val on = s.now?.on
        val symbols = if (s.now == null) listOf("?") else on?.let { Say.emoji(it) } ?: listOf(Doing.GLYPH_NOTHING)
        val row = s.now != null
        val big = tall * (if (row) 0.66f else 0.74f)
        val mid = from + tall * (if (row) 0.65f else 0.46f)
        val step = big * 0.50f
        val rest = symbols.drop(1).take(2)
        val inner = big / 2 + dp(4f)
        for (k in rest.indices.reversed()) {
            symbol(c, rest[k], q.x(inner + step * (k + 1)), q.y(mid + big * 0.10f * (k + 1)), big * (0.80f - 0.12f * k))
        }
        symbol(c, symbols[0], q.x(inner), q.y(mid), big)
        if (!row) return

        val face = tall * 0.40f
        val y = q.y(from + face / 2)
        val edge = dp(2f)
        val gap = dp(3f)
        val wide = q.r - q.l - edge
        val high = face * 0.80f
        val place = on?.place ?: s.now?.lastPlace
        val asks = pillWidth(place, high)
        val with = on?.with.orEmpty()
        val lap = face * 0.74f
        // Everyone comes before the place's name, but its icon always has room.
        val fits = (((wide - high - gap - face) / lap).toInt() + 1).coerceAtLeast(2)
        val shown = if (with.size <= fits) with else with.take(fits - 1)
        val spots = maxOf(1, if (shown.size < with.size) shown.size + 1 else shown.size)
        if (with.isEmpty()) nobody(c, q.x(edge + face / 2), y, face / 2, on?.alone == true)
        // The first person on the outside, on top of the next.
        if (shown.size < with.size) more(c, q.x(edge + face / 2 + lap * shown.size), y, face / 2, with.size - shown.size)
        for (k in shown.indices.reversed()) {
            avatar(c, shown[k], s.photos[People.key(shown[k].name)], q.x(edge + face / 2 + lap * k), y, face / 2)
        }
        val used = edge + face + lap * (spots - 1) + gap
        placePill(c, place, on?.place != null, q.x(used), y, min(asks, q.r - q.l - used), high, q.left)
    }

    /** No one with you: ✕ when you said so, a faint "?" when it wasn't said. */
    private fun nobody(c: Canvas, x: Float, y: Float, r: Float, said: Boolean) {
        if (!said) return unsaid(c, x - r, y - r, x + r, y + r)
        rim.color = Color.WHITE
        c.drawCircle(x, y, r, rim)
        fill.color = NOBODY
        c.drawCircle(x, y, r - dp(1.5f), fill)
        val h = r * 0.34f
        cross.strokeWidth = r * 0.18f
        c.drawLine(x - h, y - h, x + h, y + h, cross)
        c.drawLine(x - h, y + h, x + h, y - h, cross)
    }

    /** A dashed, empty pill with "?": Now has no answer for this. */
    private fun unsaid(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        val h = b - t
        fill.color = 0x59000000
        c.drawRoundRect(l, t, r, b, h / 2, h / 2, fill)
        dashed.pathEffect = DashPathEffect(floatArrayOf(h * 0.16f, h * 0.12f), 0f)
        val e = dp(0.75f)
        c.drawRoundRect(l + e, t + e, r - e, b - e, h / 2, h / 2, dashed)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt(); textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        symbol(c, "?", (l + r) / 2, (t + b) / 2, h * 0.5f, p)
    }

    /** How wide the pill for [p] would like to be, [high] tall: its icon, and its name if there is one. */
    private fun pillWidth(p: Doing.Thing?, high: Float): Float {
        if (p == null || p.name.isBlank()) return high
        pillWords.textSize = high * 0.46f
        return high * 1.38f + pillWords.measureText(Places.short(p.name)) + dp(1f)
    }

    /** Where you are: an icon and its name. [now]: said for what's on; else only the last place said, fainter. */
    private fun placePill(c: Canvas, p: Doing.Thing?, now: Boolean, outer: Float, y: Float, wide: Float, high: Float, left: Boolean) {
        val named = p != null && p.name.isNotBlank()
        // Not even a few letters of room: the icon alone.
        val w = if (named && wide >= high * 2.1f) wide else high
        val l = if (left) outer else outer - w
        val r = l + w
        val t = y - high / 2
        val b = y + high / 2
        if (p == null) return unsaid(c, l, t, r, b)
        if (!now) c.saveLayerAlpha(l - dp(3f), t - dp(3f), r + dp(3f), b + dp(3f), 150)
        rim.color = Color.WHITE
        c.drawRoundRect(l, t, r, b, high / 2, high / 2, rim)
        val color = People.color(p.name)
        val e = dp(1.5f)
        fill.color = color
        c.drawRoundRect(l + e, t + e, r - e, b - e, high / 2, high / 2, fill)
        val x = l + high / 2
        if (p.emoji.isNotBlank()) {
            val own = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE; textAlign = Paint.Align.CENTER }
            symbol(c, p.emoji, x, y, high * 0.60f, own)
        } else {
            places.draw(c, p.name, x, y, high * 0.62f, Color.WHITE, color)
        }
        if (w > high) {
            pillWords.textSize = high * 0.46f
            val from = l + high * 0.96f
            c.drawText(fit(Places.short(p.name), r - high * 0.34f - from, pillWords), from, y - (pillWords.ascent() + pillWords.descent()) / 2, pillWords)
        }
        if (!now) c.restore()
    }

    /** A person: their picture in a circle with a white rim, or their emoji or initials on a colour. */
    private fun avatar(c: Canvas, p: Doing.Thing, photo: Bitmap?, x: Float, y: Float, r: Float, edge: Float = dp(1.5f)) {
        rim.color = Color.WHITE
        c.drawCircle(x, y, r, rim)
        val inside = r - edge
        if (photo != null) {
            round(c, photo, x, y, inside)
            return
        }
        fill.color = People.color(p.name)
        c.drawCircle(x, y, inside, fill)
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        val own = p.emoji.isNotBlank()
        symbol(c, if (own) p.emoji else People.initials(p.name), x, y, r * (if (own) 1.2f else 0.95f), t)
    }

    private fun more(c: Canvas, x: Float, y: Float, r: Float, n: Int) {
        rim.color = Color.WHITE
        c.drawCircle(x, y, r, rim)
        fill.color = 0xFF5F6368.toInt()
        c.drawCircle(x, y, r - dp(1.5f), fill)
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        symbol(c, "+$n", x, y, r * 0.8f, t)
    }

    private fun round(c: Canvas, b: Bitmap, x: Float, y: Float, r: Float) {
        val f = 2 * r / min(b.width, b.height)
        picture.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(f, f)
                postTranslate(x - b.width * f / 2, y - b.height * f / 2)
            })
        }
        c.drawCircle(x, y, r, picture)
        picture.shader = null
    }

    // ---------------------------------------------------------------- Media: covers

    private fun drawMedia(c: Canvas, q: Corner, from: Float, tall: Float, s: Scene) {
        val big = tall * 0.92f
        val small = big * 0.56f
        val pad = if (clear) 0f else dp(8f)
        // Recent ones peek out from behind what's playing.
        s.recent.take(2).withIndex().reversed().forEach { (k, b) ->
            val x = q.x(pad + big + small * (0.02f + 0.36f * k))
            cover(c, b, x, q.y(from + small / 2 + small * 0.12f * k), small)
        }
        val x = q.x(pad + big / 2)
        val y = q.y(from + big / 2)
        val art = s.cover
        val sign = s.media?.glyph?.ifBlank { null }
        if (art == null) {
            symbol(c, sign ?: "?", x, y, big * 0.66f)
            return
        }
        cover(c, art, x, y, big)
        if (sign == null) return
        val r = big * 0.17f
        val bx = q.x(pad + big * 0.18f) // clear of the middle circle
        val by = q.y(from + big * 0.84f)
        rim.color = colors.panel
        c.drawCircle(bx, by, r, rim)
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.ink; textAlign = Paint.Align.CENTER }
        symbol(c, sign, bx, by, r * 1.15f, t)
    }

    /** One of the three: its cover, what a tap does, and its title along the bottom (with its line while it plays). */
    private fun drawTile(c: Canvas, size: Float, t: Zones.Tile, art: Bitmap?) {
        val (left, top) = MediaArc.at(t.type) ?: return
        val side = size * MediaArc.SIDE
        val x = left * size + side / 2
        val y = top * size + side / 2
        val h = side / 2
        val r = side * 0.14f
        if (t.on) { // a ring round what's playing
            fill.color = colors.accent
            c.drawRoundRect(x - h, y - h, x + h, y + h, r, r, fill)
        }
        val inner = if (t.on) side - dp(5f) else side
        if (art != null) {
            cover(c, art, x, y, inner)
        } else {
            fill.color = colors.panel
            c.drawRoundRect(x - inner / 2, y - inner / 2, x + inner / 2, y + inner / 2, r, r, fill)
            val g = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.ink; textAlign = Paint.Align.CENTER; if (t.title.isNotBlank()) alpha = 90 }
            symbol(c, t.glyph.ifBlank { "♪" }, x, y, side * 0.5f, g)
            if (t.title.isBlank()) return // nothing to play yet: a tap opens its app
        }
        val lines = if (side < dp(44f)) emptyList() else listOf(t.title, if (t.on) t.line else "").filter { it.isNotBlank() }
        val text = (side * 0.125f).coerceAtLeast(dp(8.5f))
        val tall = if (lines.isEmpty()) 0f else text * 1.2f * lines.size + side * 0.05f
        if (lines.isNotEmpty()) {
            path.reset()
            path.addRoundRect(x - inner / 2, y - inner / 2, x + inner / 2, y + inner / 2, r, r, Path.Direction.CW)
            c.save()
            c.clipPath(path)
            fill.color = 0xB3000000.toInt()
            c.drawRect(x - h, y + inner / 2 - tall, x + h, y + inner / 2, fill)
            c.restore()
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = text }
            lines.forEachIndexed { i, s ->
                p.isFakeBoldText = i == 0
                val cut = TextUtils.ellipsize(s, p, inner - side * 0.12f, TextUtils.TruncateAt.END).toString()
                c.drawText(cut, x, y + inner / 2 - tall + text * (1.0f + 1.2f * i), p)
            }
        }
        val by = y - tall / 2
        fill.color = 0x99000000.toInt()
        c.drawCircle(x, by, side * 0.2f, fill)
        val sign = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        symbol(c, if (t.on) "⏸" else "▶", x, by, side * 0.26f, sign)
    }

    private fun cover(c: Canvas, b: Bitmap, x: Float, y: Float, side: Float) {
        val h = side / 2
        val r = side * 0.14f
        rim.color = Color.WHITE
        c.drawRoundRect(x - h, y - h, x + h, y + h, r, r, rim)
        val f = side / min(b.width, b.height)
        picture.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(f, f)
                postTranslate(x - b.width * f / 2, y - b.height * f / 2)
            })
        }
        val e = dp(1f)
        c.drawRoundRect(x - h + e, y - h + e, x + h - e, y + h - e, r, r, picture)
        picture.shader = null
    }

    // ---------------------------------------------------------------- Momma

    private fun drawMomma(c: Canvas, q: Corner, from: Float, tall: Float, s: Scene, at: Long) {
        momma(c, q, from, tall, s)
        // Low over her picture, clear of the words, the middle circle and the symbol next to a photo.
        val h = (tall * 0.26f).coerceIn(dp(13f), dp(30f))
        s.momma?.pills.orEmpty().forEachIndexed { k, p ->
            val inward = if (s.mommaPhoto != null) h * 0.8f + dp(2f) else tall * 0.80f + dp(4f) + h * 0.35f
            pill(c, p, q.x(inward + h * 1.75f * k), q.y(from + h * 0.62f), h, p.done(at))
        }
    }

    /** [p] as a capsule [h] tall around ([x], [y]). */
    private fun pill(c: Canvas, p: Zones.Pill, x: Float, y: Float, h: Float, done: Boolean) {
        val w = h * 0.8f // half its width
        rim.color = if (done) Color.WHITE else 0xFF9AA0A6.toInt()
        c.drawRoundRect(x - w, y - h / 2, x + w, y + h / 2, h / 2, h / 2, rim)
        val e = dp(1.25f)
        fill.color = if (done) 0xFF1FA64A.toInt() else 0xFF4A4D52.toInt()
        c.drawRoundRect(x - w + e, y - h / 2 + e, x + w - e, y + h / 2 - e, h / 2, h / 2, fill)
        fill.color = if (done) Color.WHITE else 0xFFA6ABB1.toInt()
        when (p.icon) {
            "video" -> { // a camera: its body, and the lens towards the right
                val u = h * 0.25f
                c.drawRoundRect(x - u * 1.65f, y - u, x + u * 0.65f, y + u, u * 0.45f, u * 0.45f, fill)
                path.reset()
                path.moveTo(x + u * 0.9f, y - u * 0.15f)
                path.lineTo(x + u * 1.75f, y - u * 0.8f)
                path.lineTo(x + u * 1.75f, y + u * 0.8f)
                path.lineTo(x + u * 0.9f, y + u * 0.15f)
                path.close()
                c.drawPath(path, fill)
            }
        }
    }

    private fun momma(c: Canvas, q: Corner, from: Float, tall: Float, s: Scene) {
        val sign = s.momma?.glyph?.ifBlank { null } ?: "?"
        val big = tall * 0.80f
        val photo = s.mommaPhoto
        if (photo == null) {
            symbol(c, sign, q.x(big / 2 + dp(6f)), q.y(from + tall * 0.48f), big * 0.9f)
            return
        }
        val x = q.x(big / 2 + dp(4f))
        val y = q.y(from + big / 2)
        rim.color = Color.WHITE
        c.drawCircle(x, y, big / 2, rim)
        round(c, photo, x, y, big / 2 - dp(1.5f))
        symbol(c, sign, q.x(big + dp(6f)), q.y(from + big * 0.24f), big * 0.46f)
    }

    // ---------------------------------------------------------------- Apps, in the middle

    /** The Apps ring as it is: up, right, down and left big, the ones between smaller. */
    private fun drawApps(c: Canvas, half: Float, hub: Float, apps: List<Bitmap?>) {
        for (i in 0 until Slot.SLOTS) {
            val a = Math.toRadians(i * 45.0)
            val main = i % 2 == 0
            val far = hub * (if (main) 0.60f else 0.73f)
            val x = half + far * sin(a).toFloat()
            val y = half - far * cos(a).toFloat()
            val b = apps.getOrNull(i)
            if (b == null) {
                glyphs.alpha = 130
                c.drawCircle(x, y, hub * 0.035f, glyphs)
                glyphs.alpha = 255
                continue
            }
            val side = 2 * half * APP * (if (main) 1f else 0.66f)
            val f = side / b.width
            c.save()
            c.translate(x - side / 2, y - side / 2)
            c.scale(f, f)
            c.drawBitmap(b, 0f, 0f, picture)
            c.restore()
        }
        glyphs.alpha = 190
        c.drawCircle(half, half, hub * 0.07f, glyphs)
        glyphs.alpha = 255
    }

    // ---------------------------------------------------------------- Feeling, and the day that led to it

    private fun drawFeeling(c: Canvas, q: Corner, half: Float, hub: Float, s: Scene, at: Long) {
        val size = half * 2
        val room = size >= dp(170f)
        val pad = if (clear) dp(1f) else dp(8f)
        val m = s.now?.mood
        val r = size * (if (room) 0.075f else 0.13f)
        // An old feeling fades: it says less about now.
        val alpha = if (m == null || at - m.at < STALE_MS) 255 else 150
        feeling(c, q.x(pad + r), q.y(pad + r), r, m?.emoji.orEmpty(), m?.face, alpha)
        val tags = m?.tags.orEmpty().filter { it.emoji.isNotBlank() }.take(if (room) 4 else 2)
        val edge = r * 2 + pad + dp(4f)
        if (!room) {
            tags.forEachIndexed { k, t -> symbol(c, t.emoji, q.x(edge + r * (0.4f + 0.8f * k)), q.y(pad + r * 0.6f), r * 0.8f) }
            return
        }
        // Its words' emoji along the top, its name under the face: the day needs the rest.
        tags.take(3).forEachIndexed { k, t -> symbol(c, t.emoji, q.x(edge + r * (0.35f + 0.72f * k)), q.y(pad + r * 0.5f), r * 0.82f) }
        val wide = size * 0.18f
        words.textAlign = Paint.Align.RIGHT
        words.isFakeBoldText = true
        words.alpha = 255
        words.textSize = r * 0.62f
        val name = m?.name?.ifBlank { null } ?: "How is it?"
        val w = words.measureText(name)
        if (w > wide) words.textSize *= maxOf(0.75f, wide / w)
        c.drawText(fit(name, wide), q.x(pad), q.y(pad + r * 2.62f), words)
        if (m != null) {
            words.isFakeBoldText = false
            words.alpha = 225
            words.textSize = r * 0.55f
            c.drawText(Say.ago(at - m.at), q.x(pad), q.y(pad + r * 3.25f), words)
        }
        drawDay(c, half, hub, s, at)
    }

    private fun feeling(c: Canvas, x: Float, y: Float, r: Float, emoji: String, n: Int?, alpha: Int) {
        if (emoji.isBlank()) return face(c, x, y, r * 0.9f, n, alpha)
        glyphs.alpha = alpha
        symbol(c, emoji, x, y, r * 1.8f)
        glyphs.alpha = 255
    }

    private class Arc(val r: Float, val from: Float, val fits: Int)

    /**
     * The day around the middle circle, clockwise like a clock: the outer arc first, then the inner one.
     * Each stretch is its activities in a pile, who was there, how it felt; a one-off event stands where it
     * happened, smaller, with who it was about and "…" when it has words.
     */
    private fun drawDay(c: Canvas, half: Float, hub: Float, s: Scene, at: Long) {
        val day = s.now?.day.orEmpty()
        val events = s.now?.events.orEmpty()
        if (day.isEmpty() && events.isEmpty()) return
        val size = half * 2
        val tall = size * 0.096f
        val step = size * 0.080f
        val label = size * 0.078f // the time an arc starts at
        val arcs = listOf(1, 0).map { k ->
            val r = hub + tall * 0.68f + tall * 1.22f * k
            val from = (label + step / 2) / r
            Arc(r, from, ((HALF_PI - tall * 0.42f / r - from) / (step / r)).toInt() + 1)
        }
        val sets = Day.fit(day, arcs.sumOf { it.fits }, at, events)
        var k = 0
        for (arc in arcs) {
            if (k >= sets.size) break
            val here = sets.subList(k, min(sets.size, k + arc.fits))
            k += here.size
            words.textAlign = Paint.Align.LEFT
            words.isFakeBoldText = false
            words.alpha = 215
            words.textSize = size * 0.034f
            c.drawText(clock(here[0].at), half + dp(4f), half - arc.r + words.textSize * 0.36f, words)
            val turn = step / arc.r
            if (here.size > 1) {
                c.drawArc(
                    half - arc.r, half - arc.r, half + arc.r, half + arc.r,
                    Math.toDegrees(arc.from.toDouble()).toFloat() - 90f, Math.toDegrees((turn * (here.size - 1)).toDouble()).toFloat(), false, line,
                )
            }
            here.forEachIndexed { i, d ->
                val a = arc.from + turn * i
                drawStretch(c, d, half + arc.r * sin(a), half - arc.r * cos(a), tall, s, at)
            }
        }
    }

    private fun drawStretch(c: Canvas, d: Doing.Stretch, x: Float, y: Float, tall: Float, s: Scene, at: Long) {
        // Longer ones a little bigger.
        val long = Day.length(d, at)
        val e = tall * (if (d.event) 0.56f else if (long < 20 * 60_000L) 0.62f else if (long < 90 * 60_000L) 0.72f else 0.84f)
        d.acts.getOrNull(1)?.let { symbol(c, it.symbol, x + e * 0.30f, y - tall * 0.16f, e * 0.72f) }
        symbol(c, d.acts[0].symbol, x - (if (d.acts.size > 1) e * 0.10f else 0f), y - tall * 0.04f, e)
        val r = tall * 0.21f
        d.with.take(3).withIndex().reversed().forEach { (k, p) ->
            avatar(c, p, s.photos[People.key(p.name)], x - tall * 0.22f + r * 1.25f * k, y + tall * 0.30f, r, dp(0.75f))
        }
        if (d.note) dots(c, x + tall * 0.27f, y + tall * 0.27f, tall * 0.15f)
        if (d.face != null || d.feel.isNotBlank()) feeling(c, x + tall * 0.30f, y - tall * 0.32f, tall * 0.19f, d.feel, d.face, 255)
    }

    /** "…" in a white bubble: there's a note. */
    private fun dots(c: Canvas, x: Float, y: Float, r: Float) {
        rim.color = Color.WHITE
        c.drawRoundRect(x - r * 1.35f, y - r * 0.8f, x + r * 1.35f, y + r * 0.8f, r * 0.8f, r * 0.8f, rim)
        fill.color = 0xFF333333.toInt()
        for (k in -1..1) c.drawCircle(x + k * r * 0.68f, y, r * 0.24f, fill)
    }

    /** Feeling [n], 1 to 5, from a frown to a smile; not known: just the eyes. */
    private fun face(c: Canvas, x: Float, y: Float, r: Float, n: Int?, alpha: Int) {
        val p = Paint(glyphs).apply { this.alpha = alpha; strokeWidth = r * 0.10f; strokeCap = Paint.Cap.ROUND }
        c.drawCircle(x - r * 0.36f, y - r * 0.2f, r * 0.11f, p)
        c.drawCircle(x + r * 0.36f, y - r * 0.2f, r * 0.11f, p)
        p.style = Paint.Style.STROKE
        c.drawCircle(x, y, r, p)
        if (n == null) return
        val bend = (n - 3) * r * 0.2f
        path.reset()
        path.moveTo(x - r * 0.42f, y + r * 0.36f - bend * 0.5f)
        path.quadTo(x, y + r * 0.36f + bend * 1.3f, x + r * 0.42f, y + r * 0.36f - bend * 0.5f)
        c.drawPath(path, p)
    }

    companion object {
        private const val NOBODY = 0xFF5F6368.toInt()
        private const val STALE_MS = 6 * 3600_000L
        private const val HALF_PI = (Math.PI / 2).toFloat()
        /** How big an app in the middle is, as a part of the spot's size. */
        const val APP = 0.12f
    }
}

/** The day's stretches, made to fit. Pure, unit-tested. */
object Day {
    /** An event counts as this long when there isn't room for everything: shorter stretches go before it. */
    private const val EVENT_MS = 20 * 60_000L

    fun length(d: Doing.Stretch, at: Long) = if (d.event) EVENT_MS else (d.to ?: at) - d.at

    /** An event, to stand among the stretches. */
    fun mark(e: Doing.Event) = Doing.Stretch(
        e.at, e.at, listOf(e.act ?: Doing.Thing("", Doing.GLYPH_NOTE)), e.with, event = true, note = e.note != null,
    )

    /** At most [n], in order: the same thing with the same people in a row is one; then the shortest go (never the latest, or
     * what's going on). [events] stand where they happened. */
    fun fit(day: List<Doing.Stretch>, n: Int, at: Long, events: List<Doing.Event> = emptyList()): List<Doing.Stretch> {
        if (n <= 0) return emptyList()
        val out = ArrayList<Doing.Stretch>()
        fun key(d: Doing.Stretch) = d.acts.map { it.name } to d.with.map { it.name }
        for (d in day) {
            val last = out.lastOrNull()
            if (last != null && key(last) == key(d)) {
                val felt = if (d.face != null) d else last
                out[out.size - 1] = Doing.Stretch(last.at, d.to, d.acts, d.with, felt.face, felt.feel)
            } else {
                out += d
            }
        }
        // (A stable sort: an event at the very start of a stretch comes after it.)
        val all = (out + events.map { mark(it) }).sortedBy { it.at }.toMutableList()
        while (all.size > n) {
            val goes = (0 until all.size - 1).filter { all[it].to != null }.minByOrNull { length(all[it], at) } ?: 0
            all.removeAt(goes)
        }
        return all
    }
}

/** People by name: Now says who's there, Flick has the pictures. Pure. */
object People {
    fun key(name: String) = name.trim().lowercase()

    /**
     * Whose picture to use for [name] among [have]: the same name, else the only one whose first
     * name it is ("Ana" for "Ana Lopez"). Two of them: neither, rather than the wrong face.
     */
    fun match(name: String, have: Collection<String>): String? {
        val k = key(name)
        if (k.isEmpty()) return null
        have.firstOrNull { key(it) == k }?.let { return it }
        return have.filter { key(it).substringBefore(' ') == k }.distinctBy { key(it) }.singleOrNull()
    }

    /** Two letters: "Ana Lopez" is AL; with one name only, its first two ("Ana": An), so fewer people look the same. */
    fun initials(name: String): String {
        val parts = name.trim().split(' ').filter { it.isNotBlank() }
        if (parts.size == 1) return parts[0].let { it.take(it.offsetByCodePoints(0, minOf(2, it.codePointCount(0, it.length)))) }.replaceFirstChar { it.uppercase() }
        return parts.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
    }

    /** Always the same colour for the same person, dark enough for white letters. */
    fun color(name: String): Int = COLORS[abs(key(name).hashCode() % COLORS.size)]

    private val COLORS = intArrayOf(
        0xFF3F6FB5.toInt(), 0xFFB5533F.toInt(), 0xFF2F8558.toInt(), 0xFF8A5BC0.toInt(),
        0xFFA8447A.toInt(), 0xFF1F7F8C.toInt(), 0xFF96691F.toInt(), 0xFF5A6B2B.toInt(),
    )
}
