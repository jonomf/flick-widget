package com.jono.flick

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import kotlin.math.cos
import kotlin.math.sin

/**
 * The zones widget: made to fill most of a home screen. Each zone shows how it stands now (what's on,
 * the last feeling, what's playing…) and opens its own ring where it is.
 */
class ZonesWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ZoneLink.requestAll(ctx)
        renderAll(ctx)
        SpotService.sync(ctx)
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) = renderAll(ctx)

    override fun onDisabled(ctx: Context) {
        RefreshJob.cancelIfUnused(ctx)
        Store.setZoneSwipe(ctx, false) // nothing left to swipe on
        SpotService.sync(ctx)
    }

    /** [words]: the title and line under the symbol. Every cell is the same size (Flick counts on it). */
    enum class Kind(val cols: Int, val rows: Int, val size: SizeF, val words: Boolean) {
        ONE(1, 1, SizeF(50f, 50f), false),
        ROW2(2, 1, SizeF(150f, 50f), false),
        ROW3(3, 1, SizeF(230f, 50f), false),
        ROW4(4, 1, SizeF(320f, 50f), false),
        COL2(1, 2, SizeF(50f, 120f), false),
        COL3(1, 3, SizeF(50f, 205f), false),
        FOUR(2, 2, SizeF(150f, 120f), false),
        SIX_TALL_S(2, 3, SizeF(150f, 205f), false),
        SIX_WIDE_S(3, 2, SizeF(250f, 120f), false),
        SIX_WIDE_M(3, 2, SizeF(330f, 120f), false),
        SIX_WIDE(3, 2, SizeF(330f, 205f), true),
        SIX_TALL(2, 3, SizeF(250f, 290f), true),
    }

    /** What one zone's card shows. [since]: a running clock from then. */
    private class Card(val zone: Zone, val icon: Bitmap, val title: String, val line: String, val since: Long?, val lit: Boolean)

    companion object {
        private const val ICON_PX = 224
        private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "flick-zones").apply { priority = Thread.NORM_PRIORITY - 1 }
        }

        fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, ZonesWidget::class.java))

        fun renderAll(ctx: Context) {
            val app = ctx.applicationContext
            worker.execute { runCatching { render(app) } }
            TouchWidget.renderAll(app)
        }

        private fun render(ctx: Context) {
            val ids = ids(ctx)
            if (ids.isEmpty()) return
            RefreshJob.ensure(ctx)
            val cards = Zone.values().associateWith { card(ctx, it) }
            val order = Store.zoneOrder(ctx)
            AppWidgetManager.getInstance(ctx).updateAppWidget(
                ids, RemoteViews(Kind.values().associate { k -> k.size to fill(ctx, k, Zones.shown(order, k.cols * k.rows), cards) }),
            )
        }

        private fun fill(ctx: Context, k: Kind, zones: List<Zone>, cards: Map<Zone, Card>): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.zones_root)
            rv.removeAllViews(R.id.rows)
            for (r in 0 until k.rows) {
                val row = RemoteViews(ctx.packageName, R.layout.zones_row)
                row.removeAllViews(R.id.row)
                for (c in 0 until k.cols) {
                    val i = r * k.cols + c
                    val z = zones.getOrNull(i) ?: continue
                    row.addView(R.id.row, cell(ctx, k, i, cards.getValue(z)))
                }
                rv.addView(R.id.rows, row)
            }
            WidgetRenderer.bindUpdate(ctx, rv)
            return rv
        }

        private fun cell(ctx: Context, k: Kind, i: Int, card: Card): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.zone_cell)
            v.setImageViewBitmap(R.id.icon, card.icon)
            v.setInt(R.id.card, "setBackgroundResource", if (card.lit) R.drawable.zone_lit else R.drawable.zone_bg)
            v.setViewVisibility(R.id.words, if (k.words) View.VISIBLE else View.GONE)
            v.setTextViewText(R.id.title, card.title)
            val clock = k.words && card.since != null
            v.setViewVisibility(R.id.clock, if (clock) View.VISIBLE else View.GONE)
            if (clock) {
                val base = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - card.since!!)
                v.setChronometer(R.id.clock, base, null, true)
            }
            v.setViewVisibility(R.id.line, if (card.line.isBlank()) View.GONE else View.VISIBLE)
            v.setTextViewText(R.id.line, card.line)
            v.setContentDescription(R.id.zone, listOf(card.zone.title, card.title, card.line).filter { it.isNotBlank() }.distinct().joinToString(", "))
            val open = FlickActivity.zoneIntent(ctx, card.zone)
                .putExtra(ZoneLink.EXTRA_CELL, i).putExtra(ZoneLink.EXTRA_COLS, k.cols).putExtra(ZoneLink.EXTRA_ROWS, k.rows)
            // Mutable, so the launcher adds where the cell is on screen. One code per size and place.
            v.setOnClickPendingIntent(
                R.id.zone,
                PendingIntent.getActivity(
                    ctx, 2000 + k.ordinal * 10 + i, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                ),
            )
            return v
        }

        // ------------------------------------------------------------ how each zone stands

        private fun card(ctx: Context, z: Zone): Card {
            val ring = if (z == Zone.NOW || z == Zone.FEEL) Doing.parse(Store.nowRing(ctx)) else null
            return when (z) {
                Zone.NOW -> {
                    val on = ring?.on
                    val root = ZoneLink.wheel(ctx, Zone.NOW)
                    val glyph = if (ring == null) "?" else on?.let { it.emoji.ifBlank { it.name.take(1) } } ?: Doing.GLYPH_NOTHING
                    val up = ring?.up?.takeIf { it.phase != "DOING" }
                    Card(
                        z, disc(ctx, root) { c, r -> symbol(ctx, c, glyph, r) },
                        when {
                            ring == null -> "Now isn't connected"
                            on == null -> "Nothing on"
                            else -> on.title?.takeIf { it.isNotBlank() } ?: on.name
                        },
                        up?.let { listOf("▸ " + it.title, it.line).filter { s -> s.isNotBlank() }.joinToString(" · ") }.orEmpty(),
                        on?.since?.takeIf { it > 0 },
                        // Lit when nothing's on, or a planned step is waiting.
                        ring != null && (on == null || up?.phase == "CURRENT" || up?.phase == "LATE"),
                    )
                }
                Zone.FEEL -> {
                    val m = ring?.mood
                    Card(
                        z, disc(ctx, Doing.feelMenu()) { c, r -> face(ctx, c, r, m?.face) },
                        m?.name?.ifBlank { null } ?: "How is it?",
                        m?.let { DateFormat.getTimeFormat(ctx).format(java.util.Date(it.at)) }.orEmpty(), null, false,
                    )
                }
                Zone.APPS -> {
                    val last = RecentApps.get(ctx, Store.launchableApps(ctx), 3)
                    Card(z, Icons.bitmap(ctx, Store.menu(ctx), ICON_PX), "Apps", last.joinToString(" · ") { it.label }, null, false)
                }
                Zone.ALL -> Card(z, drawable(ctx), z.title, "", null, false)
                Zone.MOMMA, Zone.MEDIA -> {
                    val s = ZoneLink.sent(ctx, z)
                    val art = s?.state?.art?.let { Icons.art(ctx, it, ICON_PX) }
                    Card(
                        z,
                        disc(ctx, ZoneLink.wheel(ctx, z)) { c, r ->
                            if (art != null) {
                                Icons.drawRound(c, art, ICON_PX / 2f, ICON_PX / 2f, r)
                                badge(ctx, c, s?.state?.glyph.orEmpty())
                            } else symbol(ctx, c, s?.state?.glyph?.ifBlank { null } ?: "?", r)
                        },
                        s?.state?.title?.ifBlank { null } ?: "${z.title} isn't connected", s?.state?.line.orEmpty(), null, s?.state?.on == true,
                    )
                }
            }
        }

        // ------------------------------------------------------------ the symbols

        private fun ink(ctx: Context, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = ctx.getColor(color) }

        /**
         * A zone's symbol: a disc with [inside], and around it one dot in each direction its [ring]
         * has something, so the widget shows where a swipe can go.
         */
        private fun disc(ctx: Context, ring: Slot.Folder?, inside: (Canvas, Float) -> Unit): Bitmap {
            val b = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val m = ICON_PX / 2f
            val r = m * 0.80f
            c.drawCircle(m, m, r, ink(ctx, R.color.folder_bg))
            inside(c, r)
            val dot = ink(ctx, R.color.accent_text)
            ring?.slots?.forEachIndexed { i, s ->
                if (s == null) return@forEachIndexed
                val a = Math.toRadians(i * 45.0)
                val folder = s is Slot.Folder && s.answer == null
                c.drawCircle(m + (m * 0.92f * sin(a)).toFloat(), m - (m * 0.92f * cos(a)).toFloat(), m * (if (folder) 0.06f else 0.04f), dot)
            }
            return b
        }

        private fun symbol(ctx: Context, c: Canvas, glyph: String, r: Float) {
            val t = ink(ctx, R.color.btn_text).apply { textAlign = Paint.Align.CENTER; textSize = r * 1.05f }
            c.drawText(glyph, ICON_PX / 2f, ICON_PX / 2f - (t.ascent() + t.descent()) / 2, t)
        }

        /** Playing or paused, on the cover's corner. */
        private fun badge(ctx: Context, c: Canvas, glyph: String) {
            if (glyph.isBlank()) return
            val r = ICON_PX * 0.15f
            val x = ICON_PX * 0.79f
            c.drawCircle(x, x, r, ink(ctx, R.color.btn_bg))
            val t = ink(ctx, R.color.btn_text).apply { textAlign = Paint.Align.CENTER; textSize = r * 1.1f }
            c.drawText(glyph, x, x - (t.ascent() + t.descent()) / 2, t)
        }

        /** The last feeling's face; without one, just the eyes. */
        private fun face(ctx: Context, c: Canvas, r0: Float, n: Int?) {
            val m = ICON_PX / 2f
            val r = r0 * 0.8f
            val p = ink(ctx, R.color.btn_text)
            c.drawCircle(m - r * 0.36f, m - r * 0.2f, r * 0.1f, p)
            c.drawCircle(m + r * 0.36f, m - r * 0.2f, r * 0.1f, p)
            if (n == null) return
            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.1f
            p.strokeCap = Paint.Cap.ROUND
            val bend = (n - 3) * r * 0.2f
            c.drawPath(Path().apply {
                moveTo(m - r * 0.42f, m + r * 0.36f - bend * 0.5f)
                quadTo(m, m + r * 0.36f + bend * 1.3f, m + r * 0.42f, m + r * 0.36f - bend * 0.5f)
            }, p)
        }

        private fun drawable(ctx: Context): Bitmap {
            val b = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            ctx.getDrawable(R.drawable.ic_hub)?.apply { setBounds(0, 0, ICON_PX, ICON_PX); draw(Canvas(b)) }
            return b
        }
    }
}
