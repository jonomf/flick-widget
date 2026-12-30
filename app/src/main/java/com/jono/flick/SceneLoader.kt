package com.jono.flick

import android.content.Context
import android.graphics.Bitmap
import java.util.concurrent.Executors

/** Gathers what the touch spot's zones show ([Scene]). Reads files and other apps, so never on the main thread. */
object SceneLoader {
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "flick-scene").apply { priority = Thread.NORM_PRIORITY - 1 }
    }

    /** [done] gets it, on the worker thread. [size]: how big the spot is, in pixels. [also]: more people whose pictures it needs. */
    fun load(ctx: Context, size: Int, also: List<String> = emptyList(), done: (Scene) -> Unit) {
        val app = ctx.applicationContext
        worker.execute { runCatching { gather(app, size, also) }.onSuccess(done) }
    }

    private fun gather(ctx: Context, size: Int, also: List<String>): Scene {
        val now = Doing.parse(Store.nowRing(ctx))
        val media = ZoneLink.sent(ctx, Zone.MEDIA)
        val pictures = pictures(ctx)
        fun photo(name: String): Bitmap? = People.match(name, pictures.keys)?.let { Icons.photo(ctx, pictures.getValue(it)) }
        return Scene(
            now = now,
            photos = (now?.on?.with.orEmpty() + now?.day.orEmpty().flatMap { it.with } + now?.events.orEmpty().flatMap { it.with })
                .map { it.name }.plus(also).distinctBy { People.key(it) }.mapNotNull { n -> photo(n)?.let { People.key(n) to it } }.toMap(),
            media = media?.state,
            cover = media?.state?.art?.let { art(ctx, it, size / 3) },
            recent = media?.let { Zones.covers(it) }.orEmpty().take(2).mapNotNull { art(ctx, it, size / 5) },
            tiles = media?.tiles.orEmpty().map { t -> t to t.art?.let { art(ctx, it, (size * MediaArc.SIDE).toInt()) } },
            momma = ZoneLink.sent(ctx, Zone.MOMMA)?.state,
            mommaPhoto = MOMMA_NAMES.firstNotNullOfOrNull { photo(it) },
            apps = Store.menu(ctx).slots.map { a -> a?.let { Icons.bitmap(ctx, it, (size * Landscape.APP).toInt().coerceAtLeast(1)) } },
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

    // Covers change rarely; the spot reads them often.
    private val arts = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap>) = size > 12
    }

    private fun art(ctx: Context, uri: String, px: Int): Bitmap? =
        arts["$px $uri"] ?: Icons.art(ctx, uri, px)?.also { arts["$px $uri"] = it }
}
