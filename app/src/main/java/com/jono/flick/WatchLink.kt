package com.jono.flick

import android.content.Context
import android.net.Uri
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService

/** Flick on the watch: passes Now's ring on to it. Without a watch (or Play services) nothing happens. */
object WatchLink {
    /** Keeps the watch's copy of Now's ring the same as ours; null removes it. */
    fun push(ctx: Context, json: String?) {
        runCatching {
            val data = Wearable.getDataClient(ctx.applicationContext)
            if (json == null) {
                data.deleteDataItems(Uri.Builder().scheme("wear").path(WatchWire.PATH_RING).build())
            } else {
                val r = PutDataMapRequest.create(WatchWire.PATH_RING)
                r.dataMap.putString(WatchWire.KEY_RING, json)
                data.putDataItem(r.asPutDataRequest().setUrgent())
            }
        }
    }
}

/** The watch asks for the ring, or answers it. Answers go on to Now exactly like the phone's own. */
class WatchService : WearableListenerService() {
    override fun onMessageReceived(e: MessageEvent) {
        when (e.path) {
            WatchWire.PATH_REQUEST -> {
                WatchLink.push(this, Store.nowRing(this))
                NowLink.requestRing(this)
            }
            WatchWire.PATH_ANSWER -> {
                val r = WatchWire.parseAnswer(String(e.data, Charsets.UTF_8)) ?: return
                if (WatchWire.fresh(r.at, System.currentTimeMillis())) NowLink.send(this, r.answer, r.at)
            }
        }
    }
}
