package com.jono.flick

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.view.WindowManager
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * The see-through overlay the widget opens. It covers the whole screen with a [FlickView], centred
 * on the widget that was tapped (Android tells us where via the intent's source bounds).
 */
class FlickActivity : Activity(), FlickView.Listener {
    private lateinit var view: FlickView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_LOCK, false)) setShowWhenLocked(true)
        window.setDecorFitsSystemWindows(false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        start(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        entering = false
        setShowWhenLocked(intent.getBooleanExtra(EXTRA_LOCK, false))
        setIntent(intent)
        start(intent)
    }

    /** Set when the remap pip (or sharing a link to Flick) opened us: the chosen spot gets this. */
    private var assignApp: Slot? = null
    private lateinit var root: FrameLayout
    private var panelView: View? = null

    /** Opened by the lock screen setting (before or right after unlocking). */
    private var lockPad = false

    private fun start(i: Intent) {
        if (::view.isInitialized) view.idle() // the old view's timers must not close the new one
        lockPad = i.getBooleanExtra(EXTRA_LOCK, false)
        assignApp = i.getStringExtra(EXTRA_ASSIGN_SLOT)?.let { Store.slotFromJson(it) }
            ?: i.getStringExtra(EXTRA_ASSIGN_PKG)?.let { Slot.App(it, i.getStringExtra(EXTRA_ASSIGN_LABEL) ?: it) }
        val feel = i.getBooleanExtra(EXTRA_FEEL, false)
        val pathIn = i.getIntArrayExtra(EXTRA_PATH)
        // A zone (the zones widget, or an app's own widget shown as its ring): that ring and nothing else.
        // From Now's widget: the doing ring straight away, whatever "Always start with the Now wheel" says.
        val wheel = i.action == Doing.ACTION_WHEEL
        // (With the four corners, the same Now wheel as the corner's.)
        val zone = Zone.of(i.getStringExtra(Zones.EXTRA_ZONE)) ?: if (wheel && Store.spotQuad(this)) Zone.NOW else null
        editing = zone?.takeIf { it in Wheels.EDITABLE }
        // A folder tapped on the widget too: the doing ring, then that folder.
        val front = zone == null && !feel && assignApp == null && !i.hasExtra(EXTRA_EMPTY)
        // "What are you doing?" first: from Now's last ring (cached; never wait for Now).
        val ask = front && (wheel || Store.askDoing(this))
        val ring = if (ask) Doing.parse(Store.nowRing(this)) else null
        view = if (zone != null) ZoneLink.view(this, zone, this)
        else FlickView(this, Store.menu(this), this, assign = assignApp != null).apply {
            carry = assignApp
            locked = lockPad
            overLock = lockPad && getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
            useDoing(ring, pathIn?.toList().orEmpty())
        }
        if (ask) {
            NowLink.requestRing(this) // a fresh one, in the background
            val v0 = view
            NowLink.onRing = { r -> if (view === v0) v0.updateDoing(r) }
        }
        if (zone != null) {
            ZoneLink.request(this, zone) // a fresh one, in the background
            ZoneLink.tapped(this, i)
            val v0 = view
            NowLink.onRing = if (zone == Zone.NOW) { _ -> if (view === v0 && v0.visibility == View.VISIBLE) ZoneLink.refresh(this, v0) } else null
        }
        view.warmIcons() // icon bitmaps in the background, ready before the ring shows
        root = FrameLayout(this).apply { addView(view, FrameLayout.LayoutParams(-1, -1)) }
        setContentView(root)
        val (sx, sy) = if (wheel) 0f to wheelY(i.sourceBounds) else if (zone != null) zoneCentre(i.sourceBounds) else widgetCentre(i.sourceBounds)
        val path = i.getIntArrayExtra(EXTRA_PATH)?.toList().orEmpty()
        val empty = i.getIntArrayExtra(EXTRA_EMPTY)?.toList()
        WidgetSpot.seenFrom(this, i, plainHub = zone == null && !wheel && path.isEmpty() && empty == null && assignApp == null)
        val v = view
        // Source bounds are screen coordinates; convert once this view has its real size and place.
        whenLaidOut(v) {
            if (v !== view) return@whenLaidOut // a newer tap replaced this view
            // Show as soon as the opening animation ends (onEnterAnimationComplete); if the
            // launcher gives none (e.g. we were already open), shortly after.
            v.postDelayed({ v.reveal() }, if (entering) 220L else 0L)
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            val at = Recognizer.Pt(sx - loc[0], sy - loc[1])
            when {
                // Over an app just opened: the faces, where the rings were.
                feel -> {
                    v.openFeel(
                        Recognizer.Pt(i.getFloatExtra(EXTRA_FEEL_X, v.width / 2f), i.getFloatExtra(EXTRA_FEEL_Y, v.height / 2f)),
                        i.getStringExtra(EXTRA_FEEL_NAME),
                    )
                    v.reveal()
                }
                // An empty dot on the widget: offer to put an app there (if it's still empty).
                empty != null && menuNow().at(empty.dropLast(1))?.slots?.getOrNull(empty.last()) == null ->
                    onEmptySpot(empty)
                // Now's widget: level with the button tapped there, in the middle of the screen's width.
                wheel -> v.openRing(emptyList(), Recognizer.Pt(v.width / 2f, at.y))
                // Lock screen pad: the ring straight away, a little below the middle.
                lockPad -> {
                    v.openRing(emptyList(), Recognizer.Pt(v.width / 2f, v.height * 0.6f))
                    v.reveal()
                }
                path.isEmpty() && assignApp == null && !i.getBooleanExtra(EXTRA_RING, false) -> v.arm(at)
                else -> v.openRing(if (ring != null) emptyList() else path, at)
            }
        }
    }

    /**
     * Where the tapped widget is, in screen pixels. Launchers sometimes pass no position or an
     * empty one (0,0 — the top-left corner); then use the last good position, else low-centre.
     */
    /** True from creation until the window's opening animation has finished. */
    private var entering = true

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        entering = false
        if (::view.isInitialized) view.reveal()
    }

    private fun widgetCentre(b: Rect?): Pair<Float, Float> {
        val dm = resources.displayMetrics
        val prefs = getSharedPreferences("flick", MODE_PRIVATE)
        if (b != null && onScreen(b)) {
            prefs.edit().putFloat("anchor_x", b.exactCenterX()).putFloat("anchor_y", b.exactCenterY()).apply()
            return b.exactCenterX() to b.exactCenterY()
        }
        return prefs.getFloat("anchor_x", dm.widthPixels / 2f) to prefs.getFloat("anchor_y", dm.heightPixels * 0.7f)
    }

    /** A tapped view's bounds that can be right (launchers sometimes pass none, or an empty one). */
    private fun onScreen(b: Rect): Boolean {
        val dm = resources.displayMetrics
        return !b.isEmpty && b.width() > 4 && b.height() > 4 &&
            b.centerX() in 1 until dm.widthPixels && b.centerY() in 1 until dm.heightPixels
    }

    /** The middle of the tapped zone (kept apart from the Flick widget's own place). */
    private fun zoneCentre(b: Rect?): Pair<Float, Float> {
        val dm = resources.displayMetrics
        return if (b != null && onScreen(b)) b.exactCenterX() to b.exactCenterY()
        else dm.widthPixels / 2f to dm.heightPixels * 0.5f
    }

    /**
     * How far down the screen the button on Now's widget is. Remembered apart from Flick's own
     * widget ("anchor"), which that button says nothing about.
     */
    private fun wheelY(b: Rect?): Float {
        val prefs = getSharedPreferences("flick", MODE_PRIVATE)
        if (b != null && onScreen(b)) {
            prefs.edit().putFloat("now_wheel_y", b.exactCenterY()).apply()
            return b.exactCenterY()
        }
        return prefs.getFloat("now_wheel_y", resources.displayMetrics.heightPixels * 0.5f)
    }

    /** Runs [then] once [v] has been laid out (right away if it already has). */
    private fun whenLaidOut(v: View, then: () -> Unit) {
        if (v.isLaidOut && v.width > 0 && v.height > 0) {
            then()
            return
        }
        v.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(x: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, orr: Int, ob: Int) {
                if (x.width == 0 || x.height == 0) return
                x.removeOnLayoutChangeListener(this)
                x.post(then)
            }
        })
    }

    override fun onLaunch(app: Slot, route: List<String>, x: Float, y: Float) {
        val km = getSystemService(android.app.KeyguardManager::class.java)
        if (lockPad && km.isKeyguardLocked) {
            // Picked before unlocking: Android's own unlock (your pattern) comes up; the app
            // opens only once it succeeds.
            view.visibility = View.INVISIBLE
            km.requestDismissKeyguard(this, object : android.app.KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = launchNow(app, route, x, y)
                override fun onDismissCancelled() = onClose()
                override fun onDismissError() = onClose()
            })
            return
        }
        launchNow(app, route, x, y)
    }

    private fun launchNow(app: Slot, route: List<String>, x: Float, y: Float) {
        WidgetRenderer.setBlank(this, false)
        val opts = ActivityOptions.makeScaleUpAnimation(view, x.toInt(), y.toInt(), 1, 1)
        // Clear the trail now: a slow-starting app can leave this window on screen a while.
        view.visibility = View.INVISIBLE
        val feel = view.wantsFeel && !lockPad
        val at = view.ringAnchor
        val ok = Actions.run(this, app, opts.toBundle(), browse = editing == Zone.MEDIA)
        if (ok) SpotService.instance?.leavingHome()
        if (ok) Store.addNode(this, app)
        if (ok && app is Slot.App) {
            Store.addRecent(this, app.pkg, app.label, route.joinToString(" › "))
            WidgetRenderer.renderAll(this)
        }
        if (ok && feel) {
            // Answered what you're doing: "how is it?" comes up over the app, for a few seconds.
            feelPending = true
            runCatching { startActivity(feelIntent(this, at, app.label)) }.onFailure { feelPending = false }
            if (feelPending) return
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    /** Remap pip: put the app on the chosen spot (an app there is replaced; folders stay). */
    override fun onAssign(path: List<Int>) {
        val app = assignApp ?: return
        val menu = Store.menu(this)
        val folder = menu.at(path.dropLast(1)) ?: return
        val old = folder.slots[path.last()]
        if (old !is Slot.Folder) {
            folder.slots[path.last()] = app
            Store.saveMenu(this, menu)
            WidgetRenderer.renderAll(this)
            val where = menu.describe(path)
            val replaced = old is Slot.App && (app !is Slot.App || old.pkg != app.pkg)
            val msg = "${app.label} → $where" + if (replaced) " (was ${old?.label})" else ""
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
        onClose()
    }

    /** A stroke ended on an empty spot: offer to put an app there (then open it). */
    override fun onEmptySpot(path: List<Int>): Boolean {
        if (lockPad) return false // no editing from the lock screen
        panelView?.let { root.removeView(it) }
        val menu = menuNow()
        val where = menu.describe(path)
        view.visibility = View.INVISIBLE
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        lateinit var panel: FrameLayout
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.panel_bg)
            setPadding(dp(16), dp(16), dp(16), 0)
            isClickable = true // taps inside don't close
        }
        card.addView(TextView(this).apply {
            text = "$where is empty"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(R.color.widget_text))
        })
        card.addView(TextView(this).apply {
            text = if (editing != null) if (editing == Zone.MEDIA && path.size > 1) "Pick an app to put there." else "Pick what goes there." else "Pick an app to put there. It opens right away."
            textSize = 13f
            setTextColor(getColor(R.color.widget_subtext))
            setPadding(0, dp(2), 0, dp(4))
        })
        val newFolder = { _: View ->
            Dialogs.folderName(this, "Folder") { name ->
                val fresh = menuNow()
                val folder = fresh.at(path.dropLast(1))
                if (folder != null && folder.slots[path.last()] == null) {
                    folder.slots[path.last()] = Slot.Folder(name)
                    saveNow(fresh)
                    WidgetRenderer.renderAll(this)
                }
                // Show the new (empty) folder's ring: tap its dots to fill it.
                root.removeView(panel)
                view.useMenu(fresh)
                view.visibility = View.VISIBLE
                view.openRing(path, Recognizer.Pt(view.width / 2f, view.height / 2f))
            }
        }
        val newPerson = { _: View ->
            picking = true
            PickContactActivity.start(this) { p ->
                picking = false
                if (p != null) {
                    val fresh = menuNow()
                    val folder = fresh.at(path.dropLast(1))
                    if (folder != null && folder.slots[path.last()] == null) {
                        folder.slots[path.last()] = p
                        saveNow(fresh)
                        WidgetRenderer.renderAll(this)
                        Toast.makeText(this, "${Actions.actionVerb(p.action)} ${p.name} → $where", Toast.LENGTH_SHORT).show()
                    }
                }
                onClose()
            }
        }
        val newLink = { _: View ->
            picking = true // its picture picker may cover us
            Dialogs.link(this, onCancel = { picking = false }) { l ->
                picking = false
                val fresh = menuNow()
                val folder = fresh.at(path.dropLast(1))
                if (folder != null && folder.slots[path.last()] == null) {
                    folder.slots[path.last()] = l
                    saveNow(fresh)
                    WidgetRenderer.renderAll(this)
                    Toast.makeText(this, "${l.name} → $where", Toast.LENGTH_SHORT).show()
                }
                onClose()
            }
        }
        val newWidget = { _: View ->
            HostedWidgets.choose(this) { w ->
                if (editing != null) {
                    place(path, w, panel)
                } else {
                    val fresh = menuNow()
                    val folder = fresh.at(path.dropLast(1))
                    if (folder != null && folder.slots[path.last()] == null) {
                        folder.slots[path.last()] = w
                        saveNow(fresh)
                        Toast.makeText(this, "${w.label} → $where", Toast.LENGTH_SHORT).show()
                    }
                    // Opens right away, like an app: the first time, Android asks to allow it.
                    onLaunch(w, fresh.names(path.dropLast(1)), card.width / 2f, card.top.toFloat())
                }
            }
        }
        val picker = AppPicker(this, newFolder, newPerson, newLink, newWidget) { app, _ ->
            if (editing != null) {
                place(path, app, panel)
                return@AppPicker
            }
            val fresh = menuNow()
            val folder = fresh.at(path.dropLast(1))
            if (folder != null && folder.slots[path.last()] == null) {
                folder.slots[path.last()] = app
                saveNow(fresh)
                Toast.makeText(this, "${app.label} → $where", Toast.LENGTH_SHORT).show()
            }
            val c = card
            onLaunch(app, fresh.names(path.dropLast(1)), c.width / 2f, c.top.toFloat())
        }.apply { this.menu = menu }
        val z = editing
        val high = (resources.displayMetrics.heightPixels * 0.62f).toInt()
        if (z == null || (z == Zone.MEDIA && path.size > 1)) {
            // The apps, or a folder on Media's wheel (Music, Audiobooks, Podcasts…): straight to the app list.
            card.addView(picker, LinearLayout.LayoutParams(-1, high))
        } else {
            // A wheel: what its app offers, in a grid; the usual picker is one tap away.
            val box = FrameLayout(this)
            box.addView(
                WheelPicker(this, ZoneLink.options(this, z), menu, onNewFolder = { newFolder(box) }, onMore = {
                    box.removeAllViews()
                    box.addView(picker, FrameLayout.LayoutParams(-1, -1))
                }) { s -> place(path, s, panel) },
                FrameLayout.LayoutParams(-1, -1),
            )
            card.addView(box, LinearLayout.LayoutParams(-1, high))
        }

        panel = FrameLayout(this).apply {
            setBackgroundColor(0x88000000.toInt())
            setOnClickListener { onClose() }
            addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                setMargins(dp(8), 0, dp(8), dp(8))
            })
            // Stay above the navigation bar and the keyboard.
            setOnApplyWindowInsetsListener { v, insets ->
                val b = insets.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.navigationBars()).bottom
                v.setPadding(0, 0, 0, b)
                insets
            }
        }
        root.addView(panel, FrameLayout.LayoutParams(-1, -1))
        panelView = panel
        panel.requestApplyInsets()
        return true
    }

    /** The wheel being edited; null: the apps. */
    private var editing: Zone? = null

    private fun menuNow(): Slot.Folder = editing?.let { ZoneLink.wheel(this, it) ?: Slot.Folder(it.title) } ?: Store.menu(this)

    private fun saveNow(m: Slot.Folder) {
        val z = editing
        if (z != null) Store.setWheel(this, z, m) else Store.saveMenu(this, m)
    }

    /** Puts [s] on a wheel's empty spot and shows the ring with it (without doing it). */
    private fun place(path: List<Int>, s: Slot, panel: View) {
        val m = menuNow()
        val folder = m.at(path.dropLast(1))
        if (folder != null && folder.slots[path.last()] == null) {
            folder.slots[path.last()] = s
            saveNow(m)
            Toast.makeText(this, "${s.label} → ${m.describe(path)}", Toast.LENGTH_SHORT).show()
        }
        root.removeView(panel)
        view.useMenu(menuNow())
        view.visibility = View.VISIBLE
        view.openRing(path.dropLast(1), Recognizer.Pt(view.width / 2f, view.height / 2f))
        view.reveal()
        WidgetRenderer.renderAll(this)
    }

    /** Sends an answer (or a feeling) to Now. */
    override fun onAnswer(a: Doing.Answer, at: Long) {
        if (!NowLink.open(this, a, at)) NowLink.send(this, a, at)
    }

    /** The faces were asked for over the app just opened: don't close when that app covers us. */
    private var feelPending = false

    override fun onResume() {
        super.onResume()
        feelPending = false
    }

    override fun onBackPressed() {
        onClose()
    }

    override fun onClose() {
        // Bring the widget's buttons back now, not when Android gets round to destroying us.
        WidgetRenderer.setBlank(this, false)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    /** While the ring is on screen, blank the widget under it so its icons don't show twice. */
    override fun onRingShown(shown: Boolean) = WidgetRenderer.setBlank(this, shown)

    // While this screen is up, the touch spot steps aside (it would float over the ring).
    override fun onStart() {
        super.onStart()
        SpotService.cover(true, this)
    }

    override fun onOpenSettings() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        onClose()
    }

    override fun keepOpen(on: Boolean) {
        picking = on
    }

    override fun onDestroy() {
        NowLink.onRing = null
        WidgetRenderer.setBlank(this, false)
        SpotService.cover(false, this) // never leave the spot hidden
        super.onDestroy()
    }

    /** True while the contact picker is on top (so leaving doesn't close us). */
    private var picking = false

    // Leaving (home button, another app on top): close, so the next widget tap starts fresh.
    override fun onStop() {
        super.onStop()
        SpotService.cover(false, this)
        if (!picking) WidgetRenderer.setBlank(this, false)
        if (!isFinishing && !picking && !feelPending) finish()
    }

    companion object {
        const val EXTRA_PATH = "path"

        /** One zone's ring. */
        fun zoneIntent(ctx: Context, z: Zone): Intent = intent(ctx).putExtra(Zones.EXTRA_ZONE, z.id)

        /** [z]'s ring already showing (no flick from the start), at [path] in it. */
        fun ringIntent(ctx: Context, z: Zone, path: List<Int> = emptyList()): Intent =
            intent(ctx, path).putExtra(Zones.EXTRA_ZONE, z.id).putExtra(EXTRA_RING, true)

        private const val EXTRA_RING = "ring"
        private const val EXTRA_EMPTY = "empty"
        private const val EXTRA_LOCK = "lock"
        private const val EXTRA_FEEL = "feel"
        private const val EXTRA_FEEL_X = "feel_x"
        private const val EXTRA_FEEL_Y = "feel_y"
        private const val EXTRA_FEEL_NAME = "feel_name"

        /** The faces by themselves at [at] (view coordinates), over [opened] just opened. */
        fun feelIntent(ctx: Context, at: Recognizer.Pt, opened: String): Intent =
            intent(ctx).putExtra(EXTRA_FEEL, true).putExtra(EXTRA_FEEL_X, at.x).putExtra(EXTRA_FEEL_Y, at.y)
                .putExtra(EXTRA_FEEL_NAME, opened)

        /** The Flick pad with the lock screen (the lock screen setting). */
        fun lockIntent(ctx: Context): Intent = intent(ctx).putExtra(EXTRA_LOCK, true)

        /** An empty spot tapped on the widget: straight to the app picker for it. */
        fun emptyIntent(ctx: Context, path: List<Int>, zone: Zone? = null): Intent =
            intent(ctx).putExtra(EXTRA_EMPTY, path.toIntArray()).apply { if (zone != null) putExtra(Zones.EXTRA_ZONE, zone.id) }
        private const val EXTRA_ASSIGN_PKG = "assign_pkg"
        private const val EXTRA_ASSIGN_LABEL = "assign_label"
        private const val EXTRA_ASSIGN_SLOT = "assign_slot"

        /** Opens the top ring to choose where [slot] goes (e.g. a link shared to Flick). */
        fun assignSlotIntent(ctx: Context, slot: Slot): Intent =
            intent(ctx).putExtra(EXTRA_ASSIGN_SLOT, Store.slotToJson(slot))

        /** Opens the top ring to choose where [pkg] goes (the widget's remap pip). */
        fun assignIntent(ctx: Context, pkg: String, label: String): Intent =
            intent(ctx).putExtra(EXTRA_ASSIGN_PKG, pkg).putExtra(EXTRA_ASSIGN_LABEL, label)

        fun intent(ctx: Context, path: List<Int> = emptyList()): Intent =
            Intent(ctx, FlickActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .apply { if (path.isNotEmpty()) putExtra(EXTRA_PATH, path.toIntArray()) }
    }
}
