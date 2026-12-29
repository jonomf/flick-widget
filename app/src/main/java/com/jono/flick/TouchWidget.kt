package com.jono.flick

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.util.Log
import android.widget.RemoteViews
import android.widget.Toast
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The touch spot's five zones as a real widget that needs no tap first: the home screen itself plays the
 * swipe ([TouchDoc]), then opens [TouchPickActivity] with what was picked. Android 16 and later.
 */
class TouchWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { shown.remove(it) } // after a restart or an update the home screen may have nothing
        ZoneLink.requestAll(ctx)
        renderAll(ctx)
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) = renderAll(ctx)

    override fun onDeleted(ctx: Context, ids: IntArray) = ids.forEach { shown.remove(it) }

    override fun onDisabled(ctx: Context) = RefreshJob.cancelIfUnused(ctx)

    companion object {
        /** What Android calls the text a widget document sends along. */
        const val METADATA = "remotecompose_metadata"

        /** The biggest side drawn: the home screen allows a widget 20 MB of pictures. */
        private const val MAX_PX = 1080

        /** What each widget shows now: sending the same again could interrupt a swipe. */
        private val shown = ConcurrentHashMap<Int, Int>()

        private val latest = AtomicInteger()

        fun renderAll(ctx: Context) {
            val app = ctx.applicationContext
            val mgr = AppWidgetManager.getInstance(app)
            val ids = mgr.getAppWidgetIds(ComponentName(app, TouchWidget::class.java))
            if (ids.isEmpty()) return
            RefreshJob.ensure(app)
            DayLink.prepare(app) // the day opens from the feeling zone
            if (Build.VERSION.SDK_INT < 36) {
                ids.forEach { mgr.updateAppWidget(it, fallback(app)) }
                return
            }
            val d = app.resources.displayMetrics.density
            val turn = latest.incrementAndGet()
            ids.forEach { id ->
                val opts = mgr.getAppWidgetOptions(id)
                val w = (opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320).coerceAtLeast(100) * d).toInt()
                val h = (opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 320).coerceAtLeast(100) * d).toInt()
                val side = minOf(w, h, MAX_PX)
                SceneLoader.load(app, side) { scene ->
                    if (turn != latest.get()) return@load // several apps answer at once: only the last is drawn
                    val views = runCatching {
                        val doc = document(app, w, h, side, scene)
                        if (shown.put(id, doc.contentHashCode()) == doc.contentHashCode()) return@load
                        fromDocument(doc).apply { setOnClickPendingIntent(TouchDoc.PICKED, picked(app)) }
                    }.getOrElse { Log.w("Flick", "first-touch widget", it); fallback(app) }
                    runCatching { mgr.updateAppWidget(id, views) }.onFailure {
                        Log.w("Flick", "first-touch widget", it)
                        shown.remove(id)
                    }
                }
            }
        }

        /** [side]: how big the picture is drawn, at most the widget's shorter side. */
        fun document(ctx: Context, w: Int, h: Int, side: Int, scene: Scene): ByteArray {
            val d = ctx.resources.displayMetrics.density
            val clock = if (DateFormat.is24HourFormat(ctx)) "H:mm" else "h:mm"
            val panel = ctx.getColor(R.color.btn_bg)
            val ink = ctx.getColor(R.color.btn_text)
            val picture = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            Landscape(d * side / minOf(w, h), Landscape.Colors(panel, ink, ctx.getColor(R.color.accent_text)), Store.quadClear(ctx)) {
                DateFormat.format(clock, it).toString()
            }.draw(Canvas(picture), side.toFloat(), scene, System.currentTimeMillis())
            val px = (side * TouchDoc.RING).toInt()
            val rings = TouchDoc.ZONES.map { z ->
                val ring = ring(ctx, z)
                TouchDoc.Ring(
                    RingArt.png(RingArt.draw(ctx, ring ?: Slot.Folder(z.title), px)),
                    if (ring == null) List(TouchDoc.TAP + 1) { "Not connected" } else RingArt.names(ring, z.title, d, minOf(w, h) * TouchDoc.RING),
                )
            }
            val lit = ctx.getColor(R.color.accent_text) and 0xFFFFFF or 0x66000000
            return TouchDoc.build(w, h, d, RingArt.png(picture), rings, TouchDoc.Colors(ctx.getColor(R.color.widget_bg), ink, lit))
        }

        /** The ring [z] has now; null when its app was never heard from. */
        fun ring(ctx: Context, z: Zone): Slot.Folder? = when (z) {
            Zone.APPS -> Store.menu(ctx)
            Zone.FEEL -> if (Store.nowRing(ctx) == null) null else Doing.feelMenu(day = true)
            else -> ZoneLink.wheel(ctx, z)
        }

        /** An activity, so what's picked may open an app. Mutable: the home screen adds what it was. */
        private fun picked(ctx: Context) = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, TouchPickActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

        /** Where it can't be shown: words, and a tap for the ring of everything. */
        private fun fallback(ctx: Context) = RemoteViews(ctx.packageName, R.layout.touch_fallback).apply {
            setOnClickPendingIntent(
                R.id.words,
                PendingIntent.getActivity(
                    ctx, 1, FlickActivity.ringIntent(ctx, Zone.ALL).setAction("touch-fallback"),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }

        /** RemoteViews(DrawInstructions), public since Android 15; by name, as Flick still compiles against 14. */
        fun fromDocument(doc: ByteArray): RemoteViews {
            val kind = Class.forName("android.widget.RemoteViews\$DrawInstructions")
            val builder = Class.forName("android.widget.RemoteViews\$DrawInstructions\$Builder")
            val made = builder.getMethod("build").invoke(builder.getConstructor(List::class.java).newInstance(listOf(doc)))
            return RemoteViews::class.java.getConstructor(kind).newInstance(made)
        }
    }
}

/** A swipe or tap on the first-touch widget: does what was picked, unseen. */
class TouchPickActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TouchDoc.parse(intent.extras?.get(TouchWidget.METADATA)?.toString())?.let { (z, pick) -> runCatching { act(z, pick) } }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun act(z: Zone, pick: Int) {
        val ring = TouchWidget.ring(this, z)
        // A tap, or a zone with nothing in it yet: its full ring (which says what's missing).
        if (pick == TouchDoc.TAP || ring == null) return open(FlickActivity.ringIntent(this, z), z)
        val s = ring.slots[pick]
        when {
            s == null -> if (z != Zone.FEEL) open(FlickActivity.emptyIntent(this, listOf(pick), z.takeIf { it != Zone.APPS }), z)
            s is Slot.Folder && s.answer == null -> open(FlickActivity.ringIntent(this, z, listOf(pick)), z)
            Store.practice(this) -> Toast.makeText(this, "Practice: ${z.title}, ${s.label}", Toast.LENGTH_SHORT).show()
            s is Slot.Folder -> {
                NowLink.send(this, s.answer!!, System.currentTimeMillis())
                Toast.makeText(this, "Feeling sent to Now", Toast.LENGTH_SHORT).show()
            }
            Actions.run(this, s) -> {
                Store.addNode(this, s)
                if (s is Slot.App) Store.addRecent(this, s.pkg, s.label, "")
                WidgetRenderer.renderAll(this)
            }
        }
    }

    /** Opens the ring over its zone: the home screen says where the whole widget is. */
    private fun open(i: Intent, z: Zone) {
        i.sourceBounds = intent.sourceBounds?.let { b ->
            val half = minOf(b.width(), b.height()) / 2
            val k = Quad.ZONES.indexOf(z)
            val x = b.centerX() + if (k < 0) 0 else if (k % 2 == 0) -half / 2 else half / 2
            val y = b.centerY() + if (k < 0) 0 else if (k < 2) -half / 2 else half / 2
            Rect(x - half / 4, y - half / 4, x + half / 4, y + half / 4)
        }
        startActivity(i)
    }
}
