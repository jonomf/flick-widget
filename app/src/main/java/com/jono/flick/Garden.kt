package com.jono.flick

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject

/** Someone in the people garden, as their plant stands. [grown]: 0 to 1, towards a bloom. */
class Plant(val id: Long, val name: String, val emoji: String, val state: State, val hue: Int, val grown: Float) {
    /** Now's own words for it (docs/GARDEN.md in the Now repo). */
    enum class State { BLOOM, WILT, DORMANT, THIRSTY, PLAN, REST, BUD, GROW }
}

/** The people garden as Now last sent it (docs/FLICK.md there). [count]: everyone in it, perhaps more than [plants]. */
class Garden(val at: Long, val plants: List<Plant>, val count: Int) {
    /** Who's on the bar, and how many more there are (then the last spot says so). */
    class Shown(val plants: List<Plant>, val more: Int) {
        val spots get() = plants.size + (if (more > 0) 1 else 0)
    }

    /** On a bar [wide] dp. */
    fun shown(wide: Float): Shown {
        val fits = (wide / NARROWEST).toInt().coerceIn(2, MOST)
        return if (count <= fits && count == plants.size) Shown(plants, 0) else plants.take(fits - 1).let { Shown(it, count - it.size) }
    }

    companion object {
        const val ACTION = "com.jono.flick.action.GARDEN"
        const val EXTRA = "garden"
        /** Opens it in Now (an activity), on [EXTRA_PERSON] if given. */
        const val ACTION_OPEN = "com.jono.nowwidget.action.GARDEN"
        const val EXTRA_PERSON = "person"

        /** Before a person's id (or [ALL]), in what the first-touch widget sends for a tap. */
        const val TAP = "garden/"
        const val ALL = TAP + "all"
        fun tap(p: Plant) = TAP + p.id

        /** The most spots on the bar, and the narrowest one (dp). */
        const val MOST = 12
        private const val NARROWEST = 30f

        /** Null: not readable. */
        fun parse(json: String?): Garden? {
            if (json.isNullOrBlank()) return null
            return runCatching {
                val o = JSONObject(json)
                if (o.optInt("v") < 1) return null
                val all = o.getJSONArray("people")
                val plants = (0 until all.length()).mapNotNull { all.optJSONObject(it) }.mapNotNull { p ->
                    val name = p.optString("name").trim().ifEmpty { return@mapNotNull null }
                    val state = Plant.State.values().firstOrNull { it.name == p.optString("state") } ?: Plant.State.GROW
                    Plant(p.getLong("id"), name, p.optString("emoji"), state, p.optInt("hue"), (p.optInt("grown") / 10f).coerceIn(0f, 1f))
                }
                Garden(o.optLong("at"), plants, maxOf(o.optInt("count"), plants.size))
            }.getOrNull()
        }
    }
}

/** How tall the two bars above the zones are (dp), each with the gap under it; 0: not there. */
class Bars(val garden: Float, val habits: Float) {
    companion object {
        private const val LOW = 52f
        private const val TALL = 76f

        /**
         * On a widget [w] by [h]: they share what a widget taller than wide has to spare, the garden first, and
         * take the rest from the zones. A widget with no room for two keeps the habits.
         */
        fun of(w: Float, h: Float, garden: Boolean, habits: Boolean): Bars {
            val one = Habits.height(w, h)
            if (!garden || !habits) return Bars(if (garden) one else 0f, if (habits) one else 0f)
            if (one == 0f || h < 280f) return Bars(0f, one)
            val g = (h - w - LOW).coerceIn(LOW, TALL)
            return Bars(g, (h - w - g).coerceIn(LOW, TALL))
        }
    }
}

object GardenLink {
    /** Null: Now isn't there, or never sent one. */
    fun get(ctx: Context): Garden? = Garden.parse(Store.garden(ctx))?.takeIf { NowLink.nowOk(ctx) }

    /** What was tapped on the bar: that person in Now's garden, or all of it. False without a Now that can open it. */
    fun open(ctx: Context, tap: String): Boolean {
        val i = Intent(Garden.ACTION_OPEN).setPackage(Doing.NOW_PKG).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        tap.removePrefix(Garden.TAP).toLongOrNull()?.let { i.putExtra(Garden.EXTRA_PERSON, it) }
        if (ctx.packageManager.resolveActivity(i, 0) == null || !NowLink.nowOk(ctx)) return false
        return runCatching { ctx.startActivity(i) }.isSuccess
    }
}

/** The garden from Now: guarded like its ring ([RingReceiver]). */
class GardenReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Garden.ACTION) return
        if (Build.VERSION.SDK_INT >= 34) {
            val from = sentFromPackage
            if (from != null && (from != Doing.NOW_PKG || !NowLink.nowOk(ctx))) return
        }
        val json = i.getStringExtra(Garden.EXTRA)?.takeIf { it.length < 20_000 } ?: return
        val g = Garden.parse(json) ?: return
        // Out-of-order deliveries: keep the newest.
        if ((Garden.parse(Store.garden(ctx))?.at ?: 0) > g.at) return
        Store.setGarden(ctx, json)
        TouchWidget.renderAll(ctx) // (the same picture again isn't sent)
    }
}
