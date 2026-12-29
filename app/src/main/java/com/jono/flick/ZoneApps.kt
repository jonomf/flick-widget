package com.jono.flick

/**
 * What the spot's Apps zone shows: the apps, people and links you used last, minus those you already
 * have in front of you another way. Widget apps are used through their widgets, players are in the
 * Media zone, and the store and settings are only passed through. Pure, unit-tested.
 */
object ZoneApps {
    const val COUNT = 6
    /** Up, right, down, left on the Apps ring: what's there fills the places left over. */
    private val MAIN = listOf(0, 2, 4, 6)

    private val UTILITIES = setOf(
        "com.android.vending", "com.android.settings", "com.android.documentsui", "com.google.android.documentsui",
        "com.google.android.apps.nbu.files", "com.google.android.packageinstaller", "com.android.packageinstaller",
        "com.google.android.permissioncontroller", "com.android.permissioncontroller",
    )
    private val PLAYERS = Wheels.MEDIA_APPS.values.flatten().toSet()

    /** [chosen]: your own yes or no for an app (Settings), which comes first. */
    fun shows(pkg: String, chosen: Map<String, Boolean>): Boolean =
        chosen[pkg] ?: !(pkg.startsWith("com.jono.") || pkg in UTILITIES || pkg in PLAYERS)

    /** [recent], newest first, then the main four of [ring], each once. */
    fun pick(recent: List<Slot>, ring: Slot.Folder, chosen: Map<String, Boolean>): List<Slot> =
        (recent.filter { it !is Slot.App || shows(it.pkg, chosen) } + MAIN.mapNotNull { ring.slots[it] })
            .distinctBy { Store.key(it) }.take(COUNT)
}
