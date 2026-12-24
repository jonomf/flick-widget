package com.jono.flick.wear

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.jono.flick.Doing
import com.jono.flick.Slot
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Draws the [Wheel] and passes touches to it. The middle says what's on, or what you're pointing at. */
@SuppressLint("ViewConstructor")
class WheelView(
    context: Context,
    private val clock: (Long) -> String,
    private val onAnswer: (Doing.Answer, String, String) -> Unit,
) : View(context) {

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private var wheel: Wheel? = null
    private var ring: Doing.Ring? = null

    /** Said in the middle instead of the wheel, while there's no ring or after an answer. */
    private class Message(val glyph: String, val text: String)
    private var message: Message? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    /** True once there's a ring to show. */
    val hasRing: Boolean get() = ring != null

    fun use(r: Doing.Ring?) {
        ring = r
        wheel?.use(r)
        invalidate()
    }

    /** Shows [msg] and nothing else; null goes back to the wheel. */
    fun say(glyph: String, msg: String?) {
        message = msg?.let { Message(glyph, it) }
        invalidate()
    }

    fun back(): Boolean = (wheel?.back() ?: false).also { if (it) invalidate() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        wheel = Wheel(min(w, h) / 2f, d).also { it.use(ring) }
    }

    // ---------------------------------------------------------------- touch

    private val ticker = object : Runnable {
        override fun run() {
            val w = wheel ?: return
            handle(w.tick(android.os.SystemClock.uptimeMillis()))
            if (w.touching) postDelayed(this, 30)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val w = wheel ?: return true
        if (message != null) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                w.down(e.x, e.y, e.eventTime)
                removeCallbacks(ticker)
                postDelayed(ticker, 30)
            }
            MotionEvent.ACTION_MOVE -> {
                for (h in 0 until e.historySize) {
                    handle(w.move(e.getHistoricalX(h), e.getHistoricalY(h), e.getHistoricalEventTime(h)))
                }
                handle(w.move(e.x, e.y, e.eventTime))
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(ticker)
                handle(w.up(e.x, e.y, e.eventTime))
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(ticker)
                w.cancel()
            }
        }
        invalidate()
        return true
    }

    private fun handle(o: Wheel.Out) {
        when (o) {
            Wheel.Out.None -> return
            Wheel.Out.Tick -> performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            Wheel.Out.Ring -> performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            is Wheel.Out.Answered -> onAnswer(o.answer, o.name, o.glyph)
        }
        invalidate()
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        val w = wheel ?: return
        message?.let {
            drawMessage(c, w, it)
            return
        }
        val r = w.ring ?: return
        val s = w.shown()
        drawSpokes(c, w)
        for (i in 0 until Slot.SLOTS) {
            (s.folder.slots[i] as? Slot.Folder)?.let { drawItem(c, w, r, it, i, i == s.hover) }
        }
        drawTrail(c, w)
        val p = w.pointed()
        when {
            p != null -> drawLines(c, w, wrapped(p.name, w, 3, dp(14f), true), WHITE)
            s.nested -> drawLines(c, w, wrapped("‹ " + s.folder.name, w, 2, dp(14f), true), ACCENT)
            else -> drawOn(c, w, r)
        }
    }

    private fun drawSpokes(c: Canvas, w: Wheel) {
        line.color = SPOKE
        line.strokeWidth = dp(1f)
        for (k in 0 until Slot.SLOTS) {
            val a = Math.toRadians(k * 45.0 - 22.5)
            val sx = sin(a).toFloat()
            val cy = cos(a).toFloat()
            c.drawLine(
                w.centre.x + w.hubR * sx, w.centre.y - w.hubR * cy,
                w.centre.x + w.radius * sx, w.centre.y - w.radius * cy, line,
            )
        }
    }

    private fun drawItem(c: Canvas, w: Wheel, r: Doing.Ring, f: Slot.Folder, i: Int, on: Boolean) {
        val p = w.slotAt(i)
        val rad = if (on) w.bubbleR * Wheel.GROW else w.bubbleR
        val up = f.answer?.pick == Doing.Pick.UP
        fill.color = if (up) (if (on) WHITE else ACCENT) else if (on) SURFACE_ON else SURFACE
        c.drawCircle(p.x, p.y, rad, fill)
        val ink = if (up) INK else WHITE
        // A group: a faint dot towards each of its activities.
        if (f.answer == null) {
            fill.color = DOT
            for (k in 0 until Slot.SLOTS) if (f.slots[k] != null) {
                val a = Math.toRadians(k * 45.0)
                val q = rad - dp(3.5f)
                c.drawCircle(p.x + q * sin(a).toFloat(), p.y - q * cos(a).toFloat(), dp(1.3f), fill)
            }
        }
        val label = when {
            up -> r.up?.let { Wheel.verb(it) }.orEmpty()
            f.answer?.pick == Doing.Pick.NOTHING -> "Nothing"
            else -> f.name
        }
        style(ink, w.bubbleR * 0.78f, true)
        c.drawText(f.glyph.orEmpty(), p.x, p.y + w.bubbleR * 0.12f, text)
        style(ink, dp(9f), false)
        val fit = Wheel.wrap(label.replace(' ', '\u00A0'), w.bubbleR * 1.62f, 1) { text.measureText(it) }
        c.drawText(fit.firstOrNull().orEmpty(), p.x, p.y + w.bubbleR * 0.56f, text)
    }

    private fun drawTrail(c: Canvas, w: Wheel) {
        val t = w.trail()
        if (t.size < 2) return
        val path = Path()
        t.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
        line.color = TRAIL
        line.strokeWidth = dp(4f)
        c.drawPath(path, line)
    }

    private class Line(val s: String, val size: Float, val bold: Boolean, val color: Int)

    /** The middle at rest: what's on and since when, and the step planned next (what Up is about). */
    private fun drawOn(c: Canvas, w: Wheel, r: Doing.Ring) {
        val out = mutableListOf<Line>()
        val on = r.on
        if (on == null) {
            out += Line("Nothing on", dp(13f), true, WHITE)
        } else {
            out += one(listOf(on.emoji, on.name).filter { it.isNotBlank() }.joinToString(" "), w, dp(14f), true, WHITE)
            if (on.since > 0) out += one("since " + clock(on.since), w, dp(11f), false, SUB)
        }
        r.up?.let { out += one("▴ " + it.title.ifBlank { "Planned step" }, w, dp(11f), false, ACCENT) }
        drawLines(c, w, out)
    }

    private fun one(s: String, w: Wheel, size: Float, bold: Boolean, color: Int): Line {
        style(color, size, bold)
        return Line(Wheel.wrap(s, w.hubR * 1.8f, 1) { text.measureText(it) }.firstOrNull().orEmpty(), size, bold, color)
    }

    private fun wrapped(s: String, w: Wheel, max: Int, size: Float, bold: Boolean): List<Line> {
        style(WHITE, size, bold)
        return Wheel.wrap(s, w.hubR * 1.75f, max) { text.measureText(it) }.map { Line(it, size, bold, WHITE) }
    }

    private fun drawLines(c: Canvas, w: Wheel, lines: List<Line>, color: Int? = null) {
        val gap = 1.2f
        var y = w.centre.y - lines.sumOf { (it.size * gap).toDouble() }.toFloat() / 2
        for (l in lines) {
            style(color ?: l.color, l.size, l.bold)
            c.drawText(l.s, w.centre.x, y + l.size * 0.95f, text)
            y += l.size * gap
        }
    }

    private fun drawMessage(c: Canvas, w: Wheel, m: Message) {
        style(ACCENT, dp(34f), true)
        if (m.glyph.isNotEmpty()) c.drawText(m.glyph, w.centre.x, w.centre.y - dp(16f), text)
        style(WHITE, dp(15f), false)
        val lines = Wheel.wrap(m.text, w.radius * 1.55f, 4) { text.measureText(it) }
        var y = if (m.glyph.isNotEmpty()) w.centre.y + dp(14f) else w.centre.y - (lines.size - 1) * dp(9.5f) + dp(5f)
        for (l in lines) {
            c.drawText(l, w.centre.x, y, text)
            y += dp(19f)
        }
    }

    private fun style(color: Int, size: Float, bold: Boolean) {
        text.color = color
        text.textSize = size
        text.isFakeBoldText = bold
    }

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val INK = 0xFF0B1D36.toInt()
        const val SUB = 0xFFB4BAC4.toInt()
        const val ACCENT = 0xFFA8C7FA.toInt()
        const val SURFACE = 0xFF262A31.toInt()
        const val SURFACE_ON = 0xFF3D5A8C.toInt()
        const val DOT = 0xFF8E96A3.toInt()
        const val SPOKE = 0xFF1B1E23.toInt()
        const val TRAIL = 0x70A8C7FA.toInt()
    }
}
