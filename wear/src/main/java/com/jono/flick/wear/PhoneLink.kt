package com.jono.flick.wear

import android.content.Context
import android.net.Uri
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.jono.flick.Doing
import com.jono.flick.WatchWire

/** Flick on the phone, which holds Now's ring and passes answers on. Callbacks come on the main thread. */
class PhoneLink(ctx: Context, private val onRing: (String?) -> Unit) {
    private val app = ctx.applicationContext
    private val data = Wearable.getDataClient(app)

    private val listener = DataClient.OnDataChangedListener { events ->
        for (e in events) {
            if (e.dataItem.uri.path != WatchWire.PATH_RING) continue
            onRing(if (e.type == DataEvent.TYPE_DELETED) null else json(e.dataItem))
        }
    }

    private fun json(i: DataItem): String? = DataMapItem.fromDataItem(i).dataMap.getString(WatchWire.KEY_RING)

    /** Listens for rings, and reads the one already here (that needs no phone). */
    fun start() {
        data.addListener(listener)
        val uri = Uri.Builder().scheme("wear").path(WatchWire.PATH_RING).build()
        data.getDataItems(uri).addOnSuccessListener { items ->
            try {
                items.firstOrNull()?.let { onRing(json(it)) }
            } finally {
                items.release()
            }
        }
    }

    fun stop() {
        data.removeListener(listener)
    }

    /** Asks for a fresh ring; [reached] is false when the phone (with a Flick that knows watches) isn't there. */
    fun request(reached: (Boolean) -> Unit) = send(WatchWire.PATH_REQUEST, ByteArray(0), reached)

    fun answer(a: Doing.Answer, at: Long, reached: (Boolean) -> Unit) =
        send(WatchWire.PATH_ANSWER, WatchWire.answerJson(a, at).toByteArray(Charsets.UTF_8), reached)

    /** To one phone only: an answer that arrived twice would count twice. */
    private fun send(path: String, payload: ByteArray, reached: (Boolean) -> Unit) {
        Wearable.getCapabilityClient(app)
            .getCapability(WatchWire.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE)
            .addOnFailureListener { reached(false) }
            .addOnSuccessListener { info ->
                val node = info.nodes.firstOrNull { it.isNearby } ?: info.nodes.firstOrNull()
                if (node == null) {
                    reached(false)
                } else {
                    Wearable.getMessageClient(app).sendMessage(node.id, path, payload)
                        .addOnSuccessListener { reached(true) }
                        .addOnFailureListener { reached(false) }
                }
            }
    }
}
