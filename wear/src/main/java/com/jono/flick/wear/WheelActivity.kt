package com.jono.flick.wear

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import com.jono.flick.Doing

/**
 * "What are you doing?" on the wrist: Now's wheel, straight away from the last ring the phone sent, then
 * from a fresh one. An answer goes to the phone, is confirmed, and the app closes.
 */
class WheelActivity : Activity() {
    private lateinit var view: WheelView
    private lateinit var link: PhoneLink
    private val main = Handler(Looper.getMainLooper())
    private var answering = false

    private val prefs by lazy { getSharedPreferences("flick", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = WheelView(
            this,
            clock = { DateFormat.format(if (DateFormat.is24HourFormat(this)) "H:mm" else "h:mm", it).toString() },
            onAnswer = ::answer,
        )
        setContentView(view)
        link = PhoneLink(this, ::ringCame)
        show(Doing.parse(prefs.getString(KEY_RING, null)))
    }

    override fun onStart() {
        super.onStart()
        link.start()
        link.request { reached ->
            if (view.hasRing || answering) return@request
            if (!reached) {
                view.say("", "Can't reach Flick on your phone")
            } else {
                main.postDelayed({ if (!view.hasRing) view.say("", "No wheel yet. Open Now on your phone once.") }, 5000)
            }
        }
    }

    /** Every opening starts afresh at the first ring. */
    override fun onStop() {
        super.onStop()
        link.stop()
        main.removeCallbacksAndMessages(null)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!view.back()) finish()
    }

    private fun ringCame(json: String?) {
        prefs.edit().apply { if (json == null) remove(KEY_RING) else putString(KEY_RING, json) }.apply()
        if (!answering) show(Doing.parse(json))
    }

    private fun show(r: Doing.Ring?) {
        view.use(r)
        view.say("", if (r == null) "Asking your phone…" else null)
    }

    private fun answer(a: Doing.Answer, name: String, glyph: String) {
        answering = true
        view.say("…", name)
        link.answer(a, System.currentTimeMillis()) { reached ->
            view.performHapticFeedback(if (reached) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT)
            if (reached) view.say("✓", name) else view.say("✕", "Phone not reached. Nothing was logged.")
            main.postDelayed({ finish() }, if (reached) 1100L else 3000L)
        }
    }

    private companion object {
        const val KEY_RING = "ring"
    }
}
