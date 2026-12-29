package com.jono.flick

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import java.io.ByteArrayOutputStream

/**
 * The day as a panel: Now draws it (it has the whole log, with notes and other days; docs/FLICK.md there), and
 * Flick sends its people's pictures along, since only Flick has those. They're made ready when the feeling ring
 * opens, so opening the day never waits: not ready yet, it opens with initials.
 */
object DayLink {
    private const val SIZE = 96
    private const val MOST = 60
    /** All of them together: an intent can't carry much. */
    private const val MOST_BYTES = 400_000

    @Volatile private var ready: Bundle? = null
    /** Which pictures [ready] was made from. */
    @Volatile private var from: Map<String, String>? = null

    fun prepare(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            runCatching {
                val have = SceneLoader.pictures(app)
                if (have != from) {
                    ready = bundle(app, have)
                    from = have
                }
            }
        }.apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    private fun bundle(ctx: Context, have: Map<String, String>): Bundle {
        val out = Bundle()
        var left = MOST_BYTES
        for ((name, file) in have.entries.take(MOST)) {
            val b = small(Icons.photo(ctx, file) ?: continue)
            if (b.size > left) break
            left -= b.size
            out.putByteArray(name, b)
        }
        return out
    }

    /** The middle square of [p], small. */
    private fun small(p: Bitmap): ByteArray {
        val side = minOf(p.width, p.height)
        val x = (p.width - side) / 2
        val y = (p.height - side) / 2
        val b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(b).drawBitmap(p, Rect(x, y, x + side, y + side), Rect(0, 0, SIZE, SIZE), Paint(Paint.FILTER_BITMAP_FLAG))
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, it) }.toByteArray()
    }

    /** False without a Now that can open it. */
    fun open(ctx: Context): Boolean {
        val i = Intent(Doing.ACTION_DAY).setPackage(Doing.NOW_PKG).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (ctx.packageManager.resolveActivity(i, 0) == null || !NowLink.nowOk(ctx)) return false
        ready?.let { i.putExtra(Doing.EXTRA_PICTURES, it) }
        return runCatching { ctx.startActivity(i) }.isSuccess
    }
}
