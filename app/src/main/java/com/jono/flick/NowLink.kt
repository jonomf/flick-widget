package com.jono.flick

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Talking to Now (com.jono.nowwidget): its ring comes in through [RingReceiver]; answers and
 * requests go out as explicit broadcasts to Now's package, and only if the installed Now is
 * signed with the pinned certificate ([Doing.NOW_CERT_SHA256]). All of it off the main thread.
 */
object NowLink {
    /** Set while the overlay is open: a fresh ring arrived (called on the main thread). */
    @Volatile var onRing: ((Doing.Ring) -> Unit)? = null

    private val cert: ByteArray by lazy {
        val h = Doing.NOW_CERT_SHA256
        ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /** True when Now is installed and signed with its pinned certificate. */
    fun nowOk(ctx: Context): Boolean = runCatching {
        ctx.packageManager.hasSigningCertificate(Doing.NOW_PKG, cert, PackageManager.CERT_INPUT_SHA256)
    }.getOrDefault(false)

    private fun background(block: () -> Unit) {
        Thread { runCatching(block) }.apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /** Asks Now for a fresh ring. No genuine Now: forget the cached ring (next open is apps first). */
    fun requestRing(ctx: Context) {
        val app = ctx.applicationContext
        background {
            if (nowOk(app)) {
                app.sendBroadcast(Intent(Doing.ACTION_RING_REQUEST).setPackage(Doing.NOW_PKG))
            } else if (Store.nowRing(app) != null) {
                Store.setNowRing(app, null)
            }
        }
    }

    /**
     * "Add a note": not a broadcast (a receiver can't open a screen). While Flick is in front, open
     * Now's note entry directly. Not there, or not the genuine Now: nothing happens.
     */
    fun openNote(ctx: Context, at: Long) = openBox(ctx, Doing.ACTION_NOTE, at)

    /** "Something happened": Now's event box, the same way. What's on goes on. */
    fun openEvent(ctx: Context, at: Long) = openBox(ctx, Doing.ACTION_EVENT, at)

    /** The box [a] stands for, if it's one of those ([Doing.Pick.opens]). False: it's an answer to send. */
    fun open(ctx: Context, a: Doing.Answer, at: Long): Boolean {
        when (a.pick) {
            Doing.Pick.NOTE -> openNote(ctx, at)
            Doing.Pick.EVENT -> openEvent(ctx, at)
            Doing.Pick.WHICH -> openBox(ctx, Doing.ACTION_TITLE, at)
            else -> return false
        }
        return true
    }

    private fun openBox(ctx: Context, action: String, at: Long) {
        val i = Intent(action).setPackage(Doing.NOW_PKG).putExtra("at", at)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (ctx.packageManager.resolveActivity(i, 0) == null || !nowOk(ctx)) return
        runCatching { ctx.startActivity(i) }
    }

    /** Now's full panel: what's on, people, places, feelings. False without a Now that can open it. */
    fun openPanel(ctx: Context): Boolean {
        val i = Intent(Doing.ACTION_PANEL).setPackage(Doing.NOW_PKG).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (ctx.packageManager.resolveActivity(i, 0) == null || !nowOk(ctx)) return false
        return runCatching { ctx.startActivity(i) }.isSuccess
    }

    /** Sends what was picked to Now. */
    fun send(ctx: Context, a: Doing.Answer, at: Long) {
        val app = ctx.applicationContext
        background {
            if (!nowOk(app)) return@background
            val i = Intent(Doing.ACTION_DOING).setPackage(Doing.NOW_PKG).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            for ((k, v) in Doing.extras(a, at)) when (v) {
                is Long -> i.putExtra(k, v)
                is Int -> i.putExtra(k, v)
                else -> i.putExtra(k, v.toString())
            }
            app.sendBroadcast(i)
        }
    }
}

/**
 * Now's ring. The manifest lets only apps holding com.jono.flick.permission.RING send it, a
 * permission granted only to apps signed with Now's certificate (knownSigner). Where Android says
 * who sent it (Now opted in to share its identity), that must be Now too.
 */
class RingReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Doing.ACTION_RING) return
        if (Build.VERSION.SDK_INT >= 34) {
            val from = sentFromPackage
            if (from != null && (from != Doing.NOW_PKG || !NowLink.nowOk(ctx))) return
        }
        val json = i.getStringExtra(Doing.EXTRA_RING) ?: return
        val ring = Doing.parse(json) ?: return
        // Out-of-order deliveries: keep the newest.
        val old = Doing.parse(Store.nowRing(ctx))
        if (old != null && old.at > ring.at) return
        Store.setNowRing(ctx, json)
        Store.meet(ctx, ring.on?.with.orEmpty().map { it.name })
        NowLink.onRing?.invoke(ring)
        SpotService.instance?.ringChanged() // the Now spot shows what's on
        ZonesWidget.renderAll(ctx)
    }
}
