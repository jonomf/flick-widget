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
        HabitLink.requestAll(ctx)
        renderAll(ctx)
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) = renderAll(ctx)

    override fun onDeleted(ctx: Context, ids: IntArray) = ids.forEach { shown.remove(it) }

    override fun onDisabled(ctx: Context) = RefreshJob.cancelIfUnused(ctx)

    companion object {
        /** What Android calls the text a widget document sends along. */
        const val METADATA = "remotecompose_metadata"

        /** The home screen allows a widget 20 MB of pictures. */
        private const val MOST_BYTES = 18_000_000L
        /** The biggest side drawn. */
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
                val habits = HabitLink.all(app)
                val garden = GardenLink.get(app)
                val side = minOf(side(w, h, bars(w, h, d, habits, garden).total), MAX_PX)
                val named = garden?.shown(w / d)?.plants.orEmpty().map { it.name }
                SceneLoader.load(app, side, named) { scene ->
                    if (turn != latest.get()) return@load // several apps answer at once: only the last is drawn
                    val views = runCatching {
                        val doc = document(app, w, h, side, scene, habits, garden)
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

        /** The bars' heights in pixels, each with the gap under it; 0 for one that isn't there. */
        class Tall(val garden: Int, val habits: Int) {
            val total get() = garden + habits
        }

        fun bars(w: Int, h: Int, d: Float, habits: List<Habit>, garden: Garden?): Tall =
            Bars.of(w / d, h / d, garden != null, habits.isNotEmpty()).let { Tall((it.garden * d).toInt(), (it.habits * d).toInt()) }

        /** The zones' square: what the bars leave. */
        fun side(w: Int, h: Int, bar: Int): Int = minOf(w, h - bar)

        /**
         * [side]: how big the picture is drawn, at most the zones' own size. [buttons]: on the zones, besides the
         * bars' own.
         */
        fun document(
            ctx: Context, w: Int, h: Int, side: Int, scene: Scene,
            habits: List<Habit> = emptyList(), garden: Garden? = null, buttons: List<TouchDoc.Tap> = tileTaps(scene.tiles.map { it.first }),
        ): ByteArray {
            val d = ctx.resources.displayMetrics.density
            val tall = bars(w, h, d, habits, garden)
            val bar = tall.total
            val box = side(w, h, bar)
            val clock = if (DateFormat.is24HourFormat(ctx)) "H:mm" else "h:mm"
            val panel = ctx.getColor(R.color.btn_bg)
            val ink = ctx.getColor(R.color.btn_text)
            val picture = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            Landscape(d * side / box, Landscape.Colors(panel, ink, ctx.getColor(R.color.accent_text)), Store.quadClear(ctx), mediaTiles = true) {
                DateFormat.format(clock, it).toString()
            }.draw(Canvas(picture), side.toFloat(), scene, System.currentTimeMillis())
            val tree = TouchTree.of(TouchDoc.ZONES.map { it to ring(ctx, it) }, if (Build.VERSION.SDK_INT < 37) TouchTree.MOST_16 else TouchTree.MOST)
            val items = tree.nodes.flatMap { it.folder?.slots.orEmpty().filterNotNull() }
            val u = TouchDoc.scale(w, h, d)
            val tiles = RingArt.tiles(ctx, items, u, MOST_BYTES - 4L * side * side - 4L * w * bar)
            // The items' tiles, in the order they're drawn.
            var tile = TouchDoc.ITEMS
            val drawn = tree.nodes.map { n -> List(Slot.SLOTS) { i -> if (n.folder?.slots?.get(i) == null) null else tile++ } }
            val at = tree.nodes.withIndex().associate { (k, n) -> (n.zone to n.path) to k }
            val nodes = tree.nodes.mapIndexed { k, n ->
                // Empty spots only show where something can be put.
                val empty = if (n.zone == Zone.APPS && n.folder?.live == null) TouchDoc.DOT else TouchDoc.BLANK
                val names = RingArt.names(n, u)
                TouchDoc.Node(
                    n.zone, n.path, drawn[k].map { it ?: empty },
                    List(Slot.SLOTS) { i -> RingArt.target(n, i) { zone, path, slot -> at[zone to path]?.let { drawn[it][slot] } } },
                    names, RingArt.widths(names, u), n.into.toList(),
                )
            }
            val accent = ctx.getColor(R.color.accent_text)
            val colors = TouchDoc.Colors(ctx.getColor(R.color.widget_bg), ctx.getColor(R.color.widget_text), accent, panel, accent and 0xFFFFFF or 0x66000000)
            val gap = (Habits.GAP * d).toInt()
            val taps = buttons.toMutableList()
            val strip = if (bar == 0) null else {
                // Both bars as one picture, the garden on top.
                val art = Bitmap.createBitmap(w, bar - gap, Bitmap.Config.ARGB_8888)
                val c = Canvas(art)
                if (garden != null && tall.garden > 0) {
                    GardenBar(d, panel, ink, Store.quadClear(ctx)).draw(c, w.toFloat(), (tall.garden - gap).toFloat(), garden) { scene.photos[People.key(it)] }
                    val shown = garden.shown(w / d)
                    val ids = shown.plants.map { Garden.tap(it) } + if (shown.more > 0 || shown.spots == 0) listOf(Garden.ALL) else emptyList()
                    taps += row(ids, 0, tall.garden, bar, gap)
                }
                if (tall.habits > 0) {
                    val high = tall.habits - gap
                    val part = HabitBar.draw(w, high, d, habits, panel, ink, Store.quadClear(ctx)) { pkg ->
                        runCatching { Icons.bitmap(ctx, Slot.App(pkg, ""), high) }.getOrNull()
                    }
                    c.drawBitmap(part, 0f, tall.garden.toFloat(), null)
                    part.recycle()
                    taps += row(habits.map { it.tap }, tall.garden, tall.habits, bar, gap)
                }
                TouchDoc.Bar(bar, RingArt.png(art).also { art.recycle() })
            }
            return TouchDoc.build(w, h, d, RingArt.png(picture), tiles, nodes, colors, strip, taps, TouchDoc.Feel(Store.dwellMs(ctx) / 1000f, Store.haptics(ctx)))
        }

        /** [ids] side by side on the bar that starts at [top] and is [high] with the [gap] under it, of [bar] altogether (pixels). */
        private fun row(ids: List<String>, top: Int, high: Int, bar: Int, gap: Int): List<TouchDoc.Tap> = ids.mapIndexed { k, id ->
            TouchDoc.Tap(
                id, true, k / ids.size.toFloat(), top / bar.toFloat(), (k + 1) / ids.size.toFloat(), (top + high) / bar.toFloat(),
                gap / bar.toFloat(),
            )
        }

        /** Before a media tile's type, in its [TouchDoc.Tap]'s id. */
        const val TILE_TAP = "media/"

        /** Media's tiles as buttons, right where [Landscape] draws them. */
        fun tileTaps(tiles: List<Zones.Tile>): List<TouchDoc.Tap> = tiles.mapNotNull { t ->
            MediaArc.at(t.type)?.let { (x, y) -> TouchDoc.Tap(TILE_TAP + t.type, false, x, y, x + MediaArc.SIDE, y + MediaArc.SIDE) }
        }

        /** The ring [z] has now; null when its app was never heard from. */
        fun ring(ctx: Context, z: Zone): Slot.Folder? = when (z) {
            Zone.APPS -> Store.menu(ctx)
            Zone.FEEL -> if (Store.nowRing(ctx) == null) null else Doing.feelMenu(day = true)
            Zone.MEDIA -> ZoneLink.wheel(ctx, z)?.let { Wheels.tileAppsFirst(it, ZoneLink.sent(ctx, z)?.tiles.orEmpty()) }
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
        val key = intent.extras?.get(TouchWidget.METADATA)?.toString()
        TouchDoc.parse(key)?.let { p -> runCatching { act(p) } }
        TouchDoc.parseTap(key)?.let { id -> runCatching { tap(id) } }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    /** One of the widget's own buttons ([TouchDoc.Tap]). */
    private fun tap(id: String) {
        if (Store.practice(this)) {
            val what = HabitLink.all(this).firstOrNull { it.tap == id }?.label
                ?: GardenLink.get(this)?.plants?.firstOrNull { Garden.tap(it) == id }?.name ?: id
            Toast.makeText(this, "Practice: $what", Toast.LENGTH_SHORT).show()
        } else if (id.startsWith(TouchWidget.TILE_TAP)) {
            val t = ZoneLink.sent(this, Zone.MEDIA)?.tiles?.firstOrNull { TouchWidget.TILE_TAP + it.type == id }
            if (t == null || !ZoneLink.pick(this, Slot.Act(Zone.MEDIA, t.key, t.title, t.glyph))) {
                Toast.makeText(this, "Couldn't reach the Media app", Toast.LENGTH_LONG).show()
            }
        } else if (id.startsWith(Habit.TAP) && !HabitLink.open(this, id)) {
            Toast.makeText(this, "Couldn't open it. Is its app up to date?", Toast.LENGTH_LONG).show()
        } else if (id.startsWith(Garden.TAP) && !GardenLink.open(this, id)) {
            Toast.makeText(this, "Couldn't open the garden. Is Now up to date?", Toast.LENGTH_LONG).show()
        }
    }

    private fun act(p: TouchDoc.Picked) {
        val z = p.zone
        val ring = TouchWidget.ring(this, z)
        // A zone with nothing in it yet, or a folder that's gone: its full ring (which says what's missing).
        when (val r = ring?.let { TouchTree.resolve(it, p.path, p.pick, p.open) }) {
            null -> open(FlickActivity.ringIntent(this, z), z)
            is TouchTree.Pick.Ring -> open(FlickActivity.ringIntent(this, z, r.path), z)
            is TouchTree.Pick.Spot -> when {
                r.live -> open(FlickActivity.ringIntent(this, z, r.path.dropLast(1)), z)
                z != Zone.FEEL -> open(FlickActivity.emptyIntent(this, r.path, z.takeIf { it != Zone.APPS }), z)
            }
            is TouchTree.Pick.Do -> run(z, r.slot, ring.names(r.path.dropLast(1)))
        }
    }

    private fun run(z: Zone, s: Slot, route: List<String>) {
        when {
            Store.practice(this) -> Toast.makeText(this, "Practice: ${(listOf(z.title) + route + s.label).joinToString(" › ")}", Toast.LENGTH_SHORT).show()
            s is Slot.Folder -> { // an answer
                NowLink.send(this, s.answer!!, System.currentTimeMillis())
                Toast.makeText(this, "Feeling sent to Now", Toast.LENGTH_SHORT).show()
            }
            Actions.run(this, s, browse = z == Zone.MEDIA) -> {
                Store.addNode(this, s)
                if (s is Slot.App) Store.addRecent(this, s.pkg, s.label, route.joinToString(" › "))
                WidgetRenderer.renderAll(this)
            }
        }
    }

    /** Opens the ring over its zone: the home screen says where the whole widget is. */
    private fun open(i: Intent, z: Zone) {
        i.sourceBounds = intent.sourceBounds?.let { b ->
            val bar = TouchWidget.bars(b.width(), b.height(), resources.displayMetrics.density, HabitLink.all(this), GardenLink.get(this)).total
            val half = TouchWidget.side(b.width(), b.height(), bar) / 2
            val k = Quad.ZONES.indexOf(z)
            val x = b.centerX() + if (k < 0) 0 else if (k % 2 == 0) -half / 2 else half / 2
            val y = b.centerY() + bar / 2 + if (k < 0) 0 else if (k < 2) -half / 2 else half / 2
            Rect(x - half / 4, y - half / 4, x + half / 4, y + half / 4)
        }
        startActivity(i)
    }
}
