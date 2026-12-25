package com.jono.flick

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Optional, for "only on the home screen": Android tells Flick the moment another app's screen
 * comes to the front, so the touch spot hides and shows exactly, with no checking. Flick only
 * reads which app it is (the package name); it doesn't read screen content (not requested).
 */
class FlickAccessibility : AccessibilityService() {
    override fun onServiceConnected() {
        running = true
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        running = false
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        val cls = e.className?.toString() ?: return
        // Only full app screens (activities) count, not pop-ups, the keyboard or the shade.
        val isActivity = runCatching { packageManager.getActivityInfo(ComponentName(pkg, cls), 0) }.isSuccess
        if (isActivity) SpotService.instance?.onAppInFront(pkg, cls)
    }

    override fun onInterrupt() {}

    companion object {
        @Volatile var running = false
            private set

        fun enabled(ctx: Context): Boolean {
            val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return on.split(':').any { it.equals(ComponentName(ctx, FlickAccessibility::class.java).flattenToString(), true) }
        }
    }
}
