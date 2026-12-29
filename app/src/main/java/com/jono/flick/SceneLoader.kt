package com.jono.flick

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import java.util.concurrent.Executors

/** Gathers what the touch spot's zones show ([Scene]). Reads files and other apps, so never on the main thread. */
object SceneLoader {
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "flick-scene").apply { priority = Thread.NORM_PRIORITY - 1 }
    }

    /** [done] gets it, on the worker thread. [size]: how big the spot is, in pixels. */
    fun load(ctx: Context, size: Int, done: (Scene) -> Unit) {
        val app = ctx.applicationContext
        worker.execute { runCatching { gather(app, size) }.onSuccess(done) }
    }

    private fun gather(ctx: Context, size: Int): Scene {
        val now = Doing.parse(Store.nowRing(ctx))
        val media = ZoneLink.sent(ctx, Zone.MEDIA)
        val pictures = pictures(ctx)
        fun photo(name: String): Bitmap? = People.match(name, pictures.keys)?.let { Icons.photo(ctx, pictures.getValue(it)) }
        return Scene(
            now = now,
            photos = now?.on?.with.orEmpty().mapNotNull { p -> photo(p.name)?.let { People.key(p.name) to it } }.toMap(),
            media = media?.state,
            cover = media?.state?.art?.let { art(ctx, it, size / 3) },
            recent = media?.let { Zones.covers(it) }.orEmpty().take(2).mapNotNull { art(ctx, it, size / 5) },
            momma = ZoneLink.sent(ctx, Zone.MOMMA)?.state,
            mommaPhoto = MOMMA_NAMES.firstNotNullOfOrNull { photo(it) },
            apps = ZoneApps.pick(RecentApps.nodes(ctx, launchable(ctx), 60), Store.menu(ctx), Store.zoneApps(ctx)).map { Icons.bitmap(ctx, it, (size * 0.23f).toInt().coerceAtLeast(1)) },
        )
    }

    private val MOMMA_NAMES = listOf("Momma", "Mom", "Mum", "Mama")

    /** Everyone Flick has a picture of, by name: the ones you set, then the people on your wheels. */
    fun pictures(ctx: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>(Store.people(ctx))
        fun walk(f: Slot.Folder) {
            f.slots.forEach { s ->
                if (s is Slot.Contact && s.photo != null && out.keys.none { People.key(it) == People.key(s.name) }) out[s.name] = s.photo
                if (s is Slot.Folder) walk(s)
            }
        }
        walk(Store.menu(ctx))
        Wheels.EDITABLE.forEach { z -> Store.wheel(ctx, z)?.let { walk(it) } }
        return out
    }

    // Covers and the list of apps change rarely; the spot reads them often.
    private val arts = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap>) = size > 8
    }

    private fun art(ctx: Context, uri: String, px: Int): Bitmap? =
        arts["$px $uri"] ?: Icons.art(ctx, uri, px)?.also { arts["$px $uri"] = it }

    private var apps: List<Slot.App> = emptyList()
    private var appsAt = 0L

    private fun launchable(ctx: Context): List<Slot.App> {
        val t = SystemClock.elapsedRealtime()
        if (apps.isEmpty() || t - appsAt > 10 * 60_000L) {
            apps = Store.launchableApps(ctx)
            appsAt = t
        }
        return apps
    }
}
