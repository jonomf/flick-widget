package com.jono.flick

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextUtils
import android.text.TextPaint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Full-screen, see-through view that draws the radial menu and turns touches into choices.
 *
 * States:
 * - ARMED: just opened from the widget. Nothing shown but a faint marker on the widget. A flick
 *   anywhere starts a gesture; a plain tap shows the menu ring.
 * - GESTURE: finger down. Flicks draw only the trail and the item being pointed at; holding still
 *   shows the ring.
 * - RING: a ring is on screen waiting for a tap (after a tap, or lifting on a folder). Tap an item,
 *   or flick from anywhere; tap outside to close; tap the centre to go back up a level.
 * - RESULT: practice mode only, shows what was picked for a moment.
 */
@SuppressLint("ViewConstructor")
class FlickView(
    context: Context,
    private var root: Slot.Folder,
    private val listener: Listener,
    /** Assign mode (the app drawer): a stroke picks a spot to put [carry] in, instead of launching. */
    private val assign: Boolean = false,
) : View(context) {

    interface Listener {
        fun onLaunch(app: Slot, route: List<String>, x: Float, y: Float) {}
        fun onClose()
        /** Assign mode: the spot chosen (folder indexes, then the slot index). */
        fun onAssign(path: List<Int>) {}
        /** Normal mode: a stroke ended on an empty spot. Return true to handle it (offer to map it). */
        fun onEmptySpot(path: List<Int>): Boolean = false
        /** The ring appeared or went away (to blank the widget under it). */
        fun onRingShown(shown: Boolean) {}
        /** A picker is about to cover the overlay: don't close when it does. */
        fun keepOpen(on: Boolean) {}
        /** Dropped on the Settings zone: open Flick's settings (the stroke itself is ignored). */
        fun onOpenSettings() {}
        /** An answer to "what are you doing?" (or a feeling) was picked at [at] (ms): send it to Now. */
        fun onAnswer(a: Doing.Answer, at: Long) {}
    }

    /** Assign mode: the app being placed, drawn under the finger. */
    var carry: Slot? = null

    /** Stop the auto-close and hold timers (something else is on screen now). */
    fun idle() {
        removeCallbacks(autoRing)
        removeCallbacks(timeout)
        removeCallbacks(ticker)
    }

    fun useMenu(m: Slot.Folder) {
        root = m
        Icons.clearRing()
        warmIcons()
        invalidate()
    }

    // ---------------------------------------------------------------- what are you doing?
    // With Now's ring (Doing.kt): first ring = what you're doing, then the apps (this menu), then
    // optionally five faces. Rings after the first open where the first touch began ([firstTouch]).

    private enum class Phase { DOING, APPS, FEEL }
    private var phase = Phase.APPS
    private var doingRing: Doing.Ring? = null
    private var doingRoot: Slot.Folder? = null
    private val feelRoot by lazy { Doing.feelMenu(day = feelOnly) }
    private var firstTouch: Recognizer.Pt? = null
    /** An answer went to Now in this opening (so a feeling may follow). */
    private var answered: Doing.Answer? = null
    /** Feel ring over an app just opened: its name, for the centre. */
    private var openedName: String? = null

    /** Shown over the lock screen (step titles only if Now allows). Set before [useDoing]. */
    var overLock = false

    /** The folder of apps that comes after the doing ring: the top, or a folder tapped on the widget. */
    private var appsPath = listOf<Int>()
    private fun appsFolder(): Slot.Folder = root.at(appsPath) ?: root

    /** Now's ring to ask first (then the apps, from the folder at [then]), or null for apps first (as without Now). */
    fun useDoing(ring: Doing.Ring?, then: List<Int> = emptyList()) {
        appsPath = if (root.at(then) != null) then else emptyList()
        doingRing = ring
        doingRoot = ring?.let { Doing.menu(it, appsFolder(), overLock, Store.wheel(context, Zone.NOW)) }
        phase = if (doingRoot != null) Phase.DOING else Phase.APPS
        firstTouch = null
        answered = null
    }

    // ---------------------------------------------------------------- zones (Zones.kt)

    /** Another app's ring ([root]): nothing to rearrange or fill; [hub] is what its centre says. */
    private var hub: List<String>? = null
    private val fixed: Boolean get() = hub != null && wheel == null

    /** The "everything" ring: the zones as folders of one ring. */
    private var mixed = false

    fun useFixed(hubLines: List<String>) {
        hub = hubLines
        outerLevels = 0
    }

    /** An editable wheel (Wheels.kt): works like the apps ring, but saved as that zone's own. */
    private var wheel: Zone? = null

    fun useWheel(z: Zone, hubLines: List<String>) {
        wheel = z
        hub = hubLines
        outerLevels = 0
    }

    /** Fresh words from its app while the wheel is open and untouched. */
    fun updateWheel(m: Slot.Folder, hubLines: List<String>) {
        if (wheel == null) return
        val idleRing = mode == Mode.RING && ringPath.isEmpty() && undoRemove == null
        if (mode != Mode.ARMED && !idleRing) return
        root = m
        hub = hubLines
        if (idleRing) ringFolder = m
        warmIcons()
        invalidate()
    }

    /** The feeling ring by itself, about what's on now. */
    private var feelOnly = false

    fun useFeelOnly() {
        feelOnly = true
        phase = Phase.FEEL
    }

    fun useEverything(menu: Slot.Folder, ring: Doing.Ring?) {
        mixed = true
        doingRing = ring
        doingRoot = menu
        phase = Phase.DOING
    }

    /** A fresh ring from Now while open: use it if nothing has been picked or started yet. */
    fun updateDoing(ring: Doing.Ring) {
        val old = doingRoot ?: return
        if (mixed) return // built from several apps' rings; the next opening has it
        if (phase != Phase.DOING) return
        val idleRing = mode == Mode.RING && ringFolder === old
        if (mode != Mode.ARMED && !idleRing) return
        doingRing = ring
        val fresh = Doing.menu(ring, appsFolder(), overLock, Store.wheel(context, Zone.NOW))
        doingRoot = fresh
        if (idleRing) ringFolder = fresh
        invalidate()
    }

    /** After an app opens: whether to offer the feeling ring over it. */
    val wantsFeel: Boolean get() = answered.let { it != null && !it.pick.opens && it.pick != Doing.Pick.FEEL }

    /** Where the rings after the first go (view coordinates). */
    val ringAnchor: Recognizer.Pt get() = firstTouch ?: anchor

    /** Opens the feeling ring by itself at [at] (over an app just opened). */
    fun openFeel(at: Recognizer.Pt, opened: String?) {
        anchor = at
        anchorSet = true
        firstTouch = at
        openedName = opened
        phase = Phase.FEEL
        if (revealWanted) post { reveal() }
        showRing(feelRoot, at, emptyList())
    }

    private fun phaseRoot(): Slot.Folder = when (phase) {
        Phase.DOING -> doingRoot ?: root
        Phase.FEEL -> feelRoot
        Phase.APPS -> root
    }

    /** Where the next ring goes: the first touch, else where the stroke ended. */
    private fun nextAt(end: Recognizer.Pt): Recognizer.Pt {
        val p = Doing.nextRingAt(firstTouch?.let { Doing.P(it.x, it.y) }, Doing.P(end.x, end.y))
        return Recognizer.Pt(p.x, p.y)
    }

    private val doingHubR by lazy { dp(42f) }

    /** Assign mode: start a stroke at ([x], [y]) without a touch-down (the drawer saw the down). */
    fun beginAt(x: Float, y: Float, t: Long) {
        removeCallbacks(timeout)
        removeCallbacks(autoRing)
        mode = Mode.ARMED
        startGesture(x, y, t)
    }

    /**
     * Touch-spot mode (the floating spot): the stroke starts on the spot, so there's no armed
     * state. A plain tap shows the ring there; a stroke that goes nowhere closes.
     */
    var spotMode = false

    /** On the lock screen: pick only (no rearranging, no filling empty spots). */
    var locked = false

    /** Touch spot: a finger just landed on the spot at [spot] (its centre); start drawing now. */
    fun beginFromSpot(spot: Recognizer.Pt, x: Float, y: Float, t: Long) {
        anchor = spot
        anchorSet = true
        revealed = true
        alpha = 1f
        beginAt(x, y, t)
        invalidate()
    }

    private enum class Mode { ARMED, GESTURE, RING, RESULT, DRAG }

    /** Something is still on screen that wants the layer (a ring to tap, a drag, a message). */
    val busy: Boolean get() = mode == Mode.RING || mode == Mode.DRAG || mode == Mode.RESULT

    // DRAG state (ring open by tap: press an item and move it to rearrange).
    private var pressItem = -1            // slot index pressed in the ring, before it moves
    private var pressAt = Recognizer.Pt(0f, 0f)
    private var dragFrom = listOf<Int>()  // full path of the item being moved
    private var dragItem: Slot? = null
    private var dragAt = Recognizer.Pt(0f, 0f)
    private var dragHover = NONE          // slot index under the finger, HUB, or NONE
    private var dragHoverSince = 0L
    private val slop by lazy { dp(12f) }
    private var lastRingShown = false

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private val geo = Recognizer.Geometry(
        minStroke = dp(36f),
        minAfterTurn = dp(22f),
        still = dp(9f),
        dwellMs = Store.dwellMs(context),
    )
    private val haptics = Store.haptics(context)
    private val dotStyle = Store.dotStyle(context)

    private val ringR = dp(96f)
    private val bubbleR = dp(28f)
    private val iconSize = dp(40f)
    private val hubR = dp(30f)

    private var mode = Mode.ARMED
    private var anchor = Recognizer.Pt(0f, 0f)

    // RING state: which folder is shown, where, and how we got to it.
    private var ringFolder: Slot.Folder = root
    private var ringAt = Recognizer.Pt(0f, 0f)
    private var ringPath = listOf<Int>()

    // GESTURE state.
    private var rec: Recognizer? = null
    private var gestureBase = listOf<Int>()
    private var gestureFrom = Mode.ARMED
    private var startedOutside = false
    private var lastHover = -1
    private var lastLevels = 1

    private var resultText = ""

    // ---------------------------------------------------------------- paints

    private val accent = context.getColor(R.color.accent_text)
    private val surface = context.getColor(R.color.widget_bg)
    private val onSurface = context.getColor(R.color.widget_text)
    private val highlight = context.getColor(R.color.btn_bg)

    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(5f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = accent
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(12f)
        textAlign = Paint.Align.CENTER
        color = onSurface
    }
    private val bigText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(18f)
        textAlign = Paint.Align.CENTER
        color = onSurface
        isFakeBoldText = true
    }

    // ---------------------------------------------------------------- setup

    /** Where the widget is (centre, in this view's coordinates). */
    fun arm(at: Recognizer.Pt) {
        anchor = at
        anchorSet = true
        if (phase == Phase.DOING) firstTouch = null
        if (revealWanted) post { reveal() }
        mode = Mode.ARMED
        rec = null
        invalidate()
        scheduleTimeout(4500)
        // No flick yet after a moment: show the ring on the widget.
        removeCallbacks(autoRing)
        removeCallbacks(preBlank)
        val delay = Store.ringDelayMs(context)
        if (!assign && delay > 0) {
            postDelayed(autoRing, delay)
            // Start fading the widget's buttons a little early, so they're gone as the ring appears.
            postDelayed(preBlank, max(0L, delay - 250L))
        }
    }

    private var preBlanked = false
    private val preBlank = Runnable {
        if (mode == Mode.ARMED) {
            preBlanked = true
            invalidate()
        }
    }

    private val autoRing = Runnable { if (mode == Mode.ARMED) showRing(phaseRoot(), anchor, emptyList()) }

    /** Opens straight into a folder's ring (a folder tapped on the widget). */
    fun openRing(path: List<Int>, at: Recognizer.Pt) {
        val base = phaseRoot()
        val f = base.at(path) ?: base
        anchor = at
        anchorSet = true
        if (revealWanted) post { reveal() }
        showRing(f, at, if (f === base) emptyList() else path)
    }

    /** Where each level's ring was shown, so going back up returns it to the same place. */
    private val ringPos = HashMap<List<Int>, Recognizer.Pt>()

    /** Up one level, with the ring back where that level was. */
    private fun goUp() {
        val up = ringPath.dropLast(1)
        val base = phaseRoot()
        showRing(base.at(up) ?: base, ringPos[up] ?: if (up.isEmpty()) anchor else ringAt, up)
    }

    private fun showRing(f: Slot.Folder, at: Recognizer.Pt, path: List<Int>) {
        removeCallbacks(autoRing)
        removeCallbacks(preBlank)
        preBlanked = false
        ringFolder = f
        ringPath = path
        ringAt = clamp(at)
        ringPos[path] = ringAt
        if (phase == Phase.APPS && f !== root) warmIcons(f) // deeper levels: their icons too
        // The first ring: rings after it come back to where it is.
        if (phase == Phase.DOING && f === doingRoot && firstTouch == null) firstTouch = ringAt
        mode = Mode.RING
        rec = null
        invalidate()
        // Stays up as long as the setting says (never closes by itself when that's "never");
        // the faces only a few seconds.
        val stay = if (phase == Phase.FEEL && !feelOnly) FEEL_MS else Store.ringStayMs(context)
        if (stay > 0) scheduleTimeout(stay) else removeCallbacks(timeout)
    }

    private fun clamp(p: Recognizer.Pt): Recognizer.Pt {
        val m = max(ringR + bubbleR + dp(20f), if (outerLevels > 0 && phase == Phase.APPS) outerExtent() + dp(6f) else 0f)
        val w = width.toFloat().takeIf { it > 0 } ?: resources.displayMetrics.widthPixels.toFloat()
        val h = height.toFloat().takeIf { it > 0 } ?: resources.displayMetrics.heightPixels.toFloat()
        // Keep clear of the Settings strip at the bottom.
        val nav = rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        val bottom = if (!locked && !assign) dp(64f) + nav else dp(24f)
        val c = Doing.clamp(Doing.P(p.x, p.y), w, h, m, dp(24f), bottom)
        return Recognizer.Pt(c.x, c.y)
    }

    private val timeout = Runnable { listener.onClose() }

    private fun scheduleTimeout(ms: Long) {
        removeCallbacks(timeout)
        postDelayed(timeout, ms)
    }

    // ---------------------------------------------------------------- touch

    private val ticker = object : Runnable {
        override fun run() {
            val r = rec ?: return
            if (mode != Mode.GESTURE) return
            if (r.tick(SystemClock.uptimeMillis())) {
                buzz(if (r.levels.size > lastLevels) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CLOCK_TICK)
                lastLevels = r.levels.size
                lastHover = r.hover
                invalidate()
            }
            postDelayed(this, 30)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reveal()
                removeCallbacks(timeout)
                removeCallbacks(autoRing)
                if (mode == Mode.RESULT) return true
                removeCallbacks(preBlank)
                preBlanked = false
                // Undo after removing something: tap the message.
                val hr = hintRect
                if (mode == Mode.RING && undoRemove != null && hr != null &&
                    RectF(hr).apply { inset(-dp(14f), -dp(14f)) }.contains(e.x, e.y)
                ) {
                    undoLastRemove()
                    return true
                }
                // A press on the rings button (decided now, before the press becomes a stroke).
                ringsDown = ringsButton()?.takeIf { it.contains(e.x, e.y) }?.let { RectF(it) }
                // Ring open by tap: a tap on the outer rings opens or launches what's there.
                outerDown = if (mode == Mode.RING && outerLevels > 0 && !assign && phase == Phase.APPS) outerHit(e.x, e.y) else null
                // Ring open by tap: pressing an item may become a drag to move it.
                pressItem = if (mode == Mode.RING && !assign && !locked && !fixed && !insideLive(ringPath) && phase == Phase.APPS) itemAt(e.x, e.y) else -1
                pressAt = Recognizer.Pt(e.x, e.y)
                startGesture(e.x, e.y, e.eventTime)
            }
            MotionEvent.ACTION_MOVE -> {
                val z = inSettingsZone(e.x, e.y)
                if (z != zoneHover) {
                    zoneHover = z
                    if (z) buzz(HapticFeedbackConstants.CLOCK_TICK)
                    invalidate()
                }
                if (mode == Mode.DRAG) {
                    dragMove(e.x, e.y, e.eventTime)
                    return true
                }
                if (pressItem >= 0 && Recognizer.dist(pressAt, Recognizer.Pt(e.x, e.y)) > slop) {
                    startDrag(pressItem, e.x, e.y, e.eventTime)
                    return true
                }
                val r = rec ?: return true
                for (h in 0 until e.historySize) {
                    feed(r, e.getHistoricalX(h), e.getHistoricalY(h), e.getHistoricalEventTime(h))
                }
                feed(r, e.x, e.y, e.eventTime)
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                // Let go on the Settings zone: open settings, ignore whatever the stroke picked.
                // The rings button (a tap on it, ring open): toggle the deeper layers.
                val rb = ringsDown
                ringsDown = null
                if (rb != null && rb.contains(e.x, e.y)) {
                    zoneHover = false
                    removeCallbacks(ticker)
                    rec = null
                    mode = Mode.RING
                    toggleOuter()
                    return true
                }
                val toSettings = zoneHover && inSettingsZone(e.x, e.y)
                zoneHover = false
                if (toSettings) {
                    removeCallbacks(ticker)
                    removeCallbacks(dragTick)
                    dragItem = null
                    rec = null
                    mode = Mode.RING
                    buzz(HapticFeedbackConstants.CONFIRM)
                    listener.onOpenSettings()
                    return true
                }
                if (mode == Mode.DRAG) {
                    drop()
                    return true
                }
                val r = rec ?: return true
                removeCallbacks(ticker)
                val o = outerDown
                outerDown = null
                if (o != null && Recognizer.dist(pressAt, Recognizer.Pt(e.x, e.y)) < slop) {
                    outerTap(o)
                    return true
                }
                finish(r, r.up(e.x, e.y, e.eventTime))
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(ticker)
                removeCallbacks(dragTick)
                if (mode == Mode.DRAG) { mode = Mode.RING; showRing(ringFolder, ringAt, ringPath) } else back()
            }
        }
        return true
    }

    /** The current stroke started on the centre of an open ring. */
    private var centreStart = false

    private fun startGesture(x: Float, y: Float, t: Long) {
        gestureFrom = mode
        val p = Recognizer.Pt(x, y)
        val r: Recognizer
        centreStart = false
        if (mode == Mode.RING) {
            val d = Recognizer.dist(p, ringAt)
            val inside = d <= ringR + bubbleR * 1.6f
            startedOutside = !inside
            if (d <= (if (ringFolder === doingRoot || (hub != null && ringFolder === root)) doingHubR else hubR * 1.5f) && !assign) {
                // From the centre of an open ring: a full gesture (flicks, zigzags into folders),
                // measured from the ring's centre.
                centreStart = true
                r = Recognizer(ringFolder, geo)
                r.down(x, y, t, ringAt)
            } else {
                r = Recognizer(ringFolder, geo, startShown = inside)
                r.down(x, y, t, if (inside) ringAt else null)
            }
            gestureBase = ringPath
        } else {
            startedOutside = false
            r = Recognizer(phaseRoot(), geo)
            r.down(x, y, t)
            gestureBase = emptyList()
            // The first touch: where every later ring will open.
            if (phase == Phase.DOING) firstTouch = p
        }
        rec = r
        lastHover = r.hover
        lastLevels = 1
        mode = Mode.GESTURE
        removeCallbacks(ticker)
        postDelayed(ticker, 30)
        invalidate()
    }

    private fun feed(r: Recognizer, x: Float, y: Float, t: Long) {
        val entered = r.move(x, y, t)
        if (entered) {
            buzz(HapticFeedbackConstants.CONFIRM)
        } else if (r.hover != lastHover && r.hover >= 0 && r.folder.slots[r.hover] != null) {
            buzz(HapticFeedbackConstants.CLOCK_TICK)
        }
        lastHover = r.hover
        lastLevels = r.levels.size
    }

    private fun launch(app: Slot, route: List<String>, x: Float, y: Float) {
        if (Store.practice(context)) {
            resultText = (route + app.label).joinToString("  ›  ")
            mode = Mode.RESULT
            invalidate()
            postDelayed({ if (spotMode || phase != Phase.APPS || answered != null) listener.onClose() else arm(anchor) }, 1100)
        } else {
            listener.onLaunch(app, route, x, y)
        }
    }

    /** Centre of the top app ring: the feeling ring if something was answered, else close. */
    private fun closeOrFeel() {
        if (wheel == Zone.NOW) {
            // Now's full panel: details, people, feelings.
            buzz(HapticFeedbackConstants.CONFIRM)
            launch(Slot.Act(Zone.NOW, Wheels.PANEL, "Details", ""), emptyList(), ringAt.x, ringAt.y)
        } else if (wantsFeel && !assign) {
            phase = Phase.FEEL
            showRing(feelRoot, nextAt(ringAt), emptyList())
        } else {
            listener.onClose()
        }
    }

    /** Centre of the doing or feeling ring. */
    private fun centreOfPhase() {
        when {
            ringPath.isNotEmpty() -> goUp()
            // Skip the question: straight to the apps, in the same place. Nothing is sent.
            phase == Phase.DOING -> {
                buzz(HapticFeedbackConstants.CONFIRM)
                phase = Phase.APPS
                showRing(appsFolder(), ringAt, appsPath)
            }
            // The feeling zone's ring: its timeline, opened up.
            feelOnly -> {
                buzz(HapticFeedbackConstants.CONFIRM)
                launch(Wheels.day(), emptyList(), ringAt.x, ringAt.y)
            }
            else -> listener.onClose()
        }
    }

    /** Sends [a]. True when the apps come next (not after a note or a face). */
    private fun commit(a: Doing.Answer): Boolean {
        buzz(HapticFeedbackConstants.CONFIRM)
        if (!Store.practice(context)) listener.onAnswer(a, System.currentTimeMillis())
        return when (a.pick) {
            Doing.Pick.NOTE, Doing.Pick.EVENT, Doing.Pick.WHICH, Doing.Pick.FEEL -> {
                listener.onClose()
                false
            }
            else -> {
                answered = a
                phase = Phase.APPS
                true
            }
        }
    }

    /** A stroke in the doing or feeling ring ended. */
    private fun finishDoing(r: Recognizer, res: Recognizer.Result) {
        val base = phaseRoot()
        when (res) {
            is Recognizer.Result.Launch -> {
                // Answered and went on into an app, in one stroke.
                val al = Doing.along(base, gestureBase + res.path)
                if (al == null) {
                    // Not an answer: an app, or something another app does.
                    launch(res.app, emptyList(), r.point.x, r.point.y)
                    return
                }
                if (!commit(al.answer)) return
                launch(res.app, root.names((appsPath + al.rest).dropLast(1)), r.point.x, r.point.y)
            }
            is Recognizer.Result.Open -> {
                val centreTap = res.folder === ringFolder && gestureFrom == Mode.RING && r.levels.size == 1
                if (centreTap) { centreOfPhase(); return }
                val al = Doing.along(base, gestureBase + res.path)
                if (al == null) {
                    // A group: its activities, back where the first ring was.
                    buzz(HapticFeedbackConstants.CONFIRM)
                    showRing(res.folder, nextAt(res.at), gestureBase + res.path)
                    return
                }
                if (!commit(al.answer)) return
                val into = appsPath + al.rest
                val f = root.at(into) ?: root
                showRing(f, nextAt(res.at), if (f === root) emptyList() else into)
            }
            is Recognizer.Result.Tap -> when {
                startedOutside -> listener.onClose()
                gestureFrom == Mode.ARMED -> if (spotMode) {
                    // A tap on the touch spot: the ring there, and the rings after it too.
                    firstTouch = null
                    showRing(base, anchor, emptyList())
                } else {
                    listener.onClose()
                }
                centreStart -> centreOfPhase()
                else -> back()
            }
            is Recognizer.Result.Spot -> {
                val al = Doing.along(base, gestureBase + res.path)
                if (al != null && commit(al.answer)) {
                    // Answered, then an empty spot among the apps.
                    val spot = appsPath + al.rest
                    if (!locked && listener.onEmptySpot(spot)) idle()
                    else showRing(root.at(spot.dropLast(1)) ?: root, nextAt(r.point), spot.dropLast(1))
                } else if (al == null) {
                    buzz(HapticFeedbackConstants.REJECT)
                    back()
                }
            }
            Recognizer.Result.Cancel -> if (phase == Phase.FEEL) listener.onClose() else {
                buzz(HapticFeedbackConstants.REJECT)
                back()
            }
        }
    }

    private fun finish(r: Recognizer, res: Recognizer.Result) {
        if (phase != Phase.APPS && !assign) {
            finishDoing(r, res)
            return
        }
        val baseNames = root.names(gestureBase)
        when (res) {
            is Recognizer.Result.Launch -> if (assign) {
                listener.onAssign(gestureBase + res.path)
            } else {
                launch(res.app, baseNames + res.names.dropLast(1), r.point.x, r.point.y)
            }
            is Recognizer.Result.Open -> {
                val centreTap = res.folder === ringFolder && gestureFrom == Mode.RING && r.levels.size == 1
                if (centreTap) {
                    // Centre of the ring: up a level, or close at the top (or how is it, after an answer).
                    if (ringPath.isEmpty()) closeOrFeel()
                    else goUp()
                } else {
                    buzz(HapticFeedbackConstants.CONFIRM)
                    showRing(res.folder, nextAt(res.at), gestureBase + res.path)
                }
            }
            is Recognizer.Result.Tap -> when {
                startedOutside -> listener.onClose()
                // Just armed: a tap (not a flick) closes. In the drawer, holding still then
                // letting go shows the ring to tap a spot on.
                gestureFrom == Mode.ARMED -> when {
                    spotMode -> showRing(root, anchor, emptyList()) // tap on the touch spot
                    assign -> showRing(root, res.at, emptyList())
                    else -> listener.onClose()
                }
                // Tap on the centre: up a level, or close at the top (as before).
                centreStart -> if (ringPath.isEmpty()) closeOrFeel()
                    else goUp()
                else -> back()
            }
            is Recognizer.Result.Spot -> if (assign) {
                listener.onAssign(gestureBase + res.path)
            } else if (!fixed && !insideLive((gestureBase + res.path).dropLast(1)) && listener.onEmptySpot(gestureBase + res.path)) {
                idle()
            } else {
                buzz(HapticFeedbackConstants.REJECT)
                back()
            }
            Recognizer.Result.Cancel -> {
                buzz(HapticFeedbackConstants.REJECT)
                back()
            }
        }
    }

    /** Back to where the gesture started from (armed, or the ring that was open). */
    private fun back() {
        if ((assign || spotMode) && gestureFrom != Mode.RING) listener.onClose()
        else if (gestureFrom == Mode.RING) showRing(ringFolder, ringAt, ringPath) else arm(anchor)
    }

    private fun buzz(kind: Int) {
        if (haptics) performHapticFeedback(kind)
    }

    // ---------------------------------------------------------------- drawing

    // ---------------------------------------------------------------- drag to rearrange

    /** Ring slot index at ([x], [y]) if an item's bubble is there, else -1. */
    private fun itemAt(x: Float, y: Float): Int {
        for (i in 0 until Slot.SLOTS) {
            if (ringFolder.slots[i] == null) continue
            val p = slotPos(ringAt, i)
            if (Recognizer.dist(p, Recognizer.Pt(x, y)) <= bubbleR * 1.25f) return i
        }
        return -1
    }

    private fun slotPos(o: Recognizer.Pt, i: Int): Recognizer.Pt {
        val a = Math.toRadians(i * 45.0)
        return Recognizer.Pt(o.x + (ringR * sin(a)).toFloat(), o.y - (ringR * cos(a)).toFloat())
    }

    private fun startDrag(i: Int, x: Float, y: Float, t: Long) {
        removeCallbacks(ticker)
        removeCallbacks(timeout)
        rec = null
        dragFrom = ringPath + i
        dragItem = ringFolder.slots[i]
        pressItem = -1
        mode = Mode.DRAG
        buzz(HapticFeedbackConstants.LONG_PRESS)
        dragMove(x, y, t)
        postDelayed(dragTick, 60)
    }

    private fun dragMove(x: Float, y: Float, t: Long) {
        dragAt = Recognizer.Pt(x, y)
        val d = Recognizer.dist(ringAt, dragAt)
        val h = when {
            Recognizer.dist(deletePos(), dragAt) < bubbleR * 1.3f -> DELETE
            editable(dragItem) && Recognizer.dist(editPos(), dragAt) < bubbleR * 1.3f -> EDIT
            d < hubR -> HUB
            d > ringR + bubbleR * 1.8f -> NONE
            d < geo.deadZone -> NONE
            else -> Recognizer.sector(Recognizer.angle(ringAt, dragAt))
        }
        if (h != dragHover) {
            dragHover = h
            dragHoverSince = t
            if (h >= 0) buzz(HapticFeedbackConstants.CLOCK_TICK)
        }
        invalidate()
    }

    /** Holding over a folder opens it; holding over the centre goes back up a level. */
    private val dragTick = object : Runnable {
        override fun run() {
            if (mode != Mode.DRAG) return
            if (SystemClock.uptimeMillis() - dragHoverSince >= DRAG_OPEN_MS) {
                val target = if (dragHover >= 0) ringFolder.slots[dragHover] else null
                val into = ringPath + dragHover
                if (target is Slot.Folder && target.live == null && target !== dragItem && !isInside(into, dragFrom)) {
                    openDuringDrag(target, into)
                } else if (dragHover == HUB && ringPath.isNotEmpty()) {
                    openDuringDrag(root.at(ringPath.dropLast(1)) ?: root, ringPath.dropLast(1))
                }
            }
            postDelayed(this, 60)
        }
    }

    private fun openDuringDrag(f: Slot.Folder, path: List<Int>) {
        ringFolder = f
        ringPath = path
        dragHover = NONE
        dragHoverSince = SystemClock.uptimeMillis()
        buzz(HapticFeedbackConstants.CONFIRM)
        invalidate()
    }

    /** True when [path] is [ancestor] or somewhere inside it. */
    private fun isInside(path: List<Int>, ancestor: List<Int>) =
        path.size >= ancestor.size && path.subList(0, ancestor.size) == ancestor

    /**
     * Let go: on an empty spot, move it there; on a folder, into that folder (same direction
     * if free, else its first free spot); on another item, swap them. Anywhere else: no change.
     */
    /** The remove target: above the ring (below it when there's no room above). */
    private fun deletePos(): Recognizer.Pt {
        val above = ringAt.y - ringR - bubbleR - dp(52f)
        return Recognizer.Pt(ringAt.x, if (above > dp(44f)) above else ringAt.y + ringR + bubbleR + dp(52f))
    }

    /** The edit target: below the ring (or below the remove target when that's below). */
    private fun editPos(): Recognizer.Pt {
        val del = deletePos()
        val y = if (del.y > ringAt.y) del.y + bubbleR * 2 + dp(40f) else ringAt.y + ringR + bubbleR + dp(52f)
        return Recognizer.Pt(ringAt.x, y)
    }

    /** Folders get renamed, links edited, people a new picture. Apps have nothing to edit. */
    private fun editable(s: Slot?) = (s is Slot.Folder && s.live == null) || s is Slot.Link || s is Slot.Contact

    private fun editLabel(s: Slot?) = when (s) {
        is Slot.Folder -> "Rename"
        is Slot.Link -> "Edit"
        is Slot.Contact -> "Picture"
        else -> ""
    }

    /** Dropped on the edit target: rename / edit / new picture, then back to the ring. */
    private fun editItem(parentPath: List<Int>, idx: Int, item: Slot) {
        val parent = root.at(parentPath) ?: return
        removeCallbacks(timeout)
        fun saved(msg: String) {
            Icons.clear() // pictures may have changed
            menuChanged()
            WidgetRenderer.renderAll(context)
            buzz(HapticFeedbackConstants.CONFIRM)
            showHint(msg, 1400)
            showRing(ringFolder, ringAt, ringPath)
        }
        when (item) {
            is Slot.Folder -> Dialogs.folderName(context, item.name) { name ->
                item.name = name
                saved("Renamed to $name")
            }
            is Slot.Link -> {
                listener.keepOpen(true)
                Dialogs.link(context, item.url, item.name, item.photo, onCancel = { listener.keepOpen(false) }, open = item.open) { l ->
                    listener.keepOpen(false)
                    if (parent.slots[idx] === item) parent.slots[idx] = l
                    saved("Saved ${l.name}")
                }
            }
            is Slot.Contact -> {
                listener.keepOpen(true)
                PickContactActivity.pickPhoto(context) { p ->
                    listener.keepOpen(false)
                    if (p != null && parent.slots[idx] === item) {
                        parent.slots[idx] = Slot.Contact(item.name, item.number, item.action, p)
                        saved("New picture for ${item.name}")
                    }
                }
            }
            is Slot.App, is Slot.Widget, is Slot.Act -> {}
        }
    }

    private var undoRemove: Triple<List<Int>, Int, Slot>? = null
    private var hintRect: RectF? = null

    private fun remove(parentPath: List<Int>, idx: Int, item: Slot) {
        val parent = root.at(parentPath) ?: return
        if (parent.slots[idx] !== item) return
        parent.slots[idx] = null
        undoRemove = Triple(parentPath, idx, item)
        menuChanged()
        WidgetRenderer.renderAll(context)
        buzz(HapticFeedbackConstants.CONFIRM)
        showHint("Removed ${item.label} · tap here to undo", 4000)
        showRing(ringFolder, ringAt, ringPath)
    }

    private fun undoLastRemove() {
        val (parentPath, idx, item) = undoRemove ?: return
        undoRemove = null
        val parent = root.at(parentPath)
        if (parent != null && parent.slots[idx] == null) {
            parent.slots[idx] = item
            menuChanged()
            WidgetRenderer.renderAll(context)
            buzz(HapticFeedbackConstants.CONFIRM)
            showHint("Put back ${item.label}", 1400)
        }
        showRing(ringFolder, ringAt, ringPath)
    }

    private val clearHint = Runnable {
        resultHint = null
        undoRemove = null
        invalidate()
    }

    private fun showHint(msg: String, ms: Long) {
        resultHint = msg
        removeCallbacks(clearHint)
        postDelayed(clearHint, ms)
        invalidate()
    }

    private fun drop() {
        removeCallbacks(dragTick)
        val item = dragItem
        val srcParent = root.at(dragFrom.dropLast(1))
        val srcIdx = dragFrom.last()
        val h = dragHover
        mode = Mode.RING
        if (h == EDIT && item != null && srcParent != null) {
            dragItem = null
            showRing(ringFolder, ringAt, ringPath)
            editItem(dragFrom.dropLast(1), srcIdx, item)
            return
        }
        if (h == DELETE && item != null && srcParent != null) {
            dragItem = null
            val parentPath = dragFrom.dropLast(1)
            if (item is Slot.Folder && item.live == null && item.slots.any { it != null }) {
                showRing(ringFolder, ringAt, ringPath)
                removeCallbacks(timeout)
                android.app.AlertDialog.Builder(context)
                    .setMessage("Remove the folder \"${item.name}\" and everything in it?")
                    .setPositiveButton("Remove") { _, _ -> remove(parentPath, srcIdx, item) }
                    .setNegativeButton("Cancel") { _, _ -> showRing(ringFolder, ringAt, ringPath) }
                    .setOnCancelListener { showRing(ringFolder, ringAt, ringPath) }
                    .create()
                    .also { Dialogs.overOtherApps(context, it) }
                    .show()
            } else {
                remove(parentPath, srcIdx, item)
            }
            return
        }
        var msg: String? = null
        if (item != null && srcParent != null && h >= 0 && srcParent.slots[srcIdx] === item) {
            val target = ringFolder.slots[h]
            val here = ringPath + h
            when {
                here == dragFrom -> {}
                target == null && !isInside(here, dragFrom) -> {
                    srcParent.slots[srcIdx] = null
                    ringFolder.slots[h] = item
                    msg = "Moved ${item.label}"
                }
                target is Slot.Folder && target.live == null && target !== item && !isInside(here, dragFrom) -> {
                    val spot = if (target.slots[h] == null) h else target.slots.indexOfFirst { it == null }
                    if (spot < 0) {
                        msg = "${target.name} is full"
                    } else {
                        srcParent.slots[srcIdx] = null
                        target.slots[spot] = item
                        msg = "${item.label} → ${target.name}"
                    }
                }
                target != null && target !== item && (target !is Slot.Folder || target.live != null) && !isInside(here, dragFrom) -> {
                    // Swap places.
                    srcParent.slots[srcIdx] = target
                    ringFolder.slots[h] = item
                    msg = "Swapped ${item.label} and ${target.label}"
                }
            }
        }
        dragItem = null
        if (msg != null) {
            menuChanged()
            WidgetRenderer.renderAll(context)
            buzz(HapticFeedbackConstants.CONFIRM)
            undoRemove = null
            showHint(msg, 1400)
        }
        showRing(ringFolder, ringAt, ringPath)
    }

    private var resultHint: String? = null

    /**
     * Nothing is drawn until the launcher's own opening animation has finished (it zooms the
     * window out of the widget, which made the marker fly across the screen). Then everything
     * pops in quickly, in place: a tiny scale and fade around the widget.
     */
    private var revealed = false

    private var revealWanted = false

    fun reveal() {
        if (revealed) return
        if (!anchorSet) {
            revealWanted = true // as soon as we know where the widget is
            return
        }
        revealed = true
        pivotX = anchor.x
        pivotY = anchor.y
        alpha = 0f
        scaleX = 0.94f
        scaleY = 0.94f
        animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(REVEAL_MS).start()
        invalidate()
    }

    /** Draws an item's icon: the ready-made bitmap when there is one, else straight from the icon. */
    // ---------------------------------------------------------------- outer rings
    // With the setting on, a tapped-open ring also shows what's deeper, as rings around it:
    // each of the 8 spots' contents fill that spot's slice, smaller, and their contents the next
    // ring out. A faint line separates the rings. Tap something out there to open it (a folder
    // opens as the 8-ring, in place) or tap the empty part of a slice to open that folder.

    /** 0 = just the 8; otherwise every deeper layer is shown around them (setting). */
    private var outerLevels = if (assign) 0 else Store.outerRings(context).coerceIn(0, 1)

    /** The rings button on the overlay: show or hide the deeper layers (same as the setting). */
    private fun toggleOuter() {
        outerLevels = if (outerLevels > 0) 0 else 1
        Store.setOuterRings(context, outerLevels)
        buzz(HapticFeedbackConstants.CONFIRM)
        if (outerLevels > 0) warmIcons()
        // Re-place the ring (it needs more or less room now).
        showRing(ringFolder, ringPos[ringPath] ?: ringAt, ringPath)
    }

    private var ringsDown: RectF? = null

    /** The rings button: a circle at the right end of the Settings strip (ring open only). */
    private fun ringsButton(): RectF? {
        // Shown with the ring open, and kept while a touch that started from the ring is down
        // (pressing it turns the ring into a stroke, which must not hide it).
        val ringUp = mode == Mode.RING || (mode == Mode.GESTURE && gestureFrom == Mode.RING)
        if (!zoneShown() || !ringUp || assign || hub != null || phase != Phase.APPS) return null
        val top = zoneTop()
        val size = dp(56f)
        return RectF(width - dp(16f) - size, top, width - dp(16f), top + size)
    }
    private var outerDown: OuterItem? = null

    /** Something drawn in an outer layer: its slot (or null for a slice's empty part) and place. */
    private class OuterItem(
        val level: Int, val a0: Float, val a1: Float, val slot: Slot?, val path: List<Int>,
        val x: Float, val y: Float, val size: Float,
    )

    /** Deepest layer to draw for the open ring (2 = the first outer layer), capped at 7. */
    private fun deepest(f: Slot.Folder): Int {
        fun depth(x: Slot.Folder, d: Int): Int =
            if (d >= 7) d else x.slots.filterIsInstance<Slot.Folder>().maxOfOrNull { depth(it, d + 1) } ?: d
        return max(2, depth(f, 1) + 1).coerceAtMost(7)
    }

    /** Layer radii: 2 = small icons, 3 = tiny icons, 4+ = dots, each closer together. */
    /**
     * Each layer sits just outside the one inside it, no gaps to spare: the first outer layer
     * just clears the 8 (bubbles at their highlighted size), each further layer just clears the
     * previous layer's icons (or dots), with a small gap.
     */
    private fun ringRadius(level: Int): Float {
        val gap = dp(3f)
        var r = ringR + bubbleR * 1.18f // outer edge of the 8
        var prevHalf = 0f
        for (l in 2..level) {
            val half = if (maxIcon(l) > 0f) maxIcon(l) / 2f else dp(1.6f)
            r += prevHalf + gap + half
            prevHalf = half
        }
        return r
    }

    private var lastDeepest = 2

    /** Layers are packed tightly, so nothing needs shrinking. */
    private fun outerScale(): Float = 1f

    private fun outerExtent(): Float {
        lastDeepest = deepest(ringFolder)
        return ringRadius(lastDeepest) + dp(10f)
    }

    private fun maxIcon(level: Int) = when (level) {
        2 -> dp(22f)
        3 -> dp(12f)
        else -> 0f // dots
    }

    /** Room a slot needs in its slice: how many things it holds one layer further out. */
    private fun weight(s: Slot): Int = if (s is Slot.Folder) max(1, s.slots.count { it != null }) else 1

    private fun outerLayout(f: Slot.Folder, o: Recognizer.Pt): List<OuterItem> {
        val out = mutableListOf<OuterItem>()
        lastDeepest = deepest(f)
        val last = lastDeepest
        fun children(parent: Slot.Folder, path: List<Int>, a0: Float, a1: Float, level: Int) {
            val kids = (0 until Slot.SLOTS).filter { parent.slots[it] != null }
            if (kids.isEmpty()) return
            val total = kids.sumOf { weight(parent.slots[it]!!) }.toFloat()
            val r = ringRadius(level)
            var a = a0
            for (j in kids) {
                val s = parent.slots[j]!!
                val span = (a1 - a0) * weight(s) / total
                val mid = a + span / 2
                val arc = (Math.toRadians(span.toDouble()) * r).toFloat()
                val size = min(maxIcon(level), arc * 0.8f)
                val rad = Math.toRadians(mid.toDouble())
                out += OuterItem(
                    level, a, a + span, s, path + j,
                    o.x + (r * sin(rad)).toFloat(), o.y - (r * cos(rad)).toFloat(), size,
                )
                if (s is Slot.Folder && level < last) children(s, path + j, a, a + span, level + 1)
                a += span
            }
        }
        for (i in 0 until Slot.SLOTS) {
            val s = f.slots[i] as? Slot.Folder ?: continue
            val a0 = i * 45f - 22.5f
            out += OuterItem(2, a0, a0 + 45f, null, ringPath + i, 0f, 0f, 0f) // the slice itself
            children(s, ringPath + i, a0 + 1.5f, a0 + 45f - 1.5f, 2)
        }
        return out
    }

    /** How strongly each layer is drawn: dim, and dimmer further out, so the 8 stay the focus. */
    private fun layerAlpha(level: Int) = when (level) {
        2 -> 120
        3 -> 95
        else -> 80
    }

    private fun drawOuter(c: Canvas, f: Slot.Folder, o: Recognizer.Pt) {
        val items = outerLayout(f, o)
        if (items.none { it.slot != null }) return
        // One faint line between the 8 and the outer layers, and where the slices meet.
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f)
            color = Color.WHITE
            alpha = 28
        }
        val rIn = ringRadius(2) - maxIcon(2) / 2f - dp(1.5f)
        c.drawCircle(o.x, o.y, rIn, line)
        line.alpha = 16
        val rOut = ringRadius(lastDeepest) + dp(6f)
        for (k in 0 until Slot.SLOTS) {
            if (f === root || f.slots[k] !is Slot.Folder) continue // top level: drawSpokes does these
            for (edge in listOf(k * 45.0 - 22.5, k * 45.0 + 22.5)) {
                val a = Math.toRadians(edge)
                c.drawLine(
                    o.x + (rIn * sin(a)).toFloat(), o.y - (rIn * cos(a)).toFloat(),
                    o.x + (rOut * sin(a)).toFloat(), o.y - (rOut * cos(a)).toFloat(), line,
                )
            }
        }
        for (it in items) {
            val s = it.slot ?: continue
            val alpha = layerAlpha(it.level)
            if (it.level <= 3 && it.size >= dp(6f)) {
                drawSmall(c, s, it.x - it.size / 2, it.y - it.size / 2, it.size, alpha, it.level)
            } else {
                // Layer 4 and out (or no room): a dot says something's there.
                fill.color = if (s is Slot.Folder) context.getColor(R.color.folder_bg) else Color.WHITE
                fill.alpha = alpha
                c.drawCircle(it.x, it.y, dp(1.6f), fill)
                fill.alpha = 255
            }
        }
    }

    /** Small icons: the ready-made bitmap scaled down, dimmed; folders without one as a disc. */
    private fun drawSmall(c: Canvas, s: Slot, x: Float, y: Float, size: Float, alpha: Int, level: Int) {
        val b = Icons.ringBitmapAny(s) ?: Icons.smallBitmap(s)
        if (b != null) {
            iconRect.set(x, y, x + size, y + size)
            bitmapPaint.alpha = alpha
            c.drawBitmap(b, null, iconRect, bitmapPaint)
            bitmapPaint.alpha = 255
            return
        }
        // Not drawn yet (it's being prepared in the background): a soft disc meanwhile.
        fill.color = if (s is Slot.Folder) context.getColor(R.color.folder_bg) else surface
        fill.alpha = alpha
        c.drawCircle(x + size / 2, y + size / 2, if (level == 2) size / 2 else size / 2.4f, fill)
        fill.alpha = 255
    }

    /**
     * What's under ([x], [y]) in the first outer layer (only that one can be tapped): an item,
     * else the slice it's in.
     */
    private fun outerHit(x: Float, y: Float): OuterItem? {
        val d = Recognizer.dist(ringAt, Recognizer.Pt(x, y))
        // Only the first outer layer's own band (never reaching into the 8).
        if (d < ringRadius(2) - maxIcon(2) / 2f - dp(1f) || d > ringRadius(2) + maxIcon(2) / 2f + dp(8f)) return null
        val p = Recognizer.Pt(x, y)
        val a = Recognizer.angle(ringAt, p)
        val items = outerLayout(ringFolder, ringAt).filter { it.level == 2 }
        items.filter { it.slot != null }
            .minByOrNull { Recognizer.dist(Recognizer.Pt(it.x, it.y), p) }
            ?.takeIf { Recognizer.dist(Recognizer.Pt(it.x, it.y), p) < max(it.size, dp(20f)) }
            ?.let { return it }
        fun inside(i: OuterItem) = ((a - i.a0) % 360f + 360f) % 360f < (i.a1 - i.a0)
        return items.firstOrNull { it.slot == null && inside(it) }
    }

    private fun outerTap(o: OuterItem) {
        val s = o.slot ?: root.at(o.path)
        when (s) {
            is Slot.Folder -> {
                buzz(HapticFeedbackConstants.CONFIRM)
                showRing(s, ringAt, o.path) // opens there, the ring stays where it is
            }
            null -> back()
            else -> listener.onLaunch(s, root.names(o.path.dropLast(1)), o.x, o.y)
        }
    }

    private fun drawIcon(c: Canvas, s: Slot, x: Float, y: Float, size: Float) {
        val b = Icons.ringBitmap(s, size.toInt())
        if (b != null) {
            iconRect.set(x, y, x + size, y + size)
            c.drawBitmap(b, null, iconRect, bitmapPaint)
        } else {
            Icons.draw(context, c, s, x, y, size)
        }
    }

    private val iconRect = RectF()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** Prepares the ring's icon bitmaps in the background, then redraws. */
    fun warmIcons(from: Slot.Folder = root) {
        val ctx = context.applicationContext
        val m = from
        val extra = carry
        val px = iconSize.toInt()
        Thread {
            Icons.warmRing(ctx, m, px, extra) { post { invalidate() } }
            if (outerLevels > 0) {
                Icons.warmSmall(ctx, m, (px * 0.4f).toInt().coerceAtLeast(24))
                post { invalidate() }
            }
        }.apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /** Saves a change made in the ring, updates the widget and redraws the changed icons. */
    private fun menuChanged() {
        val z = wheel
        if (z != null) Store.setWheel(context, z, root) else Store.saveMenu(context, root)
        Icons.clearRing()
        warmIcons()
    }

    private fun insideLive(path: List<Int>) = wheel != null && Wheels.insideLive(root, path)

    // ---------------------------------------------------------------- settings zone
    // A strip at the bottom of the screen while the ring or a stroke is up: let go there to open
    // Flick's settings instead of whatever was picked.

    private var zoneHover = false

    private fun zoneTop(): Float {
        val nav = rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
        return height - nav - dp(64f)
    }

    private fun zoneShown() = !locked && !assign && (mode == Mode.RING || mode == Mode.DRAG || mode == Mode.GESTURE)

    private fun inSettingsZone(x: Float, y: Float) =
        zoneShown() && height > 0 && y >= zoneTop() && ringsButton()?.contains(x, y) != true

    private fun drawSettingsZone(c: Canvas) {
        if (!zoneShown()) return
        val top = zoneTop()
        val bottom = top + dp(56f)
        val rb = ringsButton()
        val rect = RectF(dp(16f), top, (rb?.left?.minus(dp(10f))) ?: (width - dp(16f)), bottom)
        if (rb != null) {
            // Concentric rings icon: filled outer ring when the deeper layers are on.
            val on = outerLevels > 0
            fill.color = if (on) highlight else surface
            fill.alpha = if (on) 220 else 70
            c.drawOval(rb, fill)
            fill.alpha = 255
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(2f)
                color = onSurface
                alpha = if (on) 255 else 160
            }
            val cx = rb.centerX()
            val cy = rb.centerY()
            c.drawCircle(cx, cy, dp(5f), ink)
            c.drawCircle(cx, cy, dp(11f), ink)
            ink.pathEffect = if (on) null else android.graphics.DashPathEffect(floatArrayOf(dp(3f), dp(3f)), 0f)
            c.drawCircle(cx, cy, dp(17f), ink)
        }
        fill.color = if (zoneHover) highlight else surface
        fill.alpha = if (zoneHover) 235 else 60
        c.drawRoundRect(rect, dp(28f), dp(28f), fill)
        fill.alpha = 255
        if (zoneHover) {
            outline.color = accent
            outline.alpha = 255
            c.drawRoundRect(rect, dp(28f), dp(28f), outline)
        }
        val t = TextPaint(text).apply { alpha = if (zoneHover) 255 else 150 }
        c.drawText("⚙  Settings", rect.centerX(), rect.centerY() + t.textSize / 3, t)
    }

    override fun onDraw(c: Canvas) {
        if (!revealed) return
        val r = rec
        val ringVisible = mode == Mode.RING || mode == Mode.DRAG || (mode == Mode.GESTURE && r?.shown == true) ||
            (mode == Mode.GESTURE && gestureFrom == Mode.RING && centreStart) ||
            (mode == Mode.ARMED && preBlanked)
        if (ringVisible != lastRingShown) {
            lastRingShown = ringVisible
            post { listener.onRingShown(ringVisible) }
        }
        // Faces over an app just opened: dim it less, so it still shows.
        val dim = if (phase == Phase.FEEL) 150 else 228
        c.drawColor(Color.argb(if (ringVisible) dim else if (mode == Mode.GESTURE) 80 else 18, 0, 0, 0))
        drawSettingsZone(c)

        carry?.let { item ->
            // The app being placed: above the ring, or under the finger while drawing.
            val centre = if (mode == Mode.GESTURE && r != null) r.origin else ringAt
            val p = if (mode == Mode.GESTURE && r != null && !r.shown) r.point
            else Recognizer.Pt(centre.x, (centre.y - ringR - bubbleR - dp(44f)).coerceAtLeast(dp(56f)))
            if (mode == Mode.RING || mode == Mode.GESTURE) {
                val size = iconSize * 1.2f
                if (mode == Mode.RING || r?.shown == true) drawChip(c, p.x, p.y - size / 2 - dp(14f), "Place ${item.label}", text)
                drawIcon(c, item, p.x - size / 2, p.y - size / 2, size)
            }
        }
        when (mode) {
            Mode.ARMED -> drawAnchor(c)
            Mode.RING -> {
                if (outerLevels > 0 && phase == Phase.APPS) drawOuter(c, ringFolder, ringAt)
                drawRing(c, ringFolder, ringAt, -1, ringPath.isNotEmpty())
                hintRect = resultHint?.let { drawChip(c, ringAt.x, hintY(), it, text, 260f) }
            }
            Mode.DRAG -> {
                val skip = if (ringPath == dragFrom.dropLast(1)) dragFrom.last() else -1
                drawRing(c, ringFolder, ringAt, dragHover, ringPath.isNotEmpty(), skip)
                drawDeleteTarget(c, dragHover == DELETE)
                if (editable(dragItem)) drawEditTarget(c, dragHover == EDIT, editLabel(dragItem))
                if (dragHover == HUB && ringPath.isNotEmpty()) {
                    outline.color = accent
                    outline.alpha = 255
                    c.drawCircle(ringAt.x, ringAt.y, hubR, outline)
                }
                dragItem?.let {
                    val size = iconSize * 1.25f
                    drawIcon(c, it, dragAt.x - size / 2, dragAt.y - size / 2 - dp(36f), size)
                }
            }
            Mode.GESTURE -> if (r != null) {
                // Flicking from the centre of an open ring: keep the ring faintly behind the trail.
                if (gestureFrom == Mode.RING && centreStart && !r.shown) {
                    val save = c.saveLayerAlpha(null, 90)
                    drawRing(c, ringFolder, ringAt, if (r.levels.size == 1) r.hover else -1, ringPath.isNotEmpty())
                    c.restoreToCount(save)
                }
                drawGesture(c, r)
            }
            Mode.RESULT -> drawChip(c, width / 2f, height / 2f, resultText, bigText)
        }
    }

    /** Set once we know where the widget is; until then nothing is drawn (not at 0,0). */
    private var anchorSet = false

    private fun drawAnchor(c: Canvas) {
        if (!anchorSet) return
        outline.color = accent
        outline.alpha = 200
        c.drawCircle(anchor.x, anchor.y, hubR, outline)
        fill.color = accent
        c.drawCircle(anchor.x, anchor.y, dp(5f), fill)
    }

    private fun drawGesture(c: Canvas, r: Recognizer) {
        // Trail.
        val path = Path()
        r.trail.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
        trailPaint.alpha = if (r.shown) 120 else 230
        c.drawPath(path, trailPaint)

        // Each folder entered: a dot at the corner and its name.
        r.levels.drop(1).forEach { lv ->
            fill.color = accent
            c.drawCircle(lv.origin.x, lv.origin.y, dp(6f), fill)
            if (!r.shown || lv !== r.current) drawChip(c, lv.origin.x, lv.origin.y - dp(22f), lv.folder.name, text)
        }

        if (r.shown) {
            drawRing(c, r.folder, r.origin, r.hover, r.levels.size > 1 || gestureBase.isNotEmpty())
        } else {
            // Flicking: show only what letting go would pick, next to the finger. Pointing at a
            // folder shows what's in that same direction inside it (folders it passes through first).
            val (s, via) = r.flickTarget()
            if (r.hover >= 0) {
                val p = r.point
                val y = p.y - dp(64f)
                if (s != null) {
                    fill.color = surface
                    c.drawCircle(p.x, y, bubbleR, fill)
                    drawItem(c, s, p.x, y)
                    drawChip(c, p.x, y + bubbleR + dp(14f), (via + s.label).joinToString(" › "), text, 240f)
                } else if (via.isNotEmpty()) {
                    outline.color = onSurface
                    outline.alpha = 90
                    c.drawCircle(p.x, y, bubbleR * 0.6f, outline)
                    drawChip(c, p.x, y + bubbleR + dp(14f), (via + "empty").joinToString(" › "), text, 240f)
                } else {
                    outline.color = onSurface
                    outline.alpha = 90
                    c.drawCircle(p.x, y, bubbleR * 0.6f, outline)
                }
            }
        }
    }

    private val hubIcon = context.getDrawable(R.drawable.ic_hub)

    private fun drawSpokes(c: Canvas, o: Recognizer.Pt) {
        val outerOn = outerLevels > 0 && mode != Mode.GESTURE && phase == Phase.APPS &&
            root.slots.any { it is Slot.Folder && it.slots.any { s -> s != null } }
        val rOut = if (outerOn) ringRadius(lastDeepest) + dp(6f) else ringR + bubbleR * 1.2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f)
            strokeCap = Paint.Cap.ROUND
            color = Color.WHITE
            alpha = 30
        }
        val r0 = dp(6f)
        for (k in 0 until Slot.SLOTS) {
            val a = Math.toRadians(k * 45.0 - 22.5)
            val sx = sin(a).toFloat()
            val cy = cos(a).toFloat()
            c.drawLine(o.x + r0 * sx, o.y - r0 * cy, o.x + rOut * sx, o.y - rOut * cy, p)
        }
    }

    private fun drawHubLabel(c: Canvas, f: Slot.Folder, o: Recognizer.Pt, nested: Boolean) {
        fill.color = surface
        c.drawCircle(o.x, o.y, hubR, fill)
        val hubLabel = if (nested && (mode == Mode.RING || mode == Mode.DRAG)) "‹ ${f.name}" else f.name
        val t = TextUtils.ellipsize(hubLabel, text, hubR * 2.6f, TextUtils.TruncateAt.END).toString()
        c.drawText(t, o.x, o.y + text.textSize / 3, text)
    }

    private fun drawRing(c: Canvas, f: Slot.Folder, o: Recognizer.Pt, hover: Int, nested: Boolean, skip: Int = -1) {
        // Hub: the Flick symbol at the top level; inside a folder, its name ("‹" = tap to go up).
        val doingTop = f === doingRoot
        val feel = f === feelRoot
        if (f === root || doingTop) {
            // Top level: no button in the middle, just faint spokes from the centre out between
            // the 8 slices, through the outer layers when they're showing.
            drawSpokes(c, o)
            if (doingTop) drawOnHub(c, o)
            hub?.let { drawLinesHub(c, o, it, if (wheel == Zone.NOW) "Details ›" else null) }
        } else if (feel) {
            drawLinesHub(c, o, listOfNotNull(openedName?.let { "Opened $it" }, "How is it?"), if (feelOnly) "The day ›" else null)
            if (!feelOnly) {
                drawChip(c, o.x, o.y + ringR + bubbleR + dp(16f), "Optional: flick or tap a face", text, 220f)
            }
        } else {
            drawHubLabel(c, f, o, nested)
        }

        for (i in 0 until Slot.SLOTS) {
            val a = Math.toRadians(i * 45.0)
            val x = o.x + (ringR * sin(a)).toFloat()
            val y = o.y - (ringR * cos(a)).toFloat()
            val s = if (i == skip) null else f.slots[i]
            if (s == null && (phase != Phase.APPS || fixed || f.live != null) && !assign) continue // nothing to map in these rings
            if (s == null) {
                // Empty spot: a small dot (style is a setting), bigger when pointed at.
                val on = i == hover
                when (dotStyle) {
                    Store.DOT_OFF -> if (on) {
                        outline.color = onSurface
                        outline.alpha = 160
                        c.drawCircle(x, y, dp(8f), outline)
                    }
                    Store.DOT_GREY -> {
                        fill.color = if (on) highlight else surface
                        fill.alpha = 235
                        c.drawCircle(x, y, if (on) dp(9f) else dp(5f), fill)
                        fill.alpha = 255
                        outline.color = onSurface
                        outline.alpha = 120
                        c.drawCircle(x, y, if (on) dp(9f) else dp(5f), outline)
                    }
                    else -> {
                        // White, with a faint shadow ring so it shows on light wallpapers too.
                        val rad = if (on) dp(7f) else dp(3.5f)
                        fill.color = Color.BLACK
                        fill.alpha = 60
                        c.drawCircle(x, y, rad + dp(1.2f), fill)
                        fill.color = Color.WHITE
                        fill.alpha = 240
                        c.drawCircle(x, y, rad, fill)
                        fill.alpha = 255
                    }
                }
                continue
            }
            val on = i == hover
            fill.color = if (on) highlight else surface
            c.drawCircle(x, y, if (on) bubbleR * 1.18f else bubbleR, fill)
            if (on) {
                outline.color = accent
                outline.alpha = 255
                c.drawCircle(x, y, bubbleR * 1.18f, outline)
            }
            drawItem(c, s, x, y)
            val label = s.label + if (s is Slot.Folder && s.answer == null) " ›" else ""
            if (doingTop && !mixed && i == Doing.UP_SLOT && (s as? Slot.Folder)?.answer?.pick == Doing.Pick.UP) {
                // The planned step: a longer label, above it, clear of its neighbours.
                drawChip(c, x, y - bubbleR - dp(15f), label, text, 200f)
            } else if (!feel || s is Slot.Act) {
                drawChip(c, x, y + bubbleR + dp(13f), label, text)
            }
        }
    }

    /** An item's picture centred on ([x], [y]): its glyph (doing rings) or its icon. */
    private fun drawItem(c: Canvas, s: Slot, x: Float, y: Float) {
        if (s is Slot.Act && s.art != null) {
            // Its picture once it's been read (in the background); its symbol until then.
            val b = Icons.ringBitmap(s, iconSize.toInt())
            if (b != null) {
                iconRect.set(x - iconSize / 2, y - iconSize / 2, x + iconSize / 2, y + iconSize / 2)
                c.drawBitmap(b, null, iconRect, bitmapPaint)
                return
            }
        }
        val g = ((s as? Slot.Folder)?.glyph ?: (s as? Slot.Act)?.glyph)?.ifEmpty { "•" }
        if (g == null) {
            drawIcon(c, s, x - iconSize / 2, y - iconSize / 2, iconSize)
            return
        }
        val face = Doing.faceOf(g)
        if (face != null) {
            drawFace(c, x, y, iconSize * 0.42f, face)
            return
        }
        val up = g == Doing.GLYPH_PLAY || g == Doing.GLYPH_DONE
        fill.color = if (up) accent else context.getColor(R.color.folder_bg)
        c.drawCircle(x, y, iconSize / 2, fill)
        val t = TextPaint(bigText).apply {
            textSize = if (g.length <= 2 && !g[0].isLetterOrDigit()) dp(20f) else dp(17f)
            color = if (up) surface else onSurface
        }
        c.drawText(g, x, y + t.textSize / 3, t)
        // A group: a faint dot towards each of its activities.
        if (s is Slot.Folder && s.answer == null) {
            fill.color = onSurface
            fill.alpha = 150
            for (k in 0 until Slot.SLOTS) if (s.slots[k] != null) {
                val a = Math.toRadians(k * 45.0)
                c.drawCircle(x + (iconSize * 0.39f * sin(a)).toFloat(), y - (iconSize * 0.39f * cos(a)).toFloat(), dp(1.8f), fill)
            }
            fill.alpha = 255
        }
    }

    /** Feeling n (1 to 5): a round face, its mouth from a frown to a smile. */
    private fun drawFace(c: Canvas, x: Float, y: Float, r: Float, n: Int) {
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2f)
            strokeCap = Paint.Cap.ROUND
            color = onSurface
        }
        c.drawCircle(x, y, r, ink)
        fill.color = onSurface
        c.drawCircle(x - r * 0.36f, y - r * 0.2f, r * 0.1f, fill)
        c.drawCircle(x + r * 0.36f, y - r * 0.2f, r * 0.1f, fill)
        val bend = (n - 3) * r * 0.2f
        val mouth = Path().apply {
            moveTo(x - r * 0.42f, y + r * 0.36f - bend * 0.5f)
            quadTo(x, y + r * 0.36f + bend * 1.3f, x + r * 0.42f, y + r * 0.36f - bend * 0.5f)
        }
        c.drawPath(mouth, ink)
    }

    /** The first ring's centre: what Now has on and since when. Tap it for the apps. */
    private fun drawOnHub(c: Canvas, o: Recognizer.Pt) {
        val ring = doingRing ?: return
        val lines = Doing.onLines(ring, overLock) { ms ->
            android.text.format.DateFormat.format(
                if (android.text.format.DateFormat.is24HourFormat(context)) "H:mm" else "h:mm", ms,
            ).toString()
        }
        drawLinesHub(c, o, lines, "Apps ›")
    }

    private fun drawLinesHub(c: Canvas, o: Recognizer.Pt, lines: List<String>, foot: String?) {
        fill.color = surface
        c.drawCircle(o.x, o.y, doingHubR, fill)
        val t = TextPaint(text).apply { textSize = dp(11f) }
        val all = lines.take(3) + listOfNotNull(foot)
        val step = dp(13f)
        val top = o.y - (all.size - 1) * step / 2
        all.forEachIndexed { k, line ->
            val p = if (foot != null && k == all.size - 1) TextPaint(t).apply { color = accent } else t
            val w = if (k == 0 || k == all.size - 1) doingHubR * 1.6f else doingHubR * 1.9f
            val s = TextUtils.ellipsize(line, p, w, TextUtils.TruncateAt.END).toString()
            c.drawText(s, o.x, top + k * step + p.textSize / 3, p)
        }
    }

    /** Messages go below the ring, or above it when the remove target is below. */
    private fun hintY(): Float {
        val below = ringAt.y + ringR + bubbleR + dp(40f)
        return if (below < height - dp(40f)) below else ringAt.y - ringR - bubbleR - dp(40f)
    }

    private fun drawEditTarget(c: Canvas, on: Boolean, label: String) {
        val p = editPos()
        val r = if (on) bubbleR * 1.15f else bubbleR * 0.85f
        fill.color = if (on) highlight else surface
        fill.alpha = 240
        c.drawCircle(p.x, p.y, r, fill)
        fill.alpha = 255
        if (on) {
            outline.color = accent
            outline.alpha = 255
            c.drawCircle(p.x, p.y, r, outline)
        }
        // A pencil: a slanted bar with a point.
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurface
            style = Paint.Style.STROKE
            strokeWidth = dp(3.5f)
            strokeCap = Paint.Cap.ROUND
        }
        val k = r * 0.4f
        c.drawLine(p.x - k, p.y + k, p.x + k, p.y - k, ink)
        ink.strokeWidth = dp(2f)
        c.drawLine(p.x - k * 1.25f, p.y + k * 1.25f, p.x - k * 0.75f, p.y + k * 0.75f, ink)
        drawChip(c, p.x, p.y + r + dp(13f), label, text)
    }

    private fun drawDeleteTarget(c: Canvas, on: Boolean) {
        val p = deletePos()
        val r = if (on) bubbleR * 1.15f else bubbleR * 0.85f
        fill.color = if (on) context.getColor(android.R.color.holo_red_dark) else surface
        fill.alpha = 240
        c.drawCircle(p.x, p.y, r, fill)
        fill.alpha = 255
        val ink = if (on) Color.WHITE else onSurface
        val x = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            style = Paint.Style.STROKE
            strokeWidth = dp(3f)
            strokeCap = Paint.Cap.ROUND
        }
        val k = r * 0.38f
        c.drawLine(p.x - k, p.y - k, p.x + k, p.y + k, x)
        c.drawLine(p.x + k, p.y - k, p.x - k, p.y + k, x)
        drawChip(c, p.x, p.y + r + dp(13f), "Remove", text)
    }

    /** Text on a small rounded backing so it reads over any wallpaper. Returns where it was drawn. */
    private fun drawChip(c: Canvas, x: Float, y: Float, label: String, p: TextPaint, maxDp: Float = 96f): RectF {
        val maxW = min(width * 0.9f, if (p === bigText) width * 0.9f else dp(maxDp))
        val t = TextUtils.ellipsize(label, p, maxW, TextUtils.TruncateAt.END).toString()
        val w = p.measureText(t)
        val padH = dp(6f)
        val h = p.textSize + dp(6f)
        fill.color = surface
        fill.alpha = 225
        val rect = RectF(x - w / 2 - padH, y - h / 2, x + w / 2 + padH, y + h / 2)
        c.drawRoundRect(rect, h / 2, h / 2, fill)
        fill.alpha = 255
        c.drawText(t, x, y + p.textSize / 3, p)
        return rect
    }

    companion object {
        private const val NONE = -1
        private const val HUB = -2
        private const val DELETE = -3
        private const val EDIT = -4
        private const val REVEAL_MS = 70L
        /** The faces close by themselves after this long. */
        private const val FEEL_MS = 4000L
        /** Hold over a folder (or the centre) this long while dragging to open it (or go up). */
        private const val DRAG_OPEN_MS = 450L
    }
}
