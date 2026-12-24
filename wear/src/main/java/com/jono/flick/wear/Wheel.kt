package com.jono.flick.wear

import com.jono.flick.Doing
import com.jono.flick.Recognizer
import com.jono.flick.Recognizer.Pt
import com.jono.flick.Slot
import com.jono.flick.at
import kotlin.math.cos
import kotlin.math.sin

/**
 * The watch's wheel: one ring filling the round screen, always centred. Touch an item to pick it, or flick
 * from the middle; a turn after a group goes into it, and holding on a group opens it. The gestures are the
 * phone's [Recognizer]. Pure Kotlin, unit-tested; [WheelView] draws it and passes touches in.
 *
 * [radius] is the screen's, [dp] one dp, both in pixels.
 */
class Wheel(val radius: Float, private val dp: Float) {

    sealed class Out {
        object None : Out()
        /** Pointing at another item. */
        object Tick : Out()
        /** Another ring is showing (into a group, or back out). */
        object Ring : Out()
        class Answered(val answer: Doing.Answer, val name: String, val glyph: String) : Out()
    }

    val centre = Pt(radius, radius)
    val bubbleR = radius * 0.24f
    val ringR = radius - 3 * dp - bubbleR * GROW
    val hubR = ringR - bubbleR * GROW - 2 * dp

    private val geo = Recognizer.Geometry(
        minStroke = 24 * dp,
        minAfterTurn = 16 * dp,
        still = 7 * dp,
        dwellMs = 350,
        deadZone = 24 * dp,
    )
    private val slop = 12 * dp

    var ring: Doing.Ring? = null
        private set
    private var root = Slot.Folder("")
    /** A ring that arrived mid-touch: used once the finger is up. */
    private var waiting: Doing.Ring? = null

    /** The group showing (slot indexes from the first ring), empty for the first ring. */
    var path = listOf<Int>()
        private set

    private var rec: Recognizer? = null
    /** Added to touches so a flick can start anywhere in the middle and still measure from the centre. */
    private var shift = Pt(0f, 0f)
    /** A group opened under a finger that's still down: nothing is pointed at until it moves away. */
    private var held: Pt? = null
    private var finger = Pt(0f, 0f)

    val touching: Boolean get() = rec != null || held != null

    /** Now's ring, or null when there is none. */
    fun use(r: Doing.Ring?) {
        if (touching && r != null) { waiting = r; return }
        ring = r
        root = if (r == null) Slot.Folder("") else menu(r)
        path = emptyList()
        waiting = null
        rec = null
        held = null
    }

    private fun useWaiting() {
        val w = waiting ?: return
        // Not while a group is open: its items would change under you.
        if (path.isEmpty() && !touching) use(w)
    }

    fun slotAt(i: Int): Pt {
        val a = Math.toRadians(i * 45.0)
        return Pt(centre.x + ringR * sin(a).toFloat(), centre.y - ringR * cos(a).toFloat())
    }

    // ---------------------------------------------------------------- touches

    fun down(x: Float, y: Float, t: Long) {
        if (ring == null) return
        finger = Pt(x, y)
        held = null
        val middle = Recognizer.dist(centre, finger) <= hubR
        shift = if (middle) Pt(centre.x - x, centre.y - y) else Pt(0f, 0f)
        rec = Recognizer(folder(), geo, startShown = !middle).also { it.down(x + shift.x, y + shift.y, t, centre) }
    }

    fun move(x: Float, y: Float, t: Long): Out {
        finger = Pt(x, y)
        held?.let { h ->
            if (Recognizer.dist(h, finger) <= slop) return Out.None
            held = null
            shift = Pt(0f, 0f)
            rec = Recognizer(folder(), geo, startShown = true).also { it.down(x, y, t, centre) }
            return if (rec?.hovered != null) Out.Tick else Out.None
        }
        val r = rec ?: return Out.None
        val before = r.hover
        if (r.move(x + shift.x, y + shift.y, t)) return if (pointed()?.answer == null) Out.Ring else Out.None
        return if (r.hover != before && r.hovered != null) Out.Tick else Out.None
    }

    /** Call often while touching: holding still on a group opens it. */
    fun tick(t: Long): Out {
        val r = rec ?: return Out.None
        // Holding on an answer does nothing; lifting picks it.
        if (pointed()?.answer != null) return Out.None
        if (!r.tick(t) || r.levels.size == 1) return Out.None
        path = path + r.path
        rec = null
        held = finger
        return Out.Ring
    }

    fun up(x: Float, y: Float, t: Long): Out {
        if (held != null) {
            held = null
            return Out.None
        }
        val r = rec ?: return Out.None
        val res = r.up(x + shift.x, y + shift.y, t)
        rec = null
        val from = path
        val out = when (res) {
            is Recognizer.Result.Launch -> picked(from + res.path)
            is Recognizer.Result.Spot -> picked(from + res.path)
            is Recognizer.Result.Open -> picked(from + res.path).let {
                if (it === Out.None && res.path.isNotEmpty()) { path = from + res.path; Out.Ring } else it
            }
            is Recognizer.Result.Tap -> if (back()) Out.Ring else Out.None
            Recognizer.Result.Cancel -> Out.None
        }
        useWaiting()
        return out
    }

    fun cancel() {
        rec = null
        held = null
        useWaiting()
    }

    /** Out of a group; false when already at the first ring. */
    fun back(): Boolean {
        if (path.isEmpty()) return false
        path = path.dropLast(1)
        useWaiting()
        return true
    }

    private fun picked(full: List<Int>): Out {
        val al = Doing.along(root, full) ?: return Out.None
        val f = root.at(full.take(al.index + 1)) ?: return Out.None
        return Out.Answered(al.answer, f.name, f.glyph.orEmpty())
    }

    private fun folder(): Slot.Folder = root.at(path) ?: root

    // ---------------------------------------------------------------- what to draw

    /** The ring on screen and the slot pointed at in it (-1: none), following a flick into a group. */
    class Shown(val folder: Slot.Folder, val hover: Int, val nested: Boolean)

    fun shown(): Shown {
        val r = rec ?: return Shown(folder(), -1, path.isNotEmpty())
        val full = path + r.path
        val al = Doing.along(root, full)
        // A turn at the end of a flick on an answer: still that answer.
        if (al != null) return Shown(root.at(full.take(al.index)) ?: root, full[al.index], al.index > 0)
        return Shown(r.folder, if (r.hovered != null) r.hover else -1, full.isNotEmpty())
    }

    /** What lifting the finger now would pick or open. */
    fun pointed(): Slot.Folder? {
        val r = rec ?: return null
        val full = path + r.path
        Doing.along(root, full)?.let { return root.at(full.take(it.index + 1)) }
        return r.flickTarget().first as? Slot.Folder
    }

    /** The stroke so far, on screen; empty when the finger is just on an item. */
    fun trail(): List<Pt> = rec?.takeIf { !it.shown }?.trail?.map { Pt(it.x - shift.x, it.y - shift.y) }.orEmpty()

    companion object {
        /** How much an item grows when pointed at. */
        const val GROW = 1.1f

        /** Now's ring without "Add a note" (typing it needs the phone), and with no apps after an answer. */
        fun menu(r: Doing.Ring): Slot.Folder = Doing.menu(
            Doing.Ring(r.at, r.on, r.up, r.lock, r.groups, r.spare - Doing.Pick.NOTE), Slot.Folder(""),
        )

        /** Up's short label, inside its bubble. */
        fun verb(up: Doing.Up): String = when (up.tap) {
            "DONE" -> "Done"
            "RESUME" -> "Resume"
            "NEXT" -> "Next"
            else -> "Start"
        }

        /** [text] on at most [max] lines no wider than [width]; what doesn't fit ends in "…". */
        fun wrap(text: String, width: Float, max: Int, measure: (String) -> Float): List<String> {
            fun cut(s: String): String {
                if (measure(s) <= width) return s
                var e = s.length
                while (e > 0 && measure(s.take(e).trimEnd() + "…") > width) e = s.offsetByCodePoints(e, -1)
                return s.take(e).trimEnd() + "…"
            }
            val words = text.split(' ').filter { it.isNotEmpty() }
            val out = mutableListOf<String>()
            var k = 0
            while (k < words.size) {
                if (out.size == max - 1) {
                    out += cut(words.drop(k).joinToString(" "))
                    break
                }
                var line = words[k++]
                while (k < words.size && measure(line + " " + words[k]) <= width) line += " " + words[k++]
                out += cut(line)
            }
            return out
        }
    }
}
