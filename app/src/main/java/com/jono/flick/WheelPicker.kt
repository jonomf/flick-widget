package com.jono.flick

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The picker for a wheel's spot: a grid of everything its app offers (and under each, where it already
 * sits), or a new folder, or anything the apps ring can hold.
 */
class WheelPicker(
    ctx: Context,
    private val options: List<Slot>,
    private val wheel: Slot.Folder,
    onNewFolder: () -> Unit,
    onMore: () -> Unit,
    private val onPick: (Slot) -> Unit,
) : LinearLayout(ctx) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val places = Wheels.places(wheel)

    init {
        orientation = VERTICAL
        addView(LinearLayout(ctx).apply {
            fun b(t: String, f: () -> Unit) = addView(Button(ctx).apply {
                text = t
                isAllCaps = false
                setOnClickListener { f() }
            }, LayoutParams(0, -2, 1f))
            b("New folder", onNewFolder)
            b("App, person or link…", onMore)
        }, LayoutParams(-1, -2))
        addView(GridView(ctx).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(84)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            verticalSpacing = dp(4)
            adapter = Adapter()
            setOnItemClickListener { _, _, pos, _ -> onPick(options[pos]) }
        }, LayoutParams(-1, 0, 1f))
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = options.size
        override fun getItem(p: Int): Any = options[p]
        override fun getItemId(p: Int) = p.toLong()

        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val cell = convert as? LinearLayout ?: LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(2), dp(8), dp(2), dp(6))
                addView(ImageView(context), LayoutParams(dp(48), dp(48)))
                addView(line(12f, 2, R.color.widget_text), LayoutParams(-1, -2))
                addView(line(10f, 1, R.color.accent_text), LayoutParams(-1, -2))
            }
            val s = options[p]
            (cell.getChildAt(0) as ImageView).setImageBitmap(Icons.bitmap(context, symbol(s), dp(48)))
            (cell.getChildAt(1) as TextView).text = s.label
            (cell.getChildAt(2) as TextView).text = places[Wheels.keyOf(s)]?.let { wheel.describe(it) }.orEmpty()
            return cell
        }

        private fun line(size: Float, max: Int, color: Int) = TextView(context).apply {
            textSize = size
            gravity = Gravity.CENTER
            maxLines = max
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(context.getColor(color))
        }

        /** Its symbol, never its picture (that would be read while scrolling). */
        private fun symbol(s: Slot): Slot = when (s) {
            is Slot.Act -> Slot.Act(s.zone, s.key, s.label, s.glyph)
            is Slot.Folder -> s.live?.let { Slot.Act(it.zone, it.key, s.name, s.glyph ?: s.name.take(1)) } ?: s
            else -> s
        }
    }
}
