package com.jono.flick

import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * Other apps' home-screen widgets, shown by Flick as a pop-up panel ([WidgetPanelActivity]). Flick is a
 * widget host here, as a launcher is: the app draws and updates its own widget, Flick only gives it a place.
 *
 * Android gives each placed widget an id. Flick keeps one per widget and reuses it, so the app goes on
 * updating it and the panel opens with what it last drew. The menu holds only which widget it is: ids
 * mean nothing on another phone, so they stay out of backups, and a new one is made when needed.
 */
object HostedWidgets {
    private const val HOST_ID = 0xF11C

    private class Host(ctx: Context) : AppWidgetHost(ctx, HOST_ID) {
        /** Lets go of the views (they hold on to the screen they were on). */
        fun drop() = clearViews()
    }

    private var host: Host? = null
    private var listener: Any? = null

    private fun hostOf(ctx: Context): Host = host ?: Host(ctx.applicationContext).also { host = it }

    fun host(ctx: Context): AppWidgetHost = hostOf(ctx)

    /** Live updates while [who] is on screen. */
    fun listen(ctx: Context, who: Any) {
        listener = who
        runCatching { hostOf(ctx).startListening() }
    }

    /** Ends them, unless another panel has taken over. */
    fun stop(ctx: Context, who: Any) {
        if (listener !== who) return
        listener = null
        runCatching { hostOf(ctx).stopListening() }
        hostOf(ctx).drop()
    }

    // ---------------------------------------------------------------- ids

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("hosted_widgets", Context.MODE_PRIVATE)

    /** This widget's id, if it has one that still works. */
    fun id(ctx: Context, provider: String): Int? {
        val id = prefs(ctx).getInt(provider, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return null
        val info = AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id)
        if (info != null && info.provider == ComponentName.unflattenFromString(provider)) return id
        forget(ctx, provider, id) // its app was removed, or changed
        return null
    }

    fun setId(ctx: Context, provider: String, id: Int) = prefs(ctx).edit().putInt(provider, id).apply()

    fun forget(ctx: Context, provider: String, id: Int) {
        prefs(ctx).edit().remove(provider).apply()
        runCatching { hostOf(ctx).deleteAppWidgetId(id) }
    }

    /** Lets go of widgets no longer on any wheel, so their apps stop updating them. */
    private fun tidy(ctx: Context) {
        val used = mutableSetOf<String>()
        fun walk(f: Slot.Folder) {
            f.slots.forEach { if (it is Slot.Widget) used += it.provider else if (it is Slot.Folder) walk(it) }
        }
        walk(Store.menu(ctx))
        Wheels.EDITABLE.forEach { z -> Store.wheel(ctx, z)?.let { walk(it) } }
        prefs(ctx).all.forEach { (p, id) -> if (p !in used && id is Int) forget(ctx, p, id) }
    }

    // ---------------------------------------------------------------- choosing

    fun info(ctx: Context, provider: String): AppWidgetProviderInfo? {
        val c = ComponentName.unflattenFromString(provider) ?: return null
        return AppWidgetManager.getInstance(ctx).installedProviders.firstOrNull { it.provider == c }
    }

    private class Choice(val slot: Slot.Widget, val app: String)

    /** Every widget on the phone (not Flick's own), by app. */
    private fun choices(ctx: Context): List<Choice> {
        val pm = ctx.packageManager
        val apps = HashMap<String, String>()
        return AppWidgetManager.getInstance(ctx).installedProviders
            .filter {
                it.provider.packageName != ctx.packageName &&
                    it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 &&
                    it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0
            }
            .map { i ->
                val pkg = i.provider.packageName
                val app = apps.getOrPut(pkg) {
                    runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
                }
                val label = runCatching { i.loadLabel(pm) }.getOrNull()?.trim().orEmpty().ifEmpty { app }
                Choice(Slot.Widget(i.provider.flattenToString(), label), app)
            }
            .sortedWith(compareBy({ it.app.lowercase() }, { it.slot.label.lowercase() }))
    }

    /** The list of widgets to put on the menu. */
    fun choose(ctx: Context, onDone: (Slot.Widget) -> Unit) {
        runCatching { tidy(ctx) }
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val all = choices(ctx)
        var shown = all
        val rows = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(p: Int): Any = shown[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
                val row = convert as? LinearLayout ?: LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    addView(ImageView(ctx), LinearLayout.LayoutParams(dp(36), dp(36)))
                    addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), 0, 0, 0)
                        fun line(size: Float, a: Float) = addView(TextView(ctx).apply {
                            textSize = size
                            alpha = a
                            isSingleLine = true
                            ellipsize = TextUtils.TruncateAt.END
                        })
                        line(15f, 1f)
                        line(12f, 0.7f)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                val c = shown[p]
                (row.getChildAt(0) as ImageView).setImageDrawable(Icons.appDrawable(ctx, c.slot.pkg))
                val text = row.getChildAt(1) as LinearLayout
                (text.getChildAt(0) as TextView).text = c.slot.label
                (text.getChildAt(1) as TextView).text = c.app
                return row
            }
        }
        val search = EditText(ctx).apply {
            hint = "Search widgets"
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: Editable?) {
                    val q = e.toString().trim().lowercase()
                    shown = all.filter { q in it.slot.label.lowercase() || q in it.app.lowercase() }
                    rows.notifyDataSetChanged()
                }
            })
        }
        val list = ListView(ctx).apply {
            divider = null
            adapter = rows
        }
        val dialog = AlertDialog.Builder(ctx)
            .setTitle("Widget, opened as a panel")
            .setView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(4), dp(20), 0)
                addView(search, LinearLayout.LayoutParams(-1, -2))
                addView(list, LinearLayout.LayoutParams(-1, (ctx.resources.displayMetrics.heightPixels * 0.5f).toInt()))
            })
            .setNegativeButton("Cancel", null)
            .create()
        list.setOnItemClickListener { _, _, pos, _ ->
            val picked = shown[pos].slot
            dialog.dismiss()
            onDone(picked)
        }
        Dialogs.overOtherApps(ctx, dialog)
        dialog.show()
    }
}
