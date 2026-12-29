package com.jono.flick

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build

/**
 * Talking to the apps behind the zones (docs/ZONES.md). Their rings come in through [ZoneReceiver];
 * picks go out by opening the app's own FLICK_PICK screen (it may need to ask something), and only if
 * the installed app is signed with its pinned certificate.
 */
object ZoneLink {
    private fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun genuine(ctx: Context, p: Zones.Provider): Boolean = genuine(ctx, p.pkg, p.cert)

    fun genuine(ctx: Context, pkg: String, cert: String): Boolean = runCatching {
        ctx.packageManager.hasSigningCertificate(pkg, bytes(cert), PackageManager.CERT_INPUT_SHA256)
    }.getOrDefault(false)

    /** Asks the zone's app how it stands now. */
    fun request(ctx: Context, z: Zone) {
        val app = ctx.applicationContext
        if (z == Zone.NOW || z == Zone.FEEL) {
            NowLink.requestRing(app)
            return
        }
        val p = Zones.provider(z) ?: return
        Thread {
            runCatching { if (genuine(app, p)) app.sendBroadcast(Intent(p.requestAction).setPackage(p.pkg)) }
        }.apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    fun requestAll(ctx: Context) = listOf(Zone.NOW, Zone.MOMMA, Zone.MEDIA).forEach { request(ctx, it) }

    /** Does what was picked. False when the app isn't there (any more). */
    fun pick(ctx: Context, a: Slot.Act): Boolean {
        if (a.zone == Zone.NOW) {
            if (a.key == Wheels.PANEL) {
                val ok = NowLink.openPanel(ctx)
                if (!ok) android.widget.Toast.makeText(ctx, "Couldn't open Now's panel. Is Now up to date?", android.widget.Toast.LENGTH_LONG).show()
                return ok
            }
            if (a.key == Wheels.DAY) {
                val ok = DayLink.open(ctx)
                if (!ok) android.widget.Toast.makeText(ctx, "Couldn't open the day. Is Now up to date?", android.widget.Toast.LENGTH_LONG).show()
                return ok
            }
            val answer = Wheels.answer(a.key, Doing.parse(Store.nowRing(ctx)))
            val at = System.currentTimeMillis()
            when {
                answer == null -> android.widget.Toast.makeText(ctx, "Nothing planned right now", android.widget.Toast.LENGTH_SHORT).show()
                !NowLink.open(ctx, answer, at) -> NowLink.send(ctx, answer, at)
            }
            return true
        }
        val p = Zones.provider(a.zone) ?: return false
        if (!genuine(ctx, p)) return false
        val i = Intent(p.pickAction).setPackage(p.pkg)
            .putExtra(Zones.EXTRA_KEY, a.key).putExtra(Zones.EXTRA_AT, System.currentTimeMillis())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val opts = if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle() else null
        return runCatching { ctx.startActivity(i, opts) }.isSuccess
    }

    fun sent(ctx: Context, z: Zone): Zones.Sent? = Zones.parse(z, Store.zone(ctx, z))

    // ---------------------------------------------------------------- the editable wheels

    /** Everything [z]'s app offers for its wheel. */
    fun options(ctx: Context, z: Zone): List<Slot> =
        if (z == Zone.NOW) Doing.parse(Store.nowRing(ctx))?.let { Wheels.nowOptions(it) }.orEmpty()
        else sent(ctx, z)?.options.orEmpty().let { o ->
            if (z == Zone.MEDIA) Wheels.withAppFolders(o) { mediaApps(ctx, it) } else o
        }

    /** The installed apps one of Media's folders starts with. Kept a while: opening the ring mustn't wait. */
    private fun mediaApps(ctx: Context, key: String): List<Slot.App> {
        val now = android.os.SystemClock.elapsedRealtime()
        starters[key]?.let { (at, apps) -> if (now - at < STARTERS_MS) return apps }
        val pm = ctx.packageManager
        val apps = Wheels.MEDIA_APPS[key].orEmpty().mapNotNull { pkg ->
            runCatching {
                if (pm.getLaunchIntentForPackage(pkg) == null) null
                else Slot.App(pkg, pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString())
            }.getOrNull()
        }
        starters[key] = now to apps
        return apps
    }

    private const val STARTERS_MS = 10 * 60_000L
    private val starters = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Slot.App>>>()

    /** [z]'s wheel as it is now: your layout, else its app's. Null when the app has never been heard from. */
    fun wheel(ctx: Context, z: Zone): Slot.Folder? {
        val options: List<Slot>
        val own: Slot.Folder
        if (z == Zone.NOW) {
            val ring = Doing.parse(Store.nowRing(ctx)) ?: return null
            options = Wheels.nowOptions(ring)
            own = Wheels.nowDefault(ring)
        } else {
            val s = sent(ctx, z) ?: return null
            options = s.options
            own = s.ring
        }
        var layout = Store.wheel(ctx, z)
        if (z == Zone.MEDIA && !Store.mediaTurned(ctx)) {
            layout = layout?.let { Wheels.towardsTiles(it) }?.also { Store.setWheel(ctx, z, it) }
            Store.setMediaTurned(ctx, true)
        }
        if (layout == null) layout = if (z == Zone.MEDIA) Wheels.towardsTiles(own) else own // (a Media app from before the tiles)
        return Wheels.resolve(if (z == Zone.MEDIA) Wheels.withAppFolders(layout) { mediaApps(ctx, it) } else layout, options)
    }

    /** What the centre of [z]'s wheel says. */
    fun hubLines(ctx: Context, z: Zone): List<String> {
        if (z != Zone.NOW) {
            val s = sent(ctx, z)?.state ?: return emptyList()
            return listOf(s.title, s.line).filter { it.isNotBlank() }
        }
        val ring = Doing.parse(Store.nowRing(ctx)) ?: return emptyList()
        val clock = if (android.text.format.DateFormat.is24HourFormat(ctx)) "H:mm" else "h:mm"
        return Doing.onLines(ring, false) { android.text.format.DateFormat.format(clock, it).toString() }
    }

    /** A fresh ring came from Now while [v] shows Now's wheel. */
    fun refresh(ctx: Context, v: FlickView) {
        wheel(ctx, Zone.NOW)?.let { v.updateWheel(it, hubLines(ctx, Zone.NOW)) }
    }

    /** The view that draws and handles [z]'s ring, for the widget's screen and the touch layer alike. */
    fun view(ui: Context, z: Zone, l: FlickView.Listener): FlickView {
        val nowRing = if (z == Zone.NOW || z == Zone.FEEL || z == Zone.ALL) Doing.parse(Store.nowRing(ui)) else null
        fun missing(what: String) = FlickView(ui, Slot.Folder(z.title), l).apply { useFixed(listOf(what, "isn't", "connected")) }
        return when (z) {
            Zone.APPS -> FlickView(ui, Store.menu(ui), l)
            Zone.FEEL -> if (nowRing == null) missing("Now") else {
                DayLink.prepare(ui)
                FlickView(ui, Slot.Folder("Feeling"), l).apply { useFeelOnly() }
            }
            Zone.ALL -> {
                val apps = Store.menu(ui)
                FlickView(ui, apps, l).apply {
                    useEverything(Zones.everything(nowRing, apps, Zones.PROVIDERS.associate { it.zone to sent(ui, it.zone) },
                        Wheels.EDITABLE.mapNotNull { z -> wheel(ui, z)?.let { z to it } }.toMap()), nowRing)
                }
            }
            Zone.NOW, Zone.MOMMA, Zone.MEDIA -> {
                val w = wheel(ui, z)
                if (w == null) missing(z.title) else FlickView(ui, w, l).apply { useWheel(z, hubLines(ui, z)) }
            }
        }
    }

    // ---------------------------------------------------------------- where the zones are

    const val EXTRA_CELL = "zone_cell"
    const val EXTRA_COLS = "zone_cols"
    const val EXTRA_ROWS = "zone_rows"

    /** A tap on the zones widget: it's showing right now, and this is where that cell is. */
    fun tapped(ctx: Context, i: Intent) {
        val cell = i.getIntExtra(EXTRA_CELL, -1)
        val b: Rect = i.sourceBounds ?: return
        if (cell < 0) return
        val cols = i.getIntExtra(EXTRA_COLS, 1)
        val rows = i.getIntExtra(EXTRA_ROWS, 1)
        val slop = (8 * ctx.resources.displayMetrics.density).toInt()
        val screen = ctx.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
        val g = ZoneGrid.from(
            b.left, b.top, b.right, b.bottom, cell, cols, rows,
            Zones.shown(Store.zoneOrder(ctx), cols * rows), screen.width(), screen.height(), slop,
        ) ?: return
        // A tap while the home screen is still zooming back in reads wrong: a new place has to be
        // read twice in a row before it's believed (the first ever is taken as is).
        val known = Store.zoneGrid(ctx)
        val agrees = g.near(Store.zoneGridCand(ctx), slop)
        Store.setZoneGridCand(ctx, g)
        if (known != null && !g.near(known, slop) && !agrees) return
        Store.setZoneGrid(ctx, g)
        SpotService.instance?.zonesTapped()
    }
}

/** An app's zone, ready-made. Only apps holding Flick's ZONE permission (certificates in values/now.xml). */
class ZoneReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Zones.ACTION_ZONE) return
        val zone = Zone.of(i.getStringExtra(Zones.EXTRA_ZONE)) ?: return
        val p = Zones.provider(zone) ?: return
        if (Build.VERSION.SDK_INT >= 34) {
            val from = sentFromPackage
            if (from != null && from != p.pkg) return // each app only its own zone
        }
        val json = i.getStringExtra(Zones.EXTRA_JSON) ?: return
        val fresh = Zones.parse(zone, json) ?: return
        val old = ZoneLink.sent(ctx, zone)
        if (old != null && old.at > fresh.at) return
        Store.setZone(ctx, zone, json)
        SpotService.instance?.ringChanged() // its corner of the spot
        ZonesWidget.renderAll(ctx)
    }
}
