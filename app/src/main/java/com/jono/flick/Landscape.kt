package com.jono.flick

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.text.TextPaint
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
    val momma: Zones.State? = null,
    val mommaPhoto: Bitmap? = null,
    /** What you opened last (apps, people, links), newest first. */
    val apps: List<Bitmap> = emptyList(),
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
     * how long and where, then the planned step.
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
            listOfNotNull(on.since.takeIf { it > 0 }?.let { ago(at - it) }, on.place?.label, on.context?.label)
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
 * Draws the touch spot: four corners and the feeling in the middle, each corner a small pile of
 * pictures (stacked emoji, people, covers, apps) with a few words on its outer edge.
 */
class Landscape(private val density: Float, private val colors: Colors, private val clear: Boolean) {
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
            val text = when (z) {
                Zone.NOW -> Say.now(s.now, at)
                Zone.MOMMA -> Say.lines(s.momma, z)
                Zone.MEDIA -> Say.lines(s.media, z)
                else -> emptyList()
            }.take(rows)
            val used = say(c, q, text, size)
            // The band between the words and the middle, where the pictures go.
            val from = used + (if (used > 0) dp(3f) else if (clear) 0f else dp(8f))
            val tall = q.b - q.t - from
            when (z) {
                Zone.NOW -> drawNow(c, q, from, tall, s)
                Zone.MOMMA -> drawMomma(c, q, from, tall, s)
                Zone.MEDIA -> drawMedia(c, q, from, tall, s)
                else -> drawApps(c, q, from, tall, s)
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
        drawFeeling(c, half, hub, s.now, at)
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

    /** [s] cut to [room] wide, as [words] is set now. */
    private fun fit(s: String, room: Float): String {
        if (words.measureText(s) <= room) return s
        var n = words.breakText(s, true, (room - words.measureText("…")).coerceAtLeast(0f), null)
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

    private fun drawNow(c: Canvas, q: Corner, from: Float, tall: Float, s: Scene) {
        val on = s.now?.on
        val symbols = if (s.now == null) listOf("?") else on?.let { Say.emoji(it) } ?: listOf(Doing.GLYPH_NOTHING)
        val with = on?.with.orEmpty()
        // The main activity big, the others behind it, further in; people across the front of them.
        val face = tall * 0.40f
        val big = if (with.isEmpty()) tall * 0.74f else tall * 0.74f
        val mid = from + tall * (if (with.isEmpty()) 0.46f else 0.62f)
        val step = big * 0.56f
        val rest = symbols.drop(1).take(2)
        val inner = big / 2 + dp(4f)
        for (k in rest.indices.reversed()) {
            symbol(c, rest[k], q.x(inner + step * (k + 1)), q.y(mid + big * 0.10f * (k + 1)), big * (0.80f - 0.12f * k))
        }
        symbol(c, symbols[0], q.x(inner), q.y(mid), big)
        if (with.isEmpty()) return
        val lap = face * 0.74f
        val room = q.r - q.l - face - dp(4f)
        val fits = (room / lap).toInt() + 1
        val shown = if (with.size <= fits) with else with.take(fits - 1)
        val y = q.y(from + face / 2)
        // The first person on the outside, on top of the next.
        if (shown.size < with.size) more(c, q.x(face / 2 + dp(2f) + lap * shown.size), y, face / 2, with.size - shown.size)
        for (k in shown.indices.reversed()) {
            avatar(c, shown[k], s.photos[People.key(shown[k].name)], q.x(face / 2 + dp(2f) + lap * k), y, face / 2)
        }
    }

    /** A person: their picture in a circle with a white rim, or their emoji or initials on a colour. */
    private fun avatar(c: Canvas, p: Doing.Thing, photo: Bitmap?, x: Float, y: Float, r: Float) {
        rim.color = Color.WHITE
        c.drawCircle(x, y, r, rim)
        val inside = r - dp(1.5f)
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
        val bx = q.x(pad + big * 0.84f)
        val by = q.y(from + big * 0.84f)
        rim.color = colors.panel
        c.drawCircle(bx, by, r, rim)
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.ink; textAlign = Paint.Align.CENTER }
        symbol(c, sign, bx, by, r * 1.15f, t)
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

    private fun drawMomma(c: Canvas, q: Corner, from: Float, tall: Float, s: Scene) {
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

    // ---------------------------------------------------------------- Apps: what you opened last

    /** Where each app goes: distance in from the outer edges and size, as parts of the corner. */
    private val spots = listOf(
        floatArrayOf(0.24f, 0.25f, 0.44f), floatArrayOf(0.60f, 0.20f, 0.33f), floatArrayOf(0.21f, 0.63f, 0.33f),
        floatArrayOf(0.55f, 0.52f, 0.32f), floatArrayOf(0.88f, 0.17f, 0.23f), floatArrayOf(0.18f, 0.89f, 0.23f),
    )

    private fun drawApps(c: Canvas, q: Corner, from: Float, tall: Float, s: Scene) {
        val pad = if (clear) 0f else dp(3f)
        if (s.apps.isEmpty()) {
            // Flick's own symbol: eight directions around a centre.
            val x = q.x(q.half * 0.5f)
            val y = q.y(q.half * 0.45f)
            glyphs.strokeWidth = dp(2.5f)
            c.drawCircle(x, y, q.half * 0.07f, glyphs)
            for (i in 0 until Slot.SLOTS) {
                val a = Math.toRadians(i * 45.0)
                val dx = sin(a).toFloat() * q.half
                val dy = -cos(a).toFloat() * q.half
                c.drawLine(x + dx * 0.17f, y + dy * 0.17f, x + dx * 0.26f, y + dy * 0.26f, glyphs)
            }
            return
        }
        s.apps.take(spots.size).withIndex().reversed().forEach { (k, b) ->
            val (x, y, z) = spots[k]
            val side = z * q.half
            val cx = q.x(pad + x * (q.half - pad))
            val cy = q.y(pad + y * (q.half - pad))
            picture.setShadowLayer(dp(2f), 0f, dp(1f), 0x66000000)
            val f = side / b.width
            c.save()
            c.translate(cx - side / 2, cy - side / 2)
            c.scale(f, f)
            c.drawBitmap(b, 0f, 0f, picture)
            c.restore()
            picture.clearShadowLayer()
        }
    }

    // ---------------------------------------------------------------- Feeling, in the middle

    private fun drawFeeling(c: Canvas, half: Float, hub: Float, ring: Doing.Ring?, at: Long) {
        val m = ring?.mood
        val text = hub > dp(34f)
        val y = if (text) half - hub * 0.22f else half
        val r = hub * (if (text) 0.50f else 0.62f)
        // An old feeling fades: it says less about now.
        val fresh = m != null && at - m.at < STALE_MS
        val a = if (m == null || fresh) 255 else 150
        if (m != null && m.emoji.isNotBlank()) {
            glyphs.alpha = a
            symbol(c, m.emoji, half, y, r * 1.9f)
            glyphs.alpha = 255
        } else {
            face(c, half, y, r, m?.face, a)
        }
        if (text) {
            words.textAlign = Paint.Align.CENTER
            words.isFakeBoldText = true
            words.alpha = 255
            val name = m?.name?.ifBlank { null } ?: if (m == null) "How is it?" else ""
            words.textSize = hub * 0.25f
            c.drawText(fit(name, chord(hub, hub * 0.48f)), half, half + hub * 0.55f, words)
            if (m != null) {
                words.isFakeBoldText = false
                words.textSize = hub * 0.21f
                c.drawText(Say.ago(at - m.at), half, half + hub * 0.80f, words)
            }
        }
        // The words chosen with it, along the top of the circle.
        val tags = m?.tags.orEmpty().filter { it.emoji.isNotBlank() }.take(5)
        tags.forEachIndexed { k, t ->
            val turn = Math.toRadians((k - (tags.size - 1) / 2.0) * 34)
            symbol(c, t.emoji, half + hub * sin(turn).toFloat(), half - hub * cos(turn).toFloat(), hub * 0.38f)
        }
    }

    /** How wide the circle of radius [r] is [dy] from its middle, less a little. */
    private fun chord(r: Float, dy: Float) = 2 * sqrt((r * r - dy * dy).coerceAtLeast(0f)) - dp(6f)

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

    private companion object {
        const val STALE_MS = 6 * 3600_000L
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

    fun initials(name: String): String =
        name.trim().split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }

    /** Always the same colour for the same person, dark enough for white letters. */
    fun color(name: String): Int = COLORS[abs(key(name).hashCode() % COLORS.size)]

    private val COLORS = intArrayOf(
        0xFF3F6FB5.toInt(), 0xFFB5533F.toInt(), 0xFF2F8558.toInt(), 0xFF8A5BC0.toInt(),
        0xFFA8447A.toInt(), 0xFF1F7F8C.toInt(), 0xFF96691F.toInt(), 0xFF5A6B2B.toInt(),
    )
}
