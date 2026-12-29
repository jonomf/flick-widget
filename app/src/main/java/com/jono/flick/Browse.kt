package com.jono.flick

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import org.xmlpull.v1.XmlPullParser

/** Opening a media app where you choose something, rather than wherever it was left (often its player). */
object Browse {
    private const val POCKETCASTS = "au.com.shiftyjelly.pocketcasts"
    private const val YTMUSIC = "com.google.android.apps.youtube.music"
    private const val ANDROID = "http://schemas.android.com/apk/res/android"

    /** Null when the app has no such way in that's known: then it's opened the usual way. */
    fun intent(ctx: Context, pkg: String): Intent? = listOf(
        // Pocket Casts' own "Podcasts" shortcut (its shortcuts.xml).
        { if (pkg == POCKETCASTS) Intent(Intent.ACTION_VIEW).setClassName(pkg, "$pkg.ui.MainActivity").putExtra("launch-page", "podcasts") else null },
        { shortcut(ctx, pkg) },
        { if (pkg == YTMUSIC) Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/library")).setPackage(pkg) else null },
    ).firstNotNullOfOrNull { make -> runCatching { make() }.getOrNull()?.takeIf { opens(ctx, it, pkg) } }

    private fun opens(ctx: Context, i: Intent, pkg: String): Boolean {
        val a = ctx.packageManager.resolveActivity(i, 0)?.activityInfo ?: return false
        return a.packageName == pkg && a.exported && a.permission == null
    }

    /** The "Library" shortcut on the app's icon, if it has one: read from the app itself, so it's what this version offers. */
    private fun shortcut(ctx: Context, pkg: String): Intent? {
        val pm = ctx.packageManager
        val res = pm.getResourcesForApplication(pkg)
        val launchers = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), PackageManager.GET_META_DATA,
        )
        for (l in launchers) {
            val x = l.activityInfo.loadXmlMetaData(pm, "android.app.shortcuts") ?: continue
            x.use {
                var library = false
                var found: Intent? = null
                while (x.next() != XmlPullParser.END_DOCUMENT) {
                    if (x.eventType == XmlPullParser.START_TAG && x.name == "shortcut") {
                        val label = x.getAttributeResourceValue(ANDROID, "shortcutShortLabel", 0)
                        val names = listOf(
                            x.getAttributeValue(ANDROID, "shortcutId").orEmpty(),
                            if (label == 0) "" else runCatching { res.getResourceEntryName(label) }.getOrDefault(""),
                        )
                        library = x.getAttributeBooleanValue(ANDROID, "enabled", true) && names.any { it.contains("library", ignoreCase = true) }
                    } else if (x.eventType == XmlPullParser.START_TAG && x.name == "intent" && library) {
                        found = Intent.parseIntent(res, x, x) // the last one is the screen itself, those before it are what's behind it
                    } else if (x.eventType == XmlPullParser.END_TAG && x.name == "shortcut" && found != null) {
                        return found
                    }
                }
            }
        }
        return null
    }

    /** Opens [app] there. False when it has to be opened the usual way. */
    fun open(ctx: Context, app: Slot.App, opts: Bundle? = null): Boolean {
        val i = intent(ctx, app.pkg) ?: return false
        return runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), opts) }.isSuccess
    }
}
