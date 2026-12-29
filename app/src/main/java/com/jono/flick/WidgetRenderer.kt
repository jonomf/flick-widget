package com.jono.flick

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews

class FlickWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ClaudeLink.syncShortcut(ctx)
        WidgetRenderer.renderAll(ctx)
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) =
        WidgetRenderer.renderAll(ctx)

    override fun onDisabled(ctx: Context) = RefreshJob.cancelIfUnused(ctx)
}

/**
 * Draws the widget at every size. The hub (the radial symbol) always opens the flick overlay.
 * Bigger sizes add the top-level items as one-tap shortcuts (ring sizes put each one in its
 * compass position, so the widget doubles as a map of the gesture), then recent launches.
 */
object WidgetRenderer {

    /**
     * Each size's layout and contents. [cells]: shortcut cells; ring = cells sit at their compass
     * positions (all 8), otherwise the first non-empty top-level items in order. Keep the argument
     * order fixed: tools/check_layouts.py reads these lines.
     */
    enum class Kind(
        val layout: Int, val size: SizeF, val label: String,
        val cells: Int, val ring: Boolean, val labels: Boolean, val recents: Int,
    ) {
        TILE(R.layout.widget_tile, SizeF(50f, 50f), "hub", cells = 0, ring = false, labels = false, recents = 0),
        ROW_S(R.layout.widget_row_s, SizeF(150f, 50f), "2 recent apps | hub | 2 recent apps", cells = 4, ring = false, labels = false, recents = 0),
        ROW(R.layout.widget_row, SizeF(220f, 50f), "hub + 5 items", cells = 5, ring = false, labels = false, recents = 0),
        ROW_L(R.layout.widget_row_l, SizeF(320f, 50f), "hub + 8 items", cells = 8, ring = false, labels = false, recents = 0),
        COLUMN(R.layout.widget_column, SizeF(50f, 120f), "hub + 3 items stacked", cells = 3, ring = false, labels = false, recents = 0),
        COLUMN_L(R.layout.widget_column_l, SizeF(50f, 205f), "hub + 5 items stacked", cells = 5, ring = false, labels = false, recents = 0),
        RING(R.layout.widget_ring, SizeF(150f, 120f), "ring of 8 around the hub", cells = 8, ring = true, labels = false, recents = 0),
        WIDE(R.layout.widget_wide, SizeF(250f, 120f), "ring | 2 recent", cells = 8, ring = true, labels = false, recents = 0),
        WIDE_L(R.layout.widget_wide_l, SizeF(340f, 120f), "ring | 4 recent", cells = 8, ring = true, labels = false, recents = 0),
        TALL(R.layout.widget_tall, SizeF(150f, 205f), "ring + 3 recent", cells = 8, ring = true, labels = false, recents = 3),
        RING_L(R.layout.widget_ring_l, SizeF(250f, 205f), "labelled ring", cells = 8, ring = true, labels = true, recents = 0),
        XL_WIDE(R.layout.widget_xl_wide, SizeF(340f, 205f), "labelled ring | 4 recent", cells = 8, ring = true, labels = true, recents = 4),
        XL(R.layout.widget_xl, SizeF(260f, 270f), "labelled ring + 3 recent", cells = 8, ring = true, labels = true, recents = 3);

        /** Cells show the apps you used last (2×1), not menu items. */
        val recentApps: Boolean get() = this == ROW_S

        /** Recent items beside the ring (3×2, 4×2): apps, people or links used last. */
        val sideNodes: Int get() = when (this) { WIDE -> 2; WIDE_L -> 4; else -> 0 }
    }

    private val CELL = intArrayOf(R.id.c0, R.id.c1, R.id.c2, R.id.c3, R.id.c4, R.id.c5, R.id.c6, R.id.c7)
    private val CELL_ICON = intArrayOf(R.id.c0i, R.id.c1i, R.id.c2i, R.id.c3i, R.id.c4i, R.id.c5i, R.id.c6i, R.id.c7i)
    private val CELL_TEXT = intArrayOf(R.id.c0t, R.id.c1t, R.id.c2t, R.id.c3t, R.id.c4t, R.id.c5t, R.id.c6t, R.id.c7t)
    private val SIDE = intArrayOf(R.id.q0, R.id.q1, R.id.q2, R.id.q3)
    private val SIDE_ICON = intArrayOf(R.id.q0i, R.id.q1i, R.id.q2i, R.id.q3i)
    private val SIDE_TEXT = intArrayOf(R.id.q0t, R.id.q1t, R.id.q2t, R.id.q3t)
    private val REC = intArrayOf(R.id.r0, R.id.r1, R.id.r2, R.id.r3)
    private val REC_ICON = intArrayOf(R.id.r0i, R.id.r1i, R.id.r2i, R.id.r3i)
    private val REC_TITLE = intArrayOf(R.id.r0t, R.id.r1t, R.id.r2t, R.id.r3t)
    private val REC_SUB = intArrayOf(R.id.r0s, R.id.r1s, R.id.r2s, R.id.r3s)
    private val REC_PIP = intArrayOf(R.id.r0p, R.id.r1p, R.id.r2p, R.id.r3p)

    private const val ICON_PX = 96
    /** Folders are tiny radial menus of 8 icons, so they get more pixels. */
    private const val FOLDER_PX = 144

    /** True while the flick ring is open over the widget: the widget is drawn blank. */
    private var blank = false

    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, WORKER).apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private const val WORKER = "flick-widget"

    /**
     * Redraws every Flick widget. Always done on a background thread: drawing every icon and
     * asking Android for recent apps can take a second on an older phone, and doing that on the
     * main thread is what makes Android say "Flick isn't responding".
     */
    fun renderAll(ctx: Context) {
        ZonesWidget.renderAll(ctx)
        if (Thread.currentThread().name == WORKER) {
            renderNow(ctx)
        } else {
            val app = ctx.applicationContext
            worker.execute { runCatching { renderNow(app) } }
        }
    }

    /** The last full drawing, re-sent as-is when the buttons come back (nothing to rebuild). */
    private var lastFull: RemoteViews? = null
    /** Something changed while blank, so the cached drawing is out of date. */
    private var dirty = false

    /**
     * Hides the widget's buttons (ring open over it) or shows them again; the background stays.
     * Both are tiny updates (just the buttons' visibility), so the launcher applies them at once;
     * after showing, the full cached drawing is re-sent so the widget stays correct.
     */
    fun setBlank(ctx: Context, on: Boolean) {
        if (blank == on) return
        blank = on
        val app = ctx.applicationContext
        worker.execute {
            runCatching {
                if (on) {
                    sendVisibility(app, View.INVISIBLE)
                } else {
                    sendVisibility(app, View.VISIBLE)
                    val full = lastFull
                    if (full != null && !dirty) send(app, full) else renderAll(app)
                }
            }
        }
    }

    private fun ids(ctx: Context): IntArray =
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, FlickWidget::class.java))

    private fun send(ctx: Context, views: RemoteViews) {
        val ids = ids(ctx)
        if (ids.isNotEmpty()) AppWidgetManager.getInstance(ctx).updateAppWidget(ids, views)
    }

    /** Only the buttons' visibility; the launcher re-applies it onto what's already drawn. */
    private fun sendVisibility(ctx: Context, v: Int) = send(ctx, RemoteViews(Kind.values().associate { k ->
        k.size to RemoteViews(ctx.packageName, k.layout).apply { setViewVisibility(R.id.content, v) }
    }))

    @Synchronized
    private fun renderNow(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ids = mgr.getAppWidgetIds(ComponentName(ctx, FlickWidget::class.java))
        if (ids.isEmpty()) return
        if (blank) {
            dirty = true
            sendVisibility(ctx, View.INVISIBLE)
            return
        }
        RefreshJob.ensure(ctx)
        Icons.clear()
        val menu = Store.menu(ctx)
        val recents = Store.recents(ctx)
        // One bitmap per item, shared by every size's layout (keeps the update small).
        val bitmaps = HashMap<Slot, Bitmap>()
        fun bmp(s: Slot) = bitmaps.getOrPut(s) { Icons.bitmap(ctx, s, if (s is Slot.Folder) FOLDER_PX else ICON_PX) }
        val recentBitmaps = HashMap<String, Bitmap>()
        fun recentBmp(pkg: String) = recentBitmaps.getOrPut(pkg) { Icons.bitmap(ctx, Slot.App(pkg, ""), ICON_PX) }

        val launchable = Store.launchableApps(ctx)
        val lastApps = RecentApps.get(ctx, launchable, 4)
        val lastNodes = RecentApps.nodes(ctx, launchable, 4)

        val views = RemoteViews(Kind.values().associate { k ->
            k.size to fill(ctx, k, menu, recents, lastApps, lastNodes, ::bmp, ::recentBmp)
        })
        lastFull = views
        dirty = false
        mgr.updateAppWidget(ids, views)
    }

    private fun fill(
        ctx: Context, k: Kind, menu: Slot.Folder, recents: List<Store.Recent>, lastApps: List<Slot.App>,
        lastNodes: List<Slot>,
        bmp: (Slot) -> Bitmap, recentBmp: (String) -> Bitmap,
    ): RemoteViews {
        val rv = RemoteViews(ctx.packageName, k.layout)
        rv.setViewVisibility(R.id.content, View.VISIBLE)
        val hubIntent = mutable(ctx, 1, FlickActivity.intent(ctx))
        rv.setOnClickPendingIntent(R.id.hub, hubIntent)

        if (k.recentApps) {
            for (c in 0 until k.cells) {
                val app = lastApps.getOrNull(c)
                if (app == null) {
                    rv.setViewVisibility(CELL[c], View.INVISIBLE)
                    continue
                }
                rv.setViewVisibility(CELL[c], View.VISIBLE)
                rv.setImageViewBitmap(CELL_ICON[c], recentBmp(app.pkg))
                rv.setContentDescription(CELL[c], app.label)
                rv.setOnClickPendingIntent(
                    CELL[c],
                    PendingIntent.getActivity(
                        ctx, 600 + c, LaunchActivity.intent(ctx, app.pkg, app.label, ""),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
            bindUpdate(ctx, rv)
            return rv
        }

        // Which top-level slot each cell shows.
        val slotFor: List<Int?> = if (k.ring) {
            (0 until Slot.SLOTS).toList()
        } else {
            val filled = (0 until Slot.SLOTS).filter { menu.slots[it] != null }
            (0 until k.cells).map { filled.getOrNull(it) }
        }
        for (c in 0 until k.cells) {
            val i = slotFor[c]
            val s = if (i != null) menu.slots[i] else null
            if (i != null && s == null && k.ring) {
                // Empty compass spot: a small dot (style is a setting); tap it to put an app there.
                val style = Store.dotStyle(ctx)
                if (style == Store.DOT_OFF) {
                    rv.setViewVisibility(CELL[c], View.INVISIBLE)
                    continue
                }
                rv.setViewVisibility(CELL[c], View.VISIBLE)
                rv.setImageViewResource(CELL_ICON[c], if (style == Store.DOT_GREY) R.drawable.empty_dot else R.drawable.empty_dot_white)
                rv.setContentDescription(CELL[c], "Empty ${Slot.DIRECTIONS[i]}")
                if (k.labels) rv.setTextViewText(CELL_TEXT[c], "")
                rv.setOnClickPendingIntent(
                    CELL[c],
                    mutable(ctx, 500 + i, FlickActivity.emptyIntent(ctx, listOf(i)).putExtra(WidgetSpot.EXTRA_CELL, i)),
                )
                continue
            }
            if (i == null || s == null) {
                rv.setViewVisibility(CELL[c], View.GONE)
                continue
            }
            rv.setViewVisibility(CELL[c], View.VISIBLE)
            rv.setImageViewBitmap(CELL_ICON[c], bmp(s))
            rv.setContentDescription(CELL[c], s.label)
            if (k.labels) rv.setTextViewText(CELL_TEXT[c], s.label)
            // Ring layouts tell the tap's target which compass cell it was, so the touch spot can
            // find the widget's centre from it (separate request codes: the extras differ).
            val off = if (k.ring) 1000 else 0
            fun cell(i0: Intent) = if (k.ring) i0.putExtra(WidgetSpot.EXTRA_CELL, i) else i0
            val pi = when (s) {
                is Slot.App -> mutable(ctx, off + 100 + i, cell(LaunchActivity.intent(ctx, s.pkg, s.label, "")))
                is Slot.Folder -> mutable(ctx, off + 200 + i, cell(FlickActivity.intent(ctx, listOf(i))))
                is Slot.Contact, is Slot.Link, is Slot.Widget, is Slot.Act -> mutable(ctx, off + 700 + i, cell(LaunchActivity.slotIntent(ctx, s)))
            }
            rv.setOnClickPendingIntent(CELL[c], pi)
        }

        // Beside the ring (3×2, 4×2): the apps, people or links used last.
        for (q in 0 until k.sideNodes) {
            val node = lastNodes.getOrNull(q)
            if (node == null) {
                rv.setViewVisibility(SIDE[q], View.INVISIBLE)
                continue
            }
            rv.setViewVisibility(SIDE[q], View.VISIBLE)
            rv.setImageViewBitmap(SIDE_ICON[q], bmp(node))
            rv.setTextViewText(SIDE_TEXT[q], node.label)
            rv.setContentDescription(SIDE[q], node.label)
            val launch = if (node is Slot.App) LaunchActivity.intent(ctx, node.pkg, node.label, "")
            else LaunchActivity.slotIntent(ctx, node)
            rv.setOnClickPendingIntent(
                SIDE[q],
                PendingIntent.getActivity(ctx, 800 + q, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
        }

        for (r in 0 until k.recents) {
            val item = recents.getOrNull(r)
            if (item == null) {
                rv.setViewVisibility(REC[r], View.GONE)
                continue
            }
            rv.setViewVisibility(REC[r], View.VISIBLE)
            rv.setImageViewBitmap(REC_ICON[r], recentBmp(item.pkg))
            rv.setTextViewText(REC_TITLE[r], item.label)
            rv.setTextViewText(REC_SUB[r], item.route.ifEmpty { "Top level" })
            rv.setOnClickPendingIntent(
                REC[r],
                PendingIntent.getActivity(
                    ctx, 300 + r, LaunchActivity.intent(ctx, item.pkg, item.label, item.route),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            // Pip: remap this app, by tapping (or flicking to) its new spot on the ring.
            rv.setOnClickPendingIntent(REC_PIP[r], mutable(ctx, 400 + r, FlickActivity.assignIntent(ctx, item.pkg, item.label)))
        }

        bindUpdate(ctx, rv)
        return rv
    }

    /** Update symbol when the Widget Updater reports a newer build. Tap: update. */
    fun bindUpdate(ctx: Context, rv: RemoteViews) {
        val updater = if (UpdateStatus.available(ctx)) UpdateStatus.updaterIntent(ctx) else null
        if (updater != null) {
            rv.setViewVisibility(R.id.update, View.VISIBLE)
            rv.setOnClickPendingIntent(
                R.id.update,
                PendingIntent.getActivity(ctx, 4, updater, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
        } else {
            rv.setViewVisibility(R.id.update, View.GONE)
        }
    }

    /**
     * Mutable so the launcher can attach where on screen the tap was (source bounds), which is
     * how the overlay centres itself on the widget. Explicit intent to our own activity.
     */
    private fun mutable(ctx: Context, code: Int, i: Intent): PendingIntent =
        PendingIntent.getActivity(ctx, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    /** Same rule Android uses to pick a layout, so the setup screen can say which one you'll get. */
    fun bestFit(w: Float, h: Float): Kind {
        val fitting = Kind.values().filter { it.size.width <= w && it.size.height <= h }
        return fitting.minByOrNull {
            val dw = w - it.size.width
            val dh = h - it.size.height
            dw * dw + dh * dh
        } ?: Kind.TILE
    }

    fun describeSizes(ctx: Context): String {
        val mgr = AppWidgetManager.getInstance(ctx)
        return mgr.getAppWidgetIds(ComponentName(ctx, FlickWidget::class.java)).joinToString("\n") { id ->
            val o = mgr.getAppWidgetOptions(id)
            val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            val k = bestFit(w.toFloat(), h.toFloat())
            "• ${w}×${h} dp → ${k.name} (${k.label})"
        }.ifEmpty { "No Flick widget on your home screen yet." }
    }
}
