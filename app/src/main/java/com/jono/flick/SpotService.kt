package com.jono.flick

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.hypot

/**
 * The touch spot: a small Flick button Flick draws on screen itself (Display over other apps),
 * kept running by a quiet foreground service so there's never an app start. Put a finger on it
 * and draw straight away: the touch goes straight into the ring, in one motion, no tap first.
 *
 * Two windows: the small spot (gets the finger), and a full-screen layer added the moment a
 * finger lands, where the ring is drawn. The spot keeps receiving that finger's movement (a
 * touch belongs to the window it started in) and passes it on. If the stroke ends with the ring
 * open for tapping, the full-screen layer starts taking touches itself until it closes.
 *
 * It can also be two spots, one above the other (setting): Now's "what are you doing?" wheel on
 * top, the apps below. They're placed and moved as one.
 */
class SpotService : Service(), FlickView.Listener {
    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())

    /** What a spot opens. ONE (the single spot): Now's wheel first or the apps, as the setting says. */
    private enum class Role { ONE, NOW, APPS, QUAD }
    private val spots = LinkedHashMap<Role, SpotView>()
    /** The top-left corner of the spot, or of the two together, while it's shown or being moved. */
    private var corner = Pair(0, 0)
    private var layer: FlickView? = null
    private var layerParams: WindowManager.LayoutParams? = null
    private var moving = false
    private var homeShown = true

    // Swiping on the zones widget (its touch layer; see ZoneArm for when it listens).
    private val arm = ZoneArm()
    private var pad: ZonePad? = null
    private var sentinel: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Turning the phone (e.g. a landscape video) squeezed the spot up to fit the short screen,
     * and it stayed there after turning back. Now it's put back at its saved place every time
     * the screen changes.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Store.spotOn(this) && spots.isNotEmpty()) main.post { showSpot() }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WindowManager::class.java)
        startForeground(NOTE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Store.serviceWanted(this) || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_MOVE -> moving = true
            ACTION_OFF -> {
                Store.setSpotOn(this, false)
                if (!Store.serviceWanted(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        if (Store.spotOn(this)) {
            if (Store.spotQuad(this) && spots[Role.QUAD] == null) ZoneLink.requestAll(this) // how each stands now
            showSpot()
        } else {
            removeSpots()
        }
        syncZones()
        startHomeWatch()
        return START_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        main.removeCallbacksAndMessages(null)
        watcher.removeCallbacksAndMessages(null)
        watcherThread.quitSafely()
        runCatching { unregisterReceiver(screen) }
        closeLayer()
        removeSpots()
        removeZones()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- the spot

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun roles() = if (Store.spotQuad(this)) listOf(Role.QUAD) else if (Store.spotPair(this)) listOf(Role.NOW, Role.APPS) else listOf(Role.ONE)

    private fun removeSpots(keep: List<Role> = emptyList()) {
        (spots.keys - keep.toSet()).forEach { r -> spots.remove(r)?.let { runCatching { wm.removeView(it) } } }
    }

    private fun showSpot() {
        val quad = Store.spotQuad(this)
        val size = dp((if (quad) Store.quadSizeDp(this) else Store.spotSizeDp(this)).toFloat()).toInt()
        // The whole screen as it is right now (status and navigation bars included, this
        // orientation). Used only to keep the spot on screen; the saved place is never changed.
        val screen = wm.currentWindowMetrics.bounds
        val pair = Store.spotPair(this)
        // (While they're being dragged, they stay under the finger.)
        val placed = moving && spots.keys == roles().toSet()
        removeSpots(keep = roles())
        if (!placed) {
            corner = if (quad) {
                Store.quadPos(this) ?: quadHome(size, screen.width(), screen.height())
            } else if (pair) {
                val tall = SpotLayout.height(2, size, dp(Store.pairGapDp(this).toFloat()).toInt())
                // Not placed yet: the middle of the screen's width, a little below half way down.
                (Store.pairX(this).takeIf { it >= 0 } ?: ((screen.width() - size) / 2)) to
                    (Store.pairY(this).takeIf { it >= 0 } ?: (screen.height() * 0.6f - tall / 2f).toInt())
            } else {
                (Store.spotX(this).takeIf { it >= 0 } ?: (screen.width() - size - dp(16f).toInt())) to
                    (Store.spotY(this).takeIf { it >= 0 } ?: (screen.height() - size - dp(120f).toInt()))
            }
        }
        layOut(size)
        ringChanged()
        updateSpotVisibility()
    }

    /** Not placed by hand: around the middle of where the spot (or the two) already was. */
    private fun quadHome(size: Int, w: Int, h: Int): Pair<Int, Int> {
        val one = dp(Store.spotSizeDp(this).toFloat())
        val pair = Store.spotPair(this) && Store.pairX(this) >= 0
        val x = if (pair) Store.pairX(this) else Store.spotX(this).takeIf { it >= 0 } ?: (w - size - dp(16f).toInt())
        val y = if (pair) Store.pairY(this) else Store.spotY(this).takeIf { it >= 0 } ?: (h - size - dp(120f).toInt())
        val tall = if (pair) 2 * one + dp(Store.pairGapDp(this).toFloat()) else one
        return (x + (one - size) / 2).toInt() to (y + (tall - size) / 2).toInt()
    }

    /** Puts each spot's window where [corner] says. */
    private fun layOut(size: Int) {
        val screen = wm.currentWindowMetrics.bounds
        val roles = roles()
        val at = SpotLayout.place(
            corner.first, corner.second, roles.size, size, dp(Store.pairGapDp(this).toFloat()).toInt(), screen.width(), screen.height(),
        )
        roles.forEachIndexed { k, role ->
            val v = spots[role] ?: SpotView(this, role)
            v.params.apply {
                width = size
                height = size
                x = at[k].first
                y = at[k].second
            }
            if (role in spots) {
                v.invalidate()
                runCatching { wm.updateViewLayout(v, v.params) }
            } else {
                spots[role] = v
                runCatching { wm.addView(v, v.params) }
            }
        }
    }

    /** Now's ring or an app's zone changed: the spot shows how it stands. */
    fun ringChanged() {
        spots[Role.QUAD]?.readCorners()
        val v = spots[Role.NOW] ?: return
        val ring = Doing.parse(Store.nowRing(this))
        v.glyph = ring?.let { r -> r.on?.let { it.emoji.ifBlank { it.name.take(1) } } ?: Doing.GLYPH_NOTHING }
        v.invalidate()
    }

    private fun updateSpotVisibility() {
        val show = ((homeShown || !Store.spotHomeOnly(this)) && !covered) || moving || layer != null
        spots.values.forEach { it.visibility = if (show) View.VISIBLE else View.GONE }
        updatePad()
    }

    private var covered = false

    private inner class SpotView(ctx: Context, val role: Role) : View(ctx) {
        val params = WindowManager.LayoutParams(
            0, 0,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        /** The Now spot: what's on. Null (no word from Now yet): the Flick symbol. */
        var glyph: String? = null

        private val icon = ctx.getDrawable(R.drawable.ic_hub)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2f)
            color = Color.WHITE
        }
        private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ctx.getColor(R.color.btn_bg) }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ctx.getColor(R.color.btn_text)
            textAlign = Paint.Align.CENTER
        }
        private var downRaw = Recognizer.Pt(0f, 0f)
        private var startPos = Pair(0, 0)

        init {
            contentDescription = when (role) {
                Role.NOW -> "What are you doing?"
                Role.APPS -> "Apps"
                Role.ONE -> "Flick"
                Role.QUAD -> "Flick: media top left, apps top right, Momma bottom left, Now bottom right"
            }
        }

        /** This spot's centre, in screen pixels. */
        private fun centre() = Recognizer.Pt(params.x + params.width / 2f, params.y + params.height / 2f)

        // The four corners: a symbol each (null: Flick's own), what's going on outlined.
        private var glyphs = mapOf<Zone, String>()
        private var lit = setOf<Zone>()
        private var cover: android.graphics.Bitmap? = null
        private var coverOf: String? = null
        private val shape = android.graphics.Path()

        fun readCorners() {
            val now = Doing.parse(Store.nowRing(context))
            val momma = ZoneLink.sent(context, Zone.MOMMA)?.state
            val media = ZoneLink.sent(context, Zone.MEDIA)?.state
            glyphs = mapOf(
                Zone.NOW to (now?.let { r -> r.on?.let { it.emoji.ifBlank { it.name.take(1) } } ?: Doing.GLYPH_NOTHING } ?: "?"),
                Zone.MOMMA to (momma?.glyph?.ifBlank { null } ?: "?"),
                Zone.MEDIA to (media?.glyph?.ifBlank { null } ?: "?"),
            )
            lit = setOfNotNull(
                Zone.NOW.takeIf { now?.up?.phase == "CURRENT" || now?.up?.phase == "LATE" }, // a planned step is waiting
                Zone.MOMMA.takeIf { momma?.on == true },
                Zone.MEDIA.takeIf { media?.on == true },
            )
            val art = media?.art
            if (art != coverOf) {
                coverOf = art
                if (art == null) cover = null
                else Thread {
                    val b = Icons.art(context, art, dp(72f).toInt())
                    main.post { if (coverOf == art) { cover = b; invalidate() } }
                }.start()
            }
            invalidate()
        }

        // White on whatever wallpaper is behind: a soft shadow keeps it readable on light ones.
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = dp(2f)
            strokeCap = Paint.Cap.ROUND
            setShadowLayer(dp(2f), 0f, 0f, 0x99000000.toInt())
        }
        /** The lines between the corners: quieter than the symbols. */
        private val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x73FFFFFF
            strokeWidth = dp(1.5f)
            strokeCap = Paint.Cap.ROUND
            setShadowLayer(dp(1.5f), 0f, 0f, 0x40000000)
        }
        private val clearInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            setShadowLayer(dp(3f), 0f, dp(0.5f), 0x99000000.toInt())
        }

        private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        /** No backgrounds: two faint white lines crossing, and a symbol in each corner (media: its cover). */
        private fun drawClear(c: Canvas) {
            val half = width / 2f
            val end = dp(4f)
            c.drawLine(half, end, half, height - end, divider)
            c.drawLine(end, half, width - end, half, divider)
            Quad.ZONES.forEachIndexed { k, z ->
                val cx = half * (if (k % 2 == 0) 0.5f else 1.5f)
                val cy = half * (if (k < 2) 0.5f else 1.5f)
                val art = cover.takeIf { z == Zone.MEDIA }
                if (art != null) {
                    // The cover fills its corner, up to the lines.
                    val gap = dp(3f)
                    val s = half - gap
                    val l = if (k % 2 == 0) 0f else half + gap
                    val t = if (k < 2) 0f else half + gap
                    val r = FloatArray(8) { dp(6f) }
                    val o = intArrayOf(0, 1, 3, 2)[k]
                    r[2 * o] = width * 0.24f
                    r[2 * o + 1] = width * 0.24f
                    shape.reset()
                    shape.addRoundRect(l, t, l + s, t + s, r, android.graphics.Path.Direction.CW)
                    c.save()
                    c.clipPath(shape)
                    val f = s / minOf(art.width, art.height)
                    c.translate(l + (s - art.width * f) / 2, t + (s - art.height * f) / 2)
                    c.scale(f, f)
                    c.drawBitmap(art, 0f, 0f, coverPaint)
                    c.restore()
                }
                if (z == Zone.APPS) {
                    // Flick's own symbol, without its disc: eight directions around a centre.
                    c.drawCircle(cx, cy, half * 0.07f, line)
                    for (i in 0 until Slot.SLOTS) {
                        val a = Math.toRadians(i * 45.0)
                        val dx = kotlin.math.sin(a).toFloat() * half
                        val dy = -kotlin.math.cos(a).toFloat() * half
                        c.drawLine(cx + dx * 0.17f, cy + dy * 0.17f, cx + dx * 0.26f, cy + dy * 0.26f, line)
                    }
                } else {
                    // ▶ and ⏸ as plain signs, not as emoji in a coloured box.
                    val g = (glyphs[z] ?: "?").let { if (it == "▶" || it == "⏸") it + "\uFE0E" else it }
                    clearInk.textSize = half * (if (art != null) 0.36f else 0.54f)
                    c.drawText(g, cx, cy - (clearInk.ascent() + clearInk.descent()) / 2, clearInk)
                }
                // Something going on there: a dot in its outside corner.
                if (z in lit) {
                    val out = half * 0.14f
                    c.drawCircle(if (k % 2 == 0) out else width - out, if (k < 2) out else height - out, dp(3f), line)
                }
            }
            if (moving) c.drawRoundRect(dp(1f), dp(1f), width - dp(1f), height - dp(1f), half * 0.4f, half * 0.4f, ring)
        }

        private fun drawCorners(c: Canvas) {
            if (Store.quadClear(context)) {
                drawClear(c)
                return
            }
            val gap = dp(2f)
            val half = width / 2f
            val inner = dp(8f)
            val outer = width * 0.24f
            Quad.ZONES.forEachIndexed { k, z ->
                val l = if (k % 2 == 0) gap else half + gap / 2
                val t = if (k < 2) gap else half + gap / 2
                val s = half - gap * 1.5f
                // Rounder on the outside corner, so the four read as one button.
                val r = FloatArray(8) { inner }
                val o = intArrayOf(0, 1, 3, 2)[k] // Path's corners go clockwise from top left
                r[2 * o] = outer
                r[2 * o + 1] = outer
                shape.reset()
                shape.addRoundRect(l, t, l + s, t + s, r, android.graphics.Path.Direction.CW)
                disc.alpha = if (moving) 255 else 210
                c.drawPath(shape, disc)
                val cx = l + s / 2
                val cy = t + s / 2
                val art = cover.takeIf { z == Zone.MEDIA }
                when {
                    z == Zone.APPS -> {
                        val h = (s * 0.36f).toInt()
                        icon?.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
                        icon?.alpha = 255
                        icon?.draw(c)
                    }
                    art != null -> {
                        c.save()
                        c.clipPath(shape)
                        val f = s / minOf(art.width, art.height)
                        c.translate(cx - art.width * f / 2, cy - art.height * f / 2)
                        c.scale(f, f)
                        c.drawBitmap(art, 0f, 0f, null)
                        c.restore()
                        c.drawCircle(cx, cy, s * 0.24f, disc)
                        symbol(c, glyphs[z].orEmpty(), cx, cy, s * 0.26f)
                    }
                    else -> symbol(c, glyphs[z] ?: "?", cx, cy, s * 0.5f)
                }
                if (z in lit || moving) c.drawPath(shape, if (moving) ring else edge)
            }
        }

        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2f)
            color = ctx.getColor(R.color.accent_text)
        }

        private fun symbol(c: Canvas, s: String, x: Float, y: Float, size: Float) {
            ink.textSize = size
            c.drawText(s, x, y - (ink.ascent() + ink.descent()) / 2, ink)
        }

        override fun onDraw(c: Canvas) {
            if (role == Role.QUAD) {
                drawCorners(c)
                return
            }
            val pad = dp(4f).toInt()
            val g = glyph
            if (g != null) {
                disc.alpha = if (moving) 255 else 190
                c.drawCircle(width / 2f, height / 2f, width / 2f - pad, disc)
                ink.textSize = width * 0.44f
                c.drawText(g, width / 2f, height / 2f - (ink.ascent() + ink.descent()) / 2, ink)
            } else {
                icon?.setBounds(pad, pad, width - pad, height - pad)
                icon?.alpha = if (moving) 255 else 190
                icon?.draw(c)
            }
            if (moving) c.drawCircle(width / 2f, height / 2f, width / 2f - dp(1.5f), ring)
        }

        /** Long press (finger still on the spot): pick the spot up and move it with this touch. */
        private val longPress = Runnable {
            closeLayer()
            moving = true
            startPos = grab()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            spots.values.forEach { it.invalidate() }
        }

        /** Where the spots really are now (kept on screen), to move them from there. */
        private fun grab(): Pair<Int, Int> {
            spots.values.firstOrNull()?.let { corner = it.params.x to it.params.y }
            return corner
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (moving) return move(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (layer != null && drawing != null && drawing !== this) return true // a second finger, on the other spot
                    downRaw = Recognizer.Pt(e.rawX, e.rawY)
                    removeCallbacks(longPress)
                    postDelayed(longPress, LONG_PRESS_MS)
                    if (layer?.busy == false) closeLayer() // the last stroke's, about to go
                    val l = (if (role == Role.QUAD) openZone(Quad.at(e.x, e.y, width.toFloat())) else openLayer(role))
                        ?: return true
                    drawing = this
                    l.beginFromSpot(toLayer(l, centre()), raw(l, e).x, raw(l, e).y, e.eventTime)
                }
                else -> layer?.takeIf { drawing === this }?.let { l ->
                    if (e.actionMasked != MotionEvent.ACTION_MOVE ||
                        Math.hypot((e.rawX - downRaw.x).toDouble(), (e.rawY - downRaw.y).toDouble()) > dp(10f)
                    ) removeCallbacks(longPress)
                    val copy = MotionEvent.obtain(e)
                    val off = layerOffset(l)
                    copy.offsetLocation(e.rawX - e.x - off.x, e.rawY - e.y - off.y)
                    l.onTouchEvent(copy)
                    copy.recycle()
                    if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                        drawing = null
                        afterStroke()
                    }
                }
            }
            return true
        }

        /** Placement mode: drag the spot where you want it; letting go saves it. */
        private fun move(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRaw = Recognizer.Pt(e.rawX, e.rawY)
                    startPos = grab()
                }
                MotionEvent.ACTION_MOVE -> {
                    corner = (startPos.first + (e.rawX - downRaw.x)).toInt() to (startPos.second + (e.rawY - downRaw.y)).toInt()
                    layOut(params.width)
                }
                MotionEvent.ACTION_UP -> {
                    // Letting go (after a drag or a tap) saves the place and ends placement.
                    // Placed by hand, so stop snapping it back onto the widget.
                    val (x, y) = grab()
                    if (role == Role.QUAD) {
                        Store.setQuadPos(this@SpotService, x to y)
                        Store.setSpotAuto(this@SpotService, false)
                    } else if (Store.spotPair(this@SpotService)) {
                        Store.setPairPos(this@SpotService, x, y)
                    } else {
                        if (hypot(e.rawX - downRaw.x, e.rawY - downRaw.y) > dp(8f)) Store.setSpotAuto(this@SpotService, false)
                        Store.setSpotPos(this@SpotService, x, y)
                    }
                    moving = false
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    spots.values.forEach { it.invalidate() }
                    updateSpotVisibility()
                }
            }
            return true
        }
    }

    private fun raw(l: View, e: MotionEvent): Recognizer.Pt {
        val off = layerOffset(l)
        return Recognizer.Pt(e.rawX - off.x, e.rawY - off.y)
    }

    private fun toLayer(l: View, screen: Recognizer.Pt): Recognizer.Pt {
        val off = layerOffset(l)
        return Recognizer.Pt(screen.x - off.x, screen.y - off.y)
    }

    /** Where the full-screen layer sits on screen (0,0 once laid out; 0,0 before too). */
    private fun layerOffset(l: View): Recognizer.Pt {
        if (!l.isAttachedToWindow) return Recognizer.Pt(0f, 0f)
        val a = IntArray(2)
        l.getLocationOnScreen(a)
        return Recognizer.Pt(a[0].toFloat(), a[1].toFloat())
    }

    // ---------------------------------------------------------------- the full-screen layer

    /** The spot whose finger is drawing. */
    private var drawing: View? = null

    private fun openLayer(role: Role): FlickView? {
        layer?.let { return it }
        layerZone = null
        val v = FlickView(overlayContext(), Store.menu(this), this)
        // Now's wheel first, from its last ring (cached; never wait for Now), and a fresh one in the background.
        if (role == Role.NOW || (role == Role.ONE && Store.askDoing(this))) {
            v.useDoing(Doing.parse(Store.nowRing(this)))
            NowLink.requestRing(this)
            NowLink.onRing = { r -> if (layer === v) v.updateDoing(r) }
        }
        return addLayer(v)
    }

    /** A zone's own ring. */
    /** The zone whose ring the layer shows; null: the plain spot's. */
    private var layerZone: Zone? = null

    private fun openZone(z: Zone): FlickView? {
        layer?.let { return it }
        val v = ZoneLink.view(overlayContext(), z, this)
        ZoneLink.request(this, z)
        NowLink.onRing = if (z == Zone.NOW) { _ -> if (layer === v) ZoneLink.refresh(this, v) } else null
        layerZone = z
        return addLayer(v)
    }

    private fun overlayContext() = android.view.ContextThemeWrapper(this, R.style.Overlay)

    private fun addLayer(v: FlickView): FlickView? {
        v.spotMode = true
        v.warmIcons()
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        }
        if (runCatching { wm.addView(v, p) }.isFailure) return null
        layer = v
        layerParams = p
        updateSpotVisibility()
        return v
    }

    /** The finger left the spot's stroke: if a ring is now open, let the layer take taps. */
    private fun afterStroke() {
        val l = layer ?: return
        val p = layerParams ?: return
        // Nothing left to show (the stroke launched, cancelled or went nowhere): remove the layer
        // so no trail is ever left over another app.
        if (!l.busy) {
            l.post { if (layer === l && !l.busy) closeLayer() }
            return
        }
        if (p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) {
            p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            runCatching { wm.updateViewLayout(l, p) }
        }
    }

    private fun closeLayer() {
        val l = layer ?: return
        layer = null
        layerParams = null
        drawing = null
        NowLink.onRing = null
        l.idle()
        l.visibility = View.GONE
        runCatching { wm.removeView(l) }
        updateSpotVisibility()
    }

    // ---------------------------------------------------------------- the zones

    /**
     * An unseen window exactly over the zones widget, there only while [ZoneArm] says so. The finger's
     * whole stroke goes to the ring of the zone it landed on.
     */
    private inner class ZonePad(ctx: Context) : View(ctx) {
        val params = WindowManager.LayoutParams(
            0, 0,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            title = "Flick zones"
        }
        var grid: ZoneGrid? = null

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                val g = grid ?: return false
                val i = g.index(e.rawX, e.rawY) ?: return false
                if (layer?.busy == false) closeLayer() // the last stroke's, about to go
                if (layer != null) return true
                val l = openZone(g.zones[i]) ?: return true
                drawing = this
                val (cx, cy) = g.centre(i)
                l.beginFromSpot(toLayer(l, Recognizer.Pt(cx, cy)), raw(l, e).x, raw(l, e).y, e.eventTime)
                return true
            }
            val l = layer?.takeIf { drawing === this } ?: return true
            val copy = MotionEvent.obtain(e)
            val off = layerOffset(l)
            copy.offsetLocation(e.rawX - e.x - off.x, e.rawY - e.y - off.y)
            l.onTouchEvent(copy)
            copy.recycle()
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                drawing = null
                afterStroke()
                updatePad()
            }
            return true
        }
    }

    /**
     * One pixel that only hears that a touch landed somewhere else (Android doesn't say where, for
     * another app's window). Touches on Flick's own windows do come with a place: those don't count.
     */
    private inner class Sentinel(ctx: Context) : View(ctx) {
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE && e.rawX == 0f && e.rawY == 0f) {
                arm.outside(SystemClock.uptimeMillis())
                updatePad()
            }
            return false
        }
    }

    /** Adds, moves or removes the zones' touch layer. */
    private fun syncZones() {
        if (!Store.zoneSwipe(this)) {
            removeZones()
            return
        }
        if (sentinel == null) {
            val s = Sentinel(this)
            val p = WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.START }
            if (runCatching { wm.addView(s, p) }.isSuccess) sentinel = s
        }
        updatePad()
    }

    private fun removeZones() {
        pad?.let { runCatching { wm.removeView(it) } }
        pad = null
        sentinel?.let { runCatching { wm.removeView(it) } }
        sentinel = null
    }

    /** Without hearing touches elsewhere ([sentinel]) the pad could get stuck over things: then never. */
    private fun updatePad() {
        val g = Store.zoneGrid(this)
        val portrait = wm.currentWindowMetrics.bounds.let { it.height() >= it.width() }
        val want = Store.zoneSwipe(this) && sentinel != null && g != null && portrait && zonesHome && arm.armed && !covered && !moving
        val stroke = pad != null && drawing === pad
        if (stroke) return // never pull the window from under a finger
        if (!want || g == null) {
            pad?.let { runCatching { wm.removeView(it) } }
            pad = null
            return
        }
        val v = pad ?: ZonePad(this)
        v.grid = g
        v.params.apply {
            x = g.left
            y = g.top
            width = g.width
            height = g.height
        }
        if (pad == null) {
            if (runCatching { wm.addView(v, v.params) }.isSuccess) pad = v
        } else {
            runCatching { wm.updateViewLayout(v, v.params) }
        }
    }

    /** The zones widget was tapped (so it's showing), and where it is may have changed. */
    fun zonesTapped() {
        if (FlickAccessibility.running) foreground = launcher
        setZonesHome(true)
        arm.widgetTapped()
        updatePad()
    }

    private var zonesHome = false

    /** The launcher itself is in front (not known: no). */
    private fun setZonesHome(on: Boolean) {
        if (zonesHome == on || (on && SystemClock.uptimeMillis() < leftUntil)) return
        zonesHome = on
        arm.home(on, SystemClock.uptimeMillis())
        updatePad()
    }

    private var leftUntil = 0L

    /** Something was just opened from a ring: take the touch layer off now, not when Android reports the app. */
    fun leavingHome() {
        if (!Store.zoneSwipe(this)) return
        setZonesHome(false)
        leftUntil = SystemClock.uptimeMillis() + LEAVE_MS
        main.postDelayed({
            // (Without the accessibility option the regular check does this.)
            val km = getSystemService(android.app.KeyguardManager::class.java)
            if (FlickAccessibility.running && foreground == launcher && !km.isKeyguardLocked) setZonesHome(true)
        }, LEAVE_MS + 50)
    }

    /** The home screen app in use. (Other apps can be home screens too, even Settings; they don't count.) */
    private val launcher: String? by lazy {
        packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName
    }

    // ---------------------------------------------------------------- FlickView.Listener

    override fun onLaunch(app: Slot, route: List<String>, x: Float, y: Float) {
        // Answered what you're doing: "how is it?" comes up over the app, as from the widget.
        val feelAt = layer?.takeIf { it.wantsFeel }?.ringAnchor
        closeLayer()
        if (Actions.run(this, app)) {
            leavingHome()
            if (feelAt != null) runCatching { startActivity(FlickActivity.feelIntent(this, feelAt, app.label)) }
            Store.addNode(this, app)
            if (app is Slot.App) Store.addRecent(this, app.pkg, app.label, route.joinToString(" › "))
            WidgetRenderer.renderAll(this)
        }
    }

    override fun onClose() = closeLayer()

    /** Sends an answer (or a feeling) to Now. */
    override fun onAnswer(a: Doing.Answer, at: Long) {
        if (a.pick == Doing.Pick.NOTE) NowLink.openNote(this, at) else NowLink.send(this, a, at)
    }

    override fun onOpenSettings() {
        closeLayer()
        runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Empty spot: open Flick's panel to fill it (it has the app picker). */
    override fun onEmptySpot(path: List<Int>): Boolean {
        val z = layerZone?.takeIf { it in Wheels.EDITABLE }
        closeLayer()
        startActivity(FlickActivity.emptyIntent(this, path, z))
        return true
    }

    // ---------------------------------------------------------------- home screen only

    private val homePkgs by lazy {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }.toSet()
    }
    @Volatile private var foreground: String? = null

    /**
     * With "only on the home screen": works out which app is in front, on a background thread
     * (never the main one), about once every 0.7 s.
     *
     * Each check only reads the activity events since the previous check (cheap). Every 30 s it
     * instead replays the last 10 minutes from scratch, so a missed event can't leave the spot in
     * the wrong state for long. (Replaying 10 minutes on every check, as before, made Android
     * read its usage records from storage twice a second — heavy enough to slow the whole phone.)
     * With the accessibility option on, Android tells us directly instead (no checking at all).
     */
    private val watcherThread = android.os.HandlerThread("flick-home").apply { start() }
    private val watcher = Handler(watcherThread.looper)
    private val inFront = LinkedHashMap<String, Long>() // "pkg/class" → when it resumed
    private var lastQuery = 0L
    private var lastFull = 0L

    private val homeWatch = object : Runnable {
        override fun run() {
            if (!(Store.spotHomeOnly(this@SpotService) || Store.zoneSwipe(this@SpotService)) || FlickAccessibility.running ||
                !RecentApps.hasAccess(this@SpotService)
            ) {
                if (!FlickAccessibility.running) main.post { setHome(true) }
                return
            }
            val front = runCatching { currentApp() }.getOrNull()
            if (front != null) foreground = front
            val km = getSystemService(android.app.KeyguardManager::class.java)
            val home = !km.isKeyguardLocked && isHome(foreground)
            val zones = !km.isKeyguardLocked && foreground == launcher
            main.post { setHome(home); setZonesHome(zones) }
            watcher.postDelayed(this, 700)
        }
    }

    /** The app in front (runs on the watcher thread). Null if it can't tell. */
    private fun currentApp(): String? {
        val usm = getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val full = now - lastFull > 30_000 || lastQuery == 0L
        if (full) {
            inFront.clear()
            lastFull = now
        }
        val from = if (full) now - 10 * 60_000L else lastQuery
        val ev = usm.queryEvents(from, now + 1000)
        lastQuery = now
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            val key = e.packageName + "/" + e.className
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> inFront[key] = e.timeStamp
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> inFront.remove(key)
            }
        }
        return inFront.maxByOrNull { it.value }?.key?.substringBefore('/')
    }

    /** Flick's own screens count as home (they open over it); unknown counts as home too. */
    private fun isHome(pkg: String?) = pkg == null || pkg in homePkgs || pkg == packageName

    /** From the accessibility option: an app's screen came to the front. */
    fun onAppInFront(pkg: String, cls: String) {
        if (!Store.spotHomeOnly(this) && !Store.zoneSwipe(this)) return
        foreground = pkg
        val km = getSystemService(android.app.KeyguardManager::class.java)
        setHome(!km.isKeyguardLocked && isHome(pkg))
        // See-through screens that open over the home screen for a moment aren't leaving it.
        if (cls.endsWith(".FlickActivity") || cls.endsWith(".FlickPickActivity") || cls.endsWith(".LaunchActivity")) return
        setZonesHome(!km.isKeyguardLocked && pkg == launcher)
    }

    private fun setHome(v: Boolean) {
        if (homeShown == v) return
        homeShown = v
        updateSpotVisibility()
    }

    private fun startHomeWatch() {
        watcher.removeCallbacks(homeWatch)
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isInteractive) watcher.post(homeWatch)
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> {
                    startHomeWatch()
                    // Lock screen pad, before unlocking: show the ring over the lock screen.
                    val km = getSystemService(android.app.KeyguardManager::class.java)
                    if (Store.lockMode(c) == Store.LOCK_PICK_FIRST && km.isKeyguardLocked) openPad()
                }
                // Just unlocked: the pad right after (the other lock screen setting).
                Intent.ACTION_USER_PRESENT -> {
                    if (FlickAccessibility.running && foreground == launcher) setZonesHome(true)
                    if (Store.lockMode(c) == Store.LOCK_UNLOCK_FIRST) openPad()
                }
                else -> {
                    watcher.removeCallbacks(homeWatch)
                    setZonesHome(false)
                }
            }
        }
    }

    private fun openPad() {
        closeLayer()
        runCatching { startActivity(FlickActivity.lockIntent(this)) }
    }

    // ---------------------------------------------------------------- notification

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Touch spot", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Keeps the Flick touch spot ready. You can turn this notification off."
                setShowBadge(false)
            },
        )
        fun action(a: String, code: Int) = PendingIntent.getService(
            this, code, Intent(this, SpotService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_fg)
            .setContentTitle(
                when {
                    Store.spotOn(this) -> "Flick touch spot is on"
                    Store.zoneSwipe(this) -> "Swiping on Flick's zones is on"
                    else -> "Flick lock screen pad is on"
                },
            )
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Move spot", action(ACTION_MOVE, 1)).build())
            .addAction(Notification.Action.Builder(null, "Turn off", action(ACTION_OFF, 2)).build())
            .build()
    }

    companion object {
        private const val NOTE_ID = 7
        /** Hold the spot this long without moving to move it (the ring shows earlier, at the hold time). */
        private const val LONG_PRESS_MS = 900L
        private const val CHANNEL = "spot"
        /** How long an app opened from a ring may take to come up. */
        private const val LEAVE_MS = 1500L
        const val ACTION_MOVE = "com.jono.flick.MOVE_SPOT"
        const val ACTION_OFF = "com.jono.flick.SPOT_OFF"

        var instance: SpotService? = null
            private set

        /** Flick's own ring screen is showing (true) or gone (false): hide the spot meanwhile. */
        fun cover(on: Boolean) {
            instance?.let { s ->
                s.covered = on
                s.updateSpotVisibility()
            }
        }

        /** Starts (or refreshes) the spot if it's turned on and allowed. */
        fun sync(ctx: Context, action: String? = null) {
            if (Store.serviceWanted(ctx) && Settings.canDrawOverlays(ctx)) {
                runCatching {
                    ctx.startForegroundService(Intent(ctx, SpotService::class.java).setAction(action))
                }
            } else {
                ctx.stopService(Intent(ctx, SpotService::class.java))
            }
        }

        fun overlaySettings(ctx: Context): Intent =
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
    }
}

/** Brings the spot back after a restart or an update. */
class SpotBootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) = SpotService.sync(ctx)
}
