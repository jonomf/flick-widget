package com.jono.flick

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.Toast

/**
 * Another app's widget as a pop-up panel over whatever is on screen ([HostedWidgets]). It works as on the
 * home screen: scrolls, updates, and its taps open what they always open. Tap outside or go back to close.
 *
 * The first time, Android asks whether Flick may show widgets, and a widget that must be set up first
 * shows its own setup screen.
 */
class WidgetPanelActivity : Activity() {
    private lateinit var provider: String
    private lateinit var root: FrameLayout

    /** The id being allowed or set up; it's kept only once that's done. */
    private var pending = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        root = FrameLayout(this).apply { setOnClickListener { finish() } }
        setContentView(root)
        provider = intent.getStringExtra(EXTRA_PROVIDER).orEmpty()
        pending = savedInstanceState?.getInt(KEY_PENDING, pending) ?: pending
        if (pending != AppWidgetManager.INVALID_APPWIDGET_ID) return // turned meanwhile: the answer is still to come
        val id = HostedWidgets.id(this, provider)
        if (id != null) show(id) else add()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt(KEY_PENDING, pending)
    }

    // ---------------------------------------------------------------- the first time

    private fun add() {
        val info = HostedWidgets.info(this, provider)
            ?: return giveUp("${intent.getStringExtra(EXTRA_LABEL) ?: "That widget"} isn't on this phone")
        val id = HostedWidgets.host(this).allocateAppWidgetId()
        pending = id
        if (AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) {
            setUp(id)
            return
        }
        val ask = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(ask, REQ_BIND) }.onFailure { giveUp("Android won't let Flick show widgets") }
    }

    private fun setUp(id: Int) {
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(id) ?: return giveUp("Couldn't add that widget")
        val optional = AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE or
            AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL
        if (info.configure == null || info.widgetFeatures and optional == optional) return keep(id)
        // Android 14: a screen opened through the system needs saying that it may open.
        val opts = if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
        } else null
        runCatching { HostedWidgets.host(this).startAppWidgetConfigureActivityForResult(this, id, 0, REQ_SETUP, opts) }
            .onFailure { giveUp("Couldn't open that widget's setup") }
    }

    private fun keep(id: Int) {
        pending = AppWidgetManager.INVALID_APPWIDGET_ID
        HostedWidgets.setId(this, provider, id)
        show(id)
    }

    private fun giveUp(why: String?) {
        if (pending != AppWidgetManager.INVALID_APPWIDGET_ID) HostedWidgets.forget(this, provider, pending)
        pending = AppWidgetManager.INVALID_APPWIDGET_ID
        if (why != null) Toast.makeText(this, why, Toast.LENGTH_SHORT).show()
        finish()
    }

    @Deprecated("Activity result API without androidx")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val id = pending
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        when {
            resultCode != RESULT_OK -> giveUp(null)
            requestCode == REQ_BIND -> setUp(id)
            requestCode == REQ_SETUP -> keep(id)
        }
    }

    // ---------------------------------------------------------------- the panel

    private fun show(id: Int) {
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(id) ?: return giveUp("Couldn't show that widget")
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val m = windowManager.currentWindowMetrics
        val bars = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val roomW = m.bounds.width() - bars.left - bars.right - dp(16)
        val roomH = m.bounds.height() - bars.top - bars.bottom - dp(16)

        // As big as the widget allows, up to the screen's width and most of its height.
        fun side(stretches: Boolean, own: Int, most: Int, want: Int, room: Int): Int {
            val v = if (stretches) maxOf(want, own) else own
            return (if (stretches && most > own) minOf(v, most) else v).coerceIn(1, room.coerceAtLeast(1))
        }
        val w = side(
            info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0,
            info.minWidth, info.maxResizeWidth, minOf(roomW, dp(480)), roomW,
        )
        val h = side(
            info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0,
            info.minHeight, info.maxResizeHeight, (roomH * 0.75f).toInt(), roomH,
        )

        val view = runCatching { HostedWidgets.host(this).createView(this, id, info) }.getOrNull()
            ?: return giveUp("Couldn't show that widget")
        view.setPadding(0, 0, 0, 0) // the panel has its own margins
        runCatching { view.updateAppWidgetSize(Bundle(), listOf(SizeF(w / d, h / d))) }

        val card = FrameLayout(this).apply {
            isClickable = true // taps on the widget's empty parts don't close it
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(
                    0, 0, v.width, v.height, resources.getDimension(android.R.dimen.system_app_widget_background_radius),
                )
            }
            addView(view, FrameLayout.LayoutParams(-1, -1))
        }
        root.setBackgroundColor(0x66000000)
        root.removeAllViews()
        root.addView(card, FrameLayout.LayoutParams(w, h, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = bars.bottom + dp(8)
        })
    }

    override fun onStart() {
        super.onStart()
        SpotService.cover(true, this)
        HostedWidgets.listen(this, this)
    }

    // Something in the widget was opened, or you left: done (unless it's the widget's own setup on top).
    override fun onStop() {
        super.onStop()
        SpotService.cover(false, this)
        HostedWidgets.stop(this, this)
        if (pending == AppWidgetManager.INVALID_APPWIDGET_ID && !isChangingConfigurations) finish()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val EXTRA_PROVIDER = "provider"
        private const val EXTRA_LABEL = "label"
        private const val KEY_PENDING = "pending"
        private const val REQ_BIND = 1
        private const val REQ_SETUP = 2

        fun intent(ctx: Context, w: Slot.Widget): Intent =
            Intent(ctx, WidgetPanelActivity::class.java)
                .putExtra(EXTRA_PROVIDER, w.provider)
                .putExtra(EXTRA_LABEL, w.label)
    }
}
