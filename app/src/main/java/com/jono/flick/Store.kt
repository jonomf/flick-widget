package com.jono.flick

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/** Saved menu, settings and recent launches (SharedPreferences, menu as JSON). */
object Store {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("flick", Context.MODE_PRIVATE)

    // ---------------------------------------------------------------- menu

    fun menu(ctx: Context): Slot.Folder {
        val json = prefs(ctx).getString("menu", null)
        if (json != null) runCatching { return folderFrom(JSONObject(json)) }
        val m = sampleMenu(ctx)
        saveMenu(ctx, m)
        return m
    }

    fun saveMenu(ctx: Context, root: Slot.Folder) {
        prefs(ctx).edit().putString("menu", toJson(root).toString()).apply()
    }

    /** Your own layout of a wheel ([Wheels]); null: as its app arranges it. */
    fun wheel(ctx: Context, z: Zone): Slot.Folder? = prefs(ctx).getString("wheel_" + z.id, null)
        ?.let { runCatching { folderFrom(JSONObject(it)) }.getOrNull() }

    fun setWheel(ctx: Context, z: Zone, root: Slot.Folder?) = prefs(ctx).edit().apply {
        if (root == null) remove("wheel_" + z.id) else putString("wheel_" + z.id, toJson(root).toString())
    }.apply()

    /** Whether your Media wheel has had its folders turned towards the tiles ([Wheels.towardsTiles]): once, then it's yours again. */
    fun mediaTurned(ctx: Context): Boolean = prefs(ctx).getBoolean("media_turned", false)
    fun setMediaTurned(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("media_turned", on).apply()

    // ---------------------------------------------------------------- backup

    /** Keeps the current menu aside before something replaces it whole (reset, restore). */
    fun snapshot(ctx: Context) {
        prefs(ctx).getString("menu", null)?.let { prefs(ctx).edit().putString("menu_prev", it).apply() }
    }

    fun hasSnapshot(ctx: Context) = prefs(ctx).contains("menu_prev")

    /** Puts back the menu from before the last reset or restore (and keeps the current one aside). */
    fun undoReplace(ctx: Context): Boolean {
        val prev = prefs(ctx).getString("menu_prev", null) ?: return false
        val cur = prefs(ctx).getString("menu", null)
        prefs(ctx).edit().putString("menu", prev).apply {
            if (cur != null) putString("menu_prev", cur) else remove("menu_prev")
        }.apply()
        return true
    }

    /** The whole menu as one file: the menu, plus people's and links' pictures (small PNGs). */
    fun exportJson(ctx: Context): String {
        val root = menu(ctx)
        val photos = JSONObject()
        fun walk(f: Slot.Folder) {
            f.slots.forEach { s ->
                val p = when (s) {
                    is Slot.Contact -> s.photo
                    is Slot.Link -> s.photo
                    is Slot.Folder -> { walk(s); null }
                    else -> null
                }
                if (p != null && !photos.has(p)) {
                    val file = PickContactActivity.photoFile(ctx, p)
                    if (file.exists()) photos.put(p, android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP))
                }
            }
        }
        walk(root)
        val wheels = JSONObject()
        Wheels.EDITABLE.forEach { z -> wheel(ctx, z)?.let { walk(it); wheels.put(z.id, toJson(it)) } }
        wheels.put("mediaTurned", mediaTurned(ctx))
        val people = JSONObject()
        people(ctx).forEach { (name, p) ->
            people.put(name, p)
            val file = PickContactActivity.photoFile(ctx, p)
            if (!photos.has(p) && file.exists()) photos.put(p, android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP))
        }
        return JSONObject()
            .put("people", people)
            .put("flick_menu", 1)
            .put("saved", System.currentTimeMillis())
            .put("menu", toJson(root))
            .put("wheels", wheels)
            .put("photos", photos)
            .toString(2)
    }

    /** Restores a file from [exportJson]. Throws if it isn't one. Keeps the old menu aside first. */
    fun importJson(ctx: Context, text: String): Slot.Folder {
        val o = JSONObject(text)
        require(o.has("flick_menu") && o.has("menu")) { "Not a Flick menu backup" }
        val root = folderFrom(o.getJSONObject("menu"))
        o.optJSONObject("photos")?.let { photos ->
            for (name in photos.keys()) {
                if (name.contains('/') || name.contains("..")) continue
                val f = PickContactActivity.photoFile(ctx, name)
                f.parentFile?.mkdirs()
                f.writeBytes(android.util.Base64.decode(photos.getString(name), android.util.Base64.NO_WRAP))
            }
        }
        // Now, Momma and Media as they were; a backup from before they could be changed leaves them be.
        o.optJSONObject("wheels")?.let { w ->
            setMediaTurned(ctx, w.optBoolean("mediaTurned")) // a backup from before the tiles has the old directions
            Wheels.EDITABLE.forEach { z -> setWheel(ctx, z, w.optJSONObject(z.id)?.let { folderFrom(it) }) }
        }
        o.optJSONObject("people")?.let { m -> m.keys().forEach { setPerson(ctx, it, m.getString(it)) } }
        snapshot(ctx)
        saveMenu(ctx, root)
        return root
    }

    fun slotToJson(s: Slot): String = toJson(s).toString()
    fun slotFromJson(json: String): Slot? = runCatching { slotFrom(JSONObject(json)) }.getOrNull()

    private fun toJson(s: Slot): JSONObject = when (s) {
        is Slot.App -> JSONObject().put("app", s.pkg).put("label", s.label)
        is Slot.Link -> JSONObject().put("link", s.name).put("url", s.url).put("open", s.open)
            .apply { if (s.photo != null) put("photo", s.photo) }
        is Slot.Widget -> JSONObject().put("widget", s.provider).put("label", s.label)
        is Slot.Contact -> JSONObject().put("contact", s.name).put("number", s.number).put("action", s.action)
            .apply { if (s.photo != null) put("photo", s.photo) }
        is Slot.Act -> keyJson(s.zone, s.key, s.label, s.glyph)
        is Slot.Folder -> s.live?.let { keyJson(it.zone, it.key, s.name, s.glyph.orEmpty()) }
            ?: JSONObject().put("folder", s.name).put("slots", JSONArray().apply {
                s.slots.forEach { put(if (it == null) JSONObject.NULL else toJson(it)) }
            }).apply { if (s.glyph != null) put("glyph", s.glyph) }
    }

    /** Another app's item is only its key; the name and symbol are for when that app no longer has it. */
    private fun keyJson(z: Zone, key: String, label: String, glyph: String) =
        JSONObject().put("act", key).put("zone", z.id).put("label", label).put("glyph", glyph)

    private fun slotFrom(o: JSONObject): Slot? = when {
        o.has("act") -> Zone.of(o.optString("zone"))?.let { Slot.Act(it, o.getString("act"), o.optString("label"), o.optString("glyph")) }
        o.has("app") -> Slot.App(o.getString("app"), o.optString("label", o.getString("app")))
        o.has("folder") -> folderFrom(o)
        o.has("link") -> Slot.Link(
            o.getString("link"), o.getString("url"), o.optString("photo").ifEmpty { null },
            o.optString("open", Slot.Link.APP).ifEmpty { Slot.Link.APP },
        )
        o.has("widget") -> Slot.Widget(o.getString("widget"), o.optString("label", "Widget"))
        o.has("contact") -> Slot.Contact(
            o.getString("contact"), o.getString("number"), o.optString("action", Slot.Contact.CALL),
            o.optString("photo").ifEmpty { null },
        )
        else -> null
    }

    private fun folderFrom(o: JSONObject): Slot.Folder {
        val f = Slot.Folder(o.optString("folder", "Menu"), glyph = o.optString("glyph").ifEmpty { null })
        val arr = o.optJSONArray("slots") ?: JSONArray()
        for (i in 0 until Slot.SLOTS) {
            f.slots[i] = if (i < arr.length() && !arr.isNull(i)) slotFrom(arr.getJSONObject(i)) else null
        }
        return f
    }

    /** Apps that have a launcher icon, sorted by name. */
    fun launchableApps(ctx: Context): List<Slot.App> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0)
            .map { Slot.App(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != ctx.packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * A starting menu to practise with: three levels deep so zigzags can be tried right away.
     * Root: 6 apps, E = "More" folder, W = "Apps" folder. More's N = "Deeper" folder.
     */
    fun sampleMenu(ctx: Context): Slot.Folder {
        val preferred = listOf(
            "com.android.chrome", "com.google.android.gm", "com.google.android.apps.maps",
            "com.google.android.GoogleCamera", "com.google.android.apps.photos",
            "com.google.android.calendar", "com.google.android.apps.messaging",
            "com.google.android.dialer", "md.obsidian", "com.todoist",
            "com.google.android.apps.youtube.music", "com.android.settings",
        )
        val all = launchableApps(ctx)
        val queue = ArrayDeque(
            preferred.mapNotNull { p -> all.firstOrNull { it.pkg == p } } +
                all.filter { a -> a.pkg !in preferred },
        )
        fun next(): Slot.App? = queue.removeFirstOrNull()

        val root = Slot.Folder("Flick")
        val more = Slot.Folder("More")
        val apps = Slot.Folder("Apps")
        val deeper = Slot.Folder("Deeper")
        root.slots[2] = more
        root.slots[6] = apps
        more.slots[0] = deeper
        for (i in listOf(0, 1, 3, 4, 5, 7)) root.slots[i] = next()
        for (i in 1 until Slot.SLOTS) more.slots[i] = next()
        for (i in 0 until Slot.SLOTS) apps.slots[i] = next()
        for (i in 0 until Slot.SLOTS) deeper.slots[i] = next()
        return root
    }

    // ---------------------------------------------------------------- settings

    // ---------------------------------------------------------------- touch spot

    fun spotOn(ctx: Context): Boolean = prefs(ctx).getBoolean("spot_on", false)
    fun setSpotOn(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("spot_on", v).apply()

    /** Spot's top-left on screen in pixels; -1 = not placed yet (bottom-right corner). */
    fun spotX(ctx: Context): Int = prefs(ctx).getInt("spot_x", -1)
    fun spotY(ctx: Context): Int = prefs(ctx).getInt("spot_y", -1)
    fun setSpotPos(ctx: Context, x: Int, y: Int) = prefs(ctx).edit().putInt("spot_x", x).putInt("spot_y", y).apply()

    val SPOT_SIZES = listOf(44, 56, 72, 96)
    fun spotSizeDp(ctx: Context): Int = prefs(ctx).getInt("spot_size", 56)
    fun setSpotSizeDp(ctx: Context, v: Int) = prefs(ctx).edit().putInt("spot_size", v).apply()

    /** The spot in four corners ([Quad]), each opening its own ring. Comes before [spotPair]. */
    fun spotQuad(ctx: Context): Boolean = prefs(ctx).getBoolean("spot_quad", true)
    fun setSpotQuad(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("spot_quad", v).apply()

    /** The corners without backgrounds: just white lines between them and their symbols. */
    fun quadClear(ctx: Context): Boolean = prefs(ctx).getBoolean("quad_clear", true)
    fun setQuadClear(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("quad_clear", v).apply()

    val QUAD_SIZES = listOf(120, 176, 220, 264, 308, 352)
    private const val QUAD_SIZE = 264
    /** ("quad_size" was its size when it only showed four symbols.) */
    fun quadSizeDp(ctx: Context): Int = prefs(ctx).getInt("land_size", QUAD_SIZE)

    /** Grows or shrinks around its middle, wherever it was put. */
    fun setQuadSizeDp(ctx: Context, v: Int) = resizeQuad(ctx, quadSizeDp(ctx), v)

    private fun resizeQuad(ctx: Context, from: Int, to: Int) {
        val by = ((from - to) / 2f * ctx.resources.displayMetrics.density).toInt()
        val p = quadPos(ctx)
        prefs(ctx).edit().putInt("land_size", to).apply {
            if (p != null) putInt("quad_x", p.first + by).putInt("quad_y", p.second + by)
        }.apply()
    }

    /** Once, after the update that made it bigger: its middle stays where it was. */
    fun growQuad(ctx: Context) {
        if (!prefs(ctx).contains("land_size")) resizeQuad(ctx, prefs(ctx).getInt("quad_size", 120), QUAD_SIZE)
    }

    // ---------------------------------------------------------------- people's pictures

    /** Pictures you chose for people Now names: name → file ([PickContactActivity.photoFile]). */
    fun people(ctx: Context): Map<String, String> = runCatching {
        val o = JSONObject(prefs(ctx).getString("people", "{}")!!)
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())

    fun setPerson(ctx: Context, name: String, photo: String?) {
        val m = people(ctx).filterKeys { People.key(it) != People.key(name) } + (if (photo != null) mapOf(name to photo) else emptyMap())
        prefs(ctx).edit().putString("people", JSONObject(m).toString()).apply()
    }

    /** Everyone Now has named so far, latest first, to give pictures to. */
    fun met(ctx: Context): List<String> = runCatching {
        JSONArray(prefs(ctx).getString("people_met", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } }
    }.getOrDefault(emptyList())

    fun meet(ctx: Context, names: List<String>) {
        if (names.isEmpty()) return
        val old = met(ctx)
        val all = (names + old).distinctBy { People.key(it) }.take(40)
        if (all != old) prefs(ctx).edit().putString("people_met", JSONArray(all).toString()).apply()
    }

    /** Its corner on screen in pixels once placed by hand; null: centred where the plain spot goes. */
    fun quadPos(ctx: Context): Pair<Int, Int>? = prefs(ctx).run {
        if (contains("quad_x")) getInt("quad_x", 0) to getInt("quad_y", 0) else null
    }
    fun setQuadPos(ctx: Context, p: Pair<Int, Int>?) = prefs(ctx).edit().apply {
        if (p == null) remove("quad_x").remove("quad_y") else putInt("quad_x", p.first).putInt("quad_y", p.second)
    }.apply()

    /** Two touch spots, one above the other: Now's wheel on top, the apps below. */
    fun spotPair(ctx: Context): Boolean = prefs(ctx).getBoolean("spot_pair", false)
    fun setSpotPair(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("spot_pair", v).apply()

    /** The top spot's corner on screen in pixels, kept apart from the single spot's; -1 = not placed yet. */
    fun pairX(ctx: Context): Int = prefs(ctx).getInt("pair_x", -1)
    fun pairY(ctx: Context): Int = prefs(ctx).getInt("pair_y", -1)
    fun setPairPos(ctx: Context, x: Int, y: Int) = prefs(ctx).edit().putInt("pair_x", x).putInt("pair_y", y).apply()

    /** Space between the two spots. */
    val PAIR_GAPS = listOf(8, 40, 80, 140, 220)
    fun pairGapDp(ctx: Context): Int = prefs(ctx).getInt("pair_gap", 80)
    fun setPairGapDp(ctx: Context, v: Int) = prefs(ctx).edit().putInt("pair_gap", v).apply()

    const val LOCK_OFF = 0
    const val LOCK_PICK_FIRST = 1
    const val LOCK_UNLOCK_FIRST = 2
    val LOCK_NAMES = listOf("off", "pick an app, then unlock", "unlock, then pick an app")

    /** Flick pad with the lock screen: off, before unlocking, or right after. */
    fun lockMode(ctx: Context): Int = prefs(ctx).getInt("lock_mode", LOCK_OFF)
    fun setLockMode(ctx: Context, v: Int) = prefs(ctx).edit().putInt("lock_mode", v).apply()

    /** The background service is needed for the spot, the lock screen pad or swiping on the zones. */
    fun serviceWanted(ctx: Context) = spotOn(ctx) || lockMode(ctx) != LOCK_OFF || zoneSwipe(ctx)

    // ---------------------------------------------------------------- zones

    /** Swipe on the zones widget without tapping it first (needs the touch layer). */
    fun zoneSwipe(ctx: Context): Boolean = prefs(ctx).getBoolean("zone_swipe", false)
    fun setZoneSwipe(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("zone_swipe", v).apply()

    fun zoneOrder(ctx: Context): List<Zone> = Zones.parseOrder(prefs(ctx).getString("zone_order", null))
    fun setZoneOrder(ctx: Context, v: List<Zone>) =
        prefs(ctx).edit().putString("zone_order", v.joinToString(",") { it.id }).apply()

    /** What an app last handed over for its zone (JSON, as sent). */
    fun zone(ctx: Context, z: Zone): String? = prefs(ctx).getString("zone_" + z.id, null)
    fun setZone(ctx: Context, z: Zone, json: String) = prefs(ctx).edit().putString("zone_" + z.id, json).apply()

    /** The people garden as Now last sent it (JSON). */
    fun garden(ctx: Context): String? = prefs(ctx).getString("garden", null)
    fun setGarden(ctx: Context, json: String) = prefs(ctx).edit().putString("garden", json).apply()

    /** What [pkg] last said about its habits (JSON, as sent). */
    fun habits(ctx: Context, pkg: String): String? = prefs(ctx).getString("habits_$pkg", null)
    fun setHabits(ctx: Context, pkg: String, json: String) = prefs(ctx).edit().putString("habits_$pkg", json).apply()

    /** Where the zones are on screen; [cand] is a reading that still has to be seen twice. */
    fun zoneGrid(ctx: Context): ZoneGrid? = ZoneGrid.decode(prefs(ctx).getString("zone_grid", null))
    fun setZoneGrid(ctx: Context, g: ZoneGrid) = prefs(ctx).edit().putString("zone_grid", g.encode()).apply()
    fun zoneGridCand(ctx: Context): ZoneGrid? = ZoneGrid.decode(prefs(ctx).getString("zone_grid_cand", null))
    fun setZoneGridCand(ctx: Context, g: ZoneGrid) = prefs(ctx).edit().putString("zone_grid_cand", g.encode()).apply()

    /** Keep the spot exactly over the widget's centre (follows the widget as you use it). */
    fun spotAuto(ctx: Context): Boolean = prefs(ctx).getBoolean("spot_auto", true)
    fun setSpotAuto(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("spot_auto", v).apply()

    /** Show the spot only while the home screen is showing (needs usage access). */
    fun spotHomeOnly(ctx: Context): Boolean = prefs(ctx).getBoolean("spot_home", spotQuad(ctx)) // it's big: not over other apps
    fun setSpotHomeOnly(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("spot_home", v).apply()

    fun dwellMs(ctx: Context): Long = prefs(ctx).getLong("dwell", 300L)
    fun setDwellMs(ctx: Context, v: Long) = prefs(ctx).edit().putLong("dwell", v).apply()

    /** Practice mode: show what was picked instead of opening it. */
    fun practice(ctx: Context): Boolean = prefs(ctx).getBoolean("practice", false)
    fun setPractice(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("practice", v).apply()

    /** After tapping the widget, show the ring on it if no flick has started by then. 0 = never. */
    fun ringDelayMs(ctx: Context): Long = prefs(ctx).getLong("ring_delay", 500L)
    fun setRingDelayMs(ctx: Context, v: Long) = prefs(ctx).edit().putLong("ring_delay", v).apply()

    const val DOT_WHITE = 0
    const val DOT_GREY = 1
    const val DOT_OFF = 2
    val DOT_NAMES = listOf("small white dots", "grey dots", "hidden")

    /** How empty spots look, on the widget and in the ring. */
    fun dotStyle(ctx: Context): Int = prefs(ctx).getInt("dot_style", DOT_WHITE)
    fun setDotStyle(ctx: Context, v: Int) = prefs(ctx).edit().putInt("dot_style", v).apply()

    /** Ask "Call X?" before a call starts (only matters when Flick may call directly). */
    fun confirmCalls(ctx: Context): Boolean = prefs(ctx).getBoolean("confirm_calls", true)
    fun setConfirmCalls(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("confirm_calls", v).apply()

    /** Open an app's widget panel instead of the app, when it offers one. */
    fun preferPanels(ctx: Context): Boolean = prefs(ctx).getBoolean("prefer_panels", true)
    fun setPreferPanels(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("prefer_panels", v).apply()

    /** Extra rings around a tapped-open ring, showing what's deeper: 0 (just the 8), 1 or 2. */
    fun outerRings(ctx: Context): Int = prefs(ctx).getInt("outer_rings", 1)
    fun setOuterRings(ctx: Context, v: Int) = prefs(ctx).edit().putInt("outer_rings", v).apply()

    /** How long an open ring (tapped open, or after unlocking) stays up untouched; 0 = until closed. */
    val RING_STAY = listOf(5_000L, 10_000L, 20_000L, 30_000L, 60_000L, 0L)
    fun ringStayMs(ctx: Context): Long = prefs(ctx).getLong("ring_stay", 10_000L)
    fun setRingStayMs(ctx: Context, v: Long) = prefs(ctx).edit().putLong("ring_stay", v).apply()

    /**
     * Every wheel starts with "what are you doing?" (Now's ring), then the apps, when Now has sent
     * one: the widget (its folders too), the touch spot and the lock screen pad. With two touch
     * spots the top one is always Now's and the bottom one always the apps.
     */
    fun askDoing(ctx: Context): Boolean = prefs(ctx).getBoolean("ask_doing", true)
    fun setAskDoing(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("ask_doing", v).apply()

    /** Now's last ring (JSON, as sent), or null if none ever came. */
    fun nowRing(ctx: Context): String? = prefs(ctx).getString("now_ring", null)
    fun setNowRing(ctx: Context, json: String?) =
        prefs(ctx).edit().apply { if (json == null) remove("now_ring") else putString("now_ring", json) }.apply()

    fun haptics(ctx: Context): Boolean = prefs(ctx).getBoolean("haptics", true)
    fun setHaptics(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("haptics", v).apply()

    // ---------------------------------------------------------------- recents

    /** Same thing in the menu? Apps by package, people by number + action, links by address. */
    fun key(s: Slot): String = when (s) {
        is Slot.App -> "app:" + s.pkg
        is Slot.Contact -> "contact:" + s.number + ":" + s.action
        is Slot.Link -> "link:" + s.url
        is Slot.Widget -> "widget:" + s.provider
        is Slot.Folder -> "folder:" + s.name
        is Slot.Act -> "act:" + s.zone.id + ":" + s.key
    }

    /** Anything opened through Flick (apps, people, links), newest first, with when. */
    fun nodes(ctx: Context): List<Pair<Slot, Long>> {
        val arr = runCatching { JSONArray(prefs(ctx).getString("nodes", "[]")) }.getOrElse { JSONArray() }
        return (0 until arr.length()).mapNotNull {
            val o = arr.getJSONObject(it)
            slotFromJson(o.getString("slot"))?.let { s -> s to o.getLong("ts") }
        }
    }

    fun addNode(ctx: Context, s: Slot) {
        if (s is Slot.Folder || s is Slot.Act) return
        val k = key(s)
        val list = listOf(s to System.currentTimeMillis()) + nodes(ctx).filter { key(it.first) != k }
        val arr = JSONArray()
        list.take(12).forEach { (slot, ts) -> arr.put(JSONObject().put("slot", slotToJson(slot)).put("ts", ts)) }
        prefs(ctx).edit().putString("nodes", arr.toString()).apply()
    }

    class Recent(val pkg: String, val label: String, val route: String)

    fun recents(ctx: Context): List<Recent> {
        val arr = runCatching { JSONArray(prefs(ctx).getString("recents", "[]")) }.getOrElse { JSONArray() }
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Recent(o.getString("pkg"), o.optString("label"), o.optString("route"))
        }
    }

    /** Remembers a launch (newest first, one entry per app). [route] is e.g. "More › Deeper". */
    fun addRecent(ctx: Context, pkg: String, label: String, route: String) {
        val list = listOf(Recent(pkg, label, route)) + recents(ctx).filter { it.pkg != pkg }
        val arr = JSONArray()
        list.take(10).forEach { arr.put(JSONObject().put("pkg", it.pkg).put("label", it.label).put("route", it.route)) }
        prefs(ctx).edit().putString("recents", arr.toString()).apply()
    }
}
