package com.jono.flick

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews

/**
 * An experiment: does a swipe work on this phone's home screen from the first touch, in a real widget?
 * (See [SwipeDoc].) It counts the swipes that got through and the ones the home screen took, and shows
 * what it's running on. It opens nothing.
 */
class SwipeWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = ids.forEach { render(ctx, mgr, it) }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) = render(ctx, mgr, id)

    override fun onReceive(ctx: Context, intent: Intent) {
        val taken = intent.action == ACTION_TAKEN
        if (!taken && intent.action != ACTION_PICKED) return super.onReceive(ctx, intent)
        val name = intent.extras?.get(METADATA)?.toString()?.takeIf { it in SwipeDoc.NAMES } ?: "?"
        val p = prefs(ctx)
        val key = if (taken) "taken" else if (name == "tap") "taps" else "swipes"
        p.edit().putInt(key, p.getInt(key, 0) + 1)
            .putString("last", if (taken) "The home screen took that one" else "Flick got: $name").apply()
        val mgr = AppWidgetManager.getInstance(ctx)
        mgr.getAppWidgetIds(ComponentName(ctx, SwipeWidget::class.java)).forEach { render(ctx, mgr, it) }
    }

    override fun onDisabled(ctx: Context) = prefs(ctx).edit().clear().apply()

    private fun render(ctx: Context, mgr: AppWidgetManager, id: Int) {
        val p = prefs(ctx)
        val about = listOf("${Build.MODEL} · Android ${android()}", "Home screen: ${home(ctx)}")
        val views = runCatching {
            check(Build.VERSION.SDK_INT >= 36)
            val opts = mgr.getAppWidgetOptions(id)
            val d = ctx.resources.displayMetrics.density
            val w = (opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250).coerceAtLeast(100) * d).toInt()
            val h = (opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 250).coerceAtLeast(100) * d).toInt()
            val counts = "${p.getInt("swipes", 0)} swipes · ${p.getInt("taps", 0)} taps · ${p.getInt("taken", 0)} taken"
            fromDocument(
                SwipeDoc.build(
                    w, h, d, listOf(p.getString("last", null) ?: "Nothing yet", counts) + about,
                    ctx.getColor(R.color.btn_bg), ctx.getColor(R.color.btn_text), ctx.getColor(android.R.color.system_accent1_300),
                ),
            ).apply {
                setOnClickPendingIntent(SwipeDoc.PICKED, answer(ctx, ACTION_PICKED))
                setOnClickPendingIntent(SwipeDoc.TAKEN, answer(ctx, ACTION_TAKEN))
            }
        }.getOrElse { e ->
            val why = if (Build.VERSION.SDK_INT < 36) "This needs Android 16 or later." else "This phone can't show it: $e"
            RemoteViews(ctx.packageName, R.layout.swipe_test).apply {
                setTextViewText(R.id.words, (listOf(why) + about).joinToString("\n"))
            }
        }
        mgr.updateAppWidget(id, views)
    }

    /** RemoteViews(DrawInstructions), public since Android 15; by name, as Flick still compiles against 14. */
    private fun fromDocument(doc: ByteArray): RemoteViews {
        val kind = Class.forName("android.widget.RemoteViews\$DrawInstructions")
        val builder = Class.forName("android.widget.RemoteViews\$DrawInstructions\$Builder")
        val made = builder.getMethod("build").invoke(builder.getConstructor(List::class.java).newInstance(listOf(doc)))
        return RemoteViews::class.java.getConstructor(kind).newInstance(made)
    }

    /** Mutable: the home screen adds which way it went. */
    private fun answer(ctx: Context, action: String) = PendingIntent.getBroadcast(
        ctx, 0, Intent(ctx, SwipeWidget::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    /** Like "17 (37.1, CP41…)": the updates within a year differ here, and only the full number tells. */
    private fun android(): String {
        val full = runCatching { Build.VERSION::class.java.getField("SDK_INT_FULL").getInt(null) }.getOrNull()
        val sdk = full?.let { "${it / 100_000}.${it % 100_000}" } ?: "${Build.VERSION.SDK_INT}"
        return "${Build.VERSION.RELEASE} ($sdk, ${Build.ID})"
    }

    private fun home(ctx: Context): String = runCatching {
        val pm = ctx.packageManager
        val at = pm.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
        )!!.activityInfo
        "${at.applicationInfo.loadLabel(pm)} ${pm.getPackageInfo(at.packageName, 0).versionName}"
    }.getOrDefault("unknown")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("swipe_test", Context.MODE_PRIVATE)

    private companion object {
        const val ACTION_PICKED = "com.jono.flick.SWIPE_PICKED"
        const val ACTION_TAKEN = "com.jono.flick.SWIPE_TAKEN"
        /** What Android calls the text a widget document sends along. */
        const val METADATA = "remotecompose_metadata"
    }
}
