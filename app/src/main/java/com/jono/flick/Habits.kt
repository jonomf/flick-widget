package com.jono.flick

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import org.json.JSONObject

/**
 * One thing to do each day, as its app says it stands (docs/ZONES.md, "Habits").
 * [text]: a word or number under its picture. [app]: whose icon it has; without one, [glyph].
 * [known]: false when its app couldn't find out today. [flap]: shown under a flap until it's done.
 */
class Habit(
    val pkg: String, val key: String, val label: String, val app: String?, val glyph: String,
    val done: Boolean, val known: Boolean, val text: String, val flap: Boolean = false,
) {
    /** What the first-touch widget sends when it's tapped. */
    val tap get() = "$TAP$pkg/$key"

    companion object {
        const val TAP = "habit/"
    }
}

/** The apps behind the habit bar, and what they send. Pure Kotlin + org.json, unit-tested. */
object Habits {
    /** Its package and its certificate (SHA-256), in the order they stand on the bar. */
    class Provider(val pkg: String, val cert: String)

    val PROVIDERS = listOf(
        Provider("com.jono.todoistwidget", "68056B976466138CC97D016E6997CDC40F9B795FCE4C612AE95122C1BCB5B25E"),
        Provider("com.jono.duowidget", "B93183476801C0BEB88B33C581B2C5B5031E06E6994E8B9EA9E86F6D5D9494ED"),
        Provider("com.jono.boreenwidget", "3F89159BCC57A8125131B6D49511BE9D54010D77B560B7450EEEC2681D140579"),
    )

    const val ACTION = "com.jono.flick.action.HABITS"
    const val EXTRA_JSON = "json"
    const val EXTRA_KEY = "key"
    /** More than this wouldn't be readable. */
    const val MOST = 8

    fun requestAction(pkg: String) = "$pkg.action.HABIT_REQUEST"
    fun openAction(pkg: String) = "$pkg.action.HABIT_OPEN"

    /** What [pkg] sent, as it stands at [now]: done only counts until its day is over. Null: not readable. */
    fun parse(pkg: String, json: String?, now: Long): List<Habit>? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(json)
            if (o.optInt("v") < 1) return null
            val items = o.getJSONArray("items")
            (0 until items.length()).mapNotNull { items.optJSONObject(it) }.mapNotNull { h ->
                val key = h.optString("key").takeIf { KEY.matches(it) } ?: return@mapNotNull null
                val today = now < h.optLong("until", Long.MAX_VALUE)
                val label = h.optString("label").ifBlank { key }
                val done = today && h.optBoolean("done")
                Habit(
                    pkg, key, label, h.optString("app").ifBlank { null }, h.optString("glyph").ifBlank { label.take(1) },
                    done, done || h.optBoolean("known", true), h.optString(if (done) "text" else "todo").ifBlank { label },
                    h.optBoolean("flap"),
                )
            }
        }.getOrNull()
    }

    private val KEY = Regex("[A-Za-z0-9_-]{1,24}")

    /** Which app and key a tap was on. */
    fun tapped(id: String): Pair<Provider, String>? {
        val p = id.removePrefix(Habit.TAP).split('/').takeIf { id.startsWith(Habit.TAP) && it.size == 2 } ?: return null
        return PROVIDERS.firstOrNull { it.pkg == p[0] }?.let { it to p[1] }
    }

    /**
     * How tall the bar is on a widget [w] by [h] (all dp), with the gap under it: what a widget taller than
     * wide has to spare, within reason. 0: no room for one.
     */
    fun height(w: Float, h: Float): Float = if (minOf(w, h) < 200f) 0f else (h - w).coerceIn(52f, 76f)
    const val GAP = 8f
}

/** Talking to the apps behind the habit bar. */
object HabitLink {
    private fun genuine(ctx: Context, p: Habits.Provider) = ZoneLink.genuine(ctx, p.pkg, p.cert)

    fun all(ctx: Context): List<Habit> {
        val now = System.currentTimeMillis()
        return Habits.PROVIDERS.filter { genuine(ctx, it) }
            .flatMap { Habits.parse(it.pkg, Store.habits(ctx, it.pkg), now).orEmpty() }.take(Habits.MOST)
    }

    fun requestAll(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            for (p in Habits.PROVIDERS) runCatching {
                if (genuine(app, p)) app.sendBroadcast(Intent(Habits.requestAction(p.pkg)).setPackage(p.pkg))
            }
        }.apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /** Opens what's behind it: its app knows where that is, and looks again soon after. */
    fun open(ctx: Context, id: String): Boolean {
        val (p, key) = Habits.tapped(id) ?: return false
        if (!genuine(ctx, p)) return false
        val i = Intent(Habits.openAction(p.pkg)).setPackage(p.pkg).putExtra(Habits.EXTRA_KEY, key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opts = if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle() else null
        return runCatching { ctx.startActivity(i, opts) }.isSuccess
    }
}

/**
 * How an app's habits stand. No permission guards it, so it works whichever app was installed first: Android
 * says who sent it (14 and later), and that has to be one of [Habits.PROVIDERS], signed with its certificate.
 */
class HabitReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Habits.ACTION || Build.VERSION.SDK_INT < 34) return
        val p = Habits.PROVIDERS.firstOrNull { it.pkg == sentFromPackage } ?: return
        if (!ZoneLink.genuine(ctx, p.pkg, p.cert)) return
        val json = i.getStringExtra(Habits.EXTRA_JSON)?.takeIf { it.length < 10_000 } ?: return
        Habits.parse(p.pkg, json, System.currentTimeMillis()) ?: return
        if (json == Store.habits(ctx, p.pkg)) return
        Store.setHabits(ctx, p.pkg, json)
        TouchWidget.renderAll(ctx)
    }
}

/** Draws the habit bar: one strip, a part for each habit. Grey until it's done today, then in colour with a tick. */
object HabitBar {
    private const val GREEN = 0xFF34A853.toInt()

    /** [h]: without the gap. [icon]: an app's own icon. */
    fun draw(w: Int, h: Int, d: Float, habits: List<Habit>, panel: Int, ink: Int, clear: Boolean, icon: (String) -> Bitmap?): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = panel; alpha = if (clear) 150 else 215 }
        val round = h * 0.36f
        c.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), round, round, fill)
        if (habits.isEmpty()) return b
        val each = w.toFloat() / habits.size
        val main = if (clear) Color.WHITE else ink
        val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = main
            textAlign = Paint.Align.CENTER
            textSize = 12f * d
            if (clear) setShadowLayer(3f * d, 0f, 0.5f * d, 0xCC000000.toInt())
        }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = main; alpha = 50; strokeWidth = d }
        val pad = h * 0.09f
        val size = minOf(h - 2 * pad - words.textSize * 1.25f, each * 0.8f)
        habits.forEachIndexed { k, s ->
            val x = each * (k + 0.5f)
            val y = pad + size / 2
            if (k > 0) c.drawLine(each * k, h * 0.24f, each * k, h * 0.76f, line)
            picture(c, s, s.app?.let(icon), x, y, size, main)
            if (s.flap && !s.done) flap(c, x, y, size, ink, panel)
            if (s.done) tick(c, x + size * 0.46f, y + size * 0.32f, size * 0.23f)
            words.alpha = if (s.done) 255 else 190
            words.isFakeBoldText = s.done
            val text = if (s.known) s.text else "?"
            c.drawText(TextUtils.ellipsize(text, words, each - 6 * d, TextUtils.TruncateAt.END).toString(), x, h - pad - words.textSize * 0.22f, words)
        }
        return b
    }

    private fun picture(c: Canvas, s: Habit, icon: Bitmap?, x: Float, y: Float, size: Float, ink: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val r = size / 2
        // Grey all together, picture and emoji alike.
        val grey = if (s.done) null else Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            alpha = 135
        }
        val save = c.saveLayer(x - size, y - size, x + size, y + size, grey)
        if (icon != null) {
            c.drawBitmap(icon, null, android.graphics.RectF(x - r, y - r, x + r, y + r), p)
        } else {
            p.color = ink
            p.textAlign = Paint.Align.CENTER
            p.textSize = size * 0.9f
            val wide = p.measureText(s.glyph)
            if (wide > size * 1.15f) p.textSize *= size * 1.15f / wide
            c.drawText(s.glyph, x, y - (p.ascent() + p.descent()) / 2, p)
        }
        c.restoreToCount(save)
    }

    /** A lid over the picture, hinged at the top, with a tab to lift it by. The picture shows under its edge. */
    private fun flap(c: Canvas, x: Float, y: Float, size: Float, ink: Int, panel: Int) {
        val r = size / 2
        val low = y + r * 0.42f
        val lid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; setShadowLayer(size * 0.07f, 0f, size * 0.04f, 0x66000000) }
        val round = size * 0.14f
        c.drawRoundRect(x - r * 1.08f, y - r * 1.04f, x + r * 1.08f, low, round, round, lid)
        val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = panel; strokeWidth = size * 0.07f; strokeCap = Paint.Cap.ROUND }
        c.drawLine(x - r * 0.3f, low - size * 0.14f, x + r * 0.3f, low - size * 0.14f, mark)
    }

    private fun tick(c: Canvas, x: Float, y: Float, r: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        c.drawCircle(x, y, r * 1.15f, p)
        p.color = GREEN
        c.drawCircle(x, y, r, p)
        p.color = Color.WHITE
        p.style = Paint.Style.STROKE
        p.strokeWidth = r * 0.3f
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        c.drawPath(
            Path().apply {
                moveTo(x - r * 0.45f, y + r * 0.05f)
                lineTo(x - r * 0.1f, y + r * 0.4f)
                lineTo(x + r * 0.48f, y - r * 0.35f)
            },
            p,
        )
    }
}
