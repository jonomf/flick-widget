package com.jono.flick

/**
 * The editable wheels: Now, Momma and Media. Each starts as its app suggests; once you change one, your
 * layout is kept here (Store.wheel) as a menu like the apps', whose items are keys ([Slot.Act]). What a
 * key says right now (a label, a cover, a list of recents) always comes fresh from its app. Pure Kotlin.
 */
object Wheels {
    val EDITABLE = listOf(Zone.NOW, Zone.MOMMA, Zone.MEDIA)

    const val UP = "up"
    const val NOTHING = "nothing"
    const val NOTE = "note"
    const val EVENT = "event"
    /** Which game, which movie: what exactly it is that's on. */
    const val WHICH = "which"
    const val PANEL = "panel"
    const val DAY = "day"
    private const val ACT = "act:"

    /** The day so far as a panel: Now's timeline. */
    fun day() = Slot.Act(Zone.NOW, DAY, "The day", "🗓️")

    /** The key of an item one app provides: an action, or a list it fills itself. */
    fun keyOf(s: Slot?): String? = when (s) {
        is Slot.Act -> s.key
        is Slot.Folder -> s.live?.key
        else -> null
    }

    // ---------------------------------------------------------------- Now

    private fun act(a: Doing.Act) = Slot.Act(Zone.NOW, ACT + a.id, a.name, a.emoji.ifBlank { a.name.take(1) })

    /** Everything Now offers for its wheel. */
    fun nowOptions(ring: Doing.Ring): List<Slot> = listOf(
        Slot.Act(
            Zone.NOW, UP, ring.up?.let { Doing.upLabel(it, false) } ?: "Planned step",
            if (ring.up?.tap == "DONE") Doing.GLYPH_DONE else Doing.GLYPH_PLAY,
        ),
        Slot.Act(Zone.NOW, NOTHING, "Nothing right now", Doing.GLYPH_NOTHING),
        Slot.Act(Zone.NOW, NOTE, "Add a note", Doing.GLYPH_NOTE),
        Slot.Act(Zone.NOW, PANEL, "Details", "☰"),
        day(),
    ) + listOfNotNull(
        if (ring.takesEvents) Slot.Act(Zone.NOW, EVENT, "Something happened", Doing.GLYPH_EVENT) else null,
        ring.on?.let { on -> on.ask?.let { Slot.Act(Zone.NOW, WHICH, it, Doing.GLYPH_WHICH) } },
    ) + ring.groups.flatMap { it.acts }.distinctBy { it.id }.map { act(it) }

    /** Now's own arrangement: the planned step up, its groups clockwise, then nothing and a note. */
    fun nowDefault(ring: Doing.Ring): Slot.Folder {
        val o = nowOptions(ring).associateBy { keyOf(it) }
        val root = Slot.Folder("Now")
        root.slots[Doing.UP_SLOT] = o[UP]
        ring.groups.forEachIndexed { gi, g ->
            val at = Doing.GROUP_SLOTS.getOrNull(gi) ?: return@forEachIndexed
            root.slots[at] = when (g.acts.size) {
                0 -> null
                1 -> act(g.acts[0])
                else -> Slot.Folder(g.name, glyph = g.name.take(1).uppercase()).also { f ->
                    g.acts.take(Slot.SLOTS).forEachIndexed { k, a -> f.slots[Doing.actSlot(at, k)] = act(a) }
                }
            }
        }
        root.slots[Doing.SPARE_SLOTS[0]] = o[NOTHING]
        root.slots[Doing.SPARE_SLOTS[1]] = o[NOTE]
        if (root.slots[Doing.EVENT_SLOT] == null) root.slots[Doing.EVENT_SLOT] = o[EVENT]
        return root
    }

    /** What picking [key] tells Now; null when it isn't an answer, or there's no planned step. */
    fun answer(key: String, ring: Doing.Ring?): Doing.Answer? = when {
        key == NOTHING -> Doing.Answer(Doing.Pick.NOTHING)
        key == NOTE -> Doing.Answer(Doing.Pick.NOTE)
        key == WHICH -> Doing.Answer(Doing.Pick.WHICH)
        key == EVENT -> Doing.Answer(Doing.Pick.EVENT)
        key == UP -> ring?.up?.let { Doing.Answer(Doing.Pick.UP, ref = it.ref, tap = it.tap) }
        key.startsWith(ACT) -> key.removePrefix(ACT).toLongOrNull()?.let { Doing.Answer(Doing.Pick.ACT, act = it) }
        else -> null
    }

    // ---------------------------------------------------------------- your layout with today's words

    /** [layout] (or the app's own) with each key as [options] has it now. A key that's gone keeps its old name. */
    fun resolve(layout: Slot.Folder, options: List<Slot>): Slot.Folder {
        val now = options.associateBy { keyOf(it) }
        fun walk(f: Slot.Folder): Slot.Folder {
            val out = Slot.Folder(f.name, glyph = f.glyph)
            f.slots.forEachIndexed { i, s ->
                val k = keyOf(s)
                out.slots[i] = when {
                    k != null -> now[k]?.let { placed(it, i) } ?: s
                    s is Slot.Folder -> walk(s)
                    else -> s
                }
            }
            return out
        }
        return walk(layout)
    }

    /** A list the app fills has its first item straight on: turned to face [at], where it sits. */
    private fun placed(s: Slot, at: Int): Slot {
        val f = s as? Slot.Folder ?: return s
        val out = Slot.Folder(f.name, glyph = f.glyph, live = f.live)
        for (i in 0 until Slot.SLOTS) out.slots[(i + at) % Slot.SLOTS] = f.slots[i]
        return out
    }

    // ---------------------------------------------------------------- Media's folders hold apps

    private const val RECENT = "recent:"

    /** Apps each of Media's folders starts with, if installed (best first). After that they're yours. */
    val MEDIA_APPS = mapOf(
        "recent:MUSIC" to listOf(
            "com.google.android.apps.youtube.music", "com.spotify.music", "com.apple.android.music",
            "com.amazon.mp3", "com.aspiro.tidal", "com.soundcloud.android", "com.bandcamp.android", "com.pandora.android",
        ),
        "recent:BOOKS" to listOf(
            "com.overdrive.mobile.android.libby", "com.audible.application", "com.google.android.apps.books",
            "com.hoopladigital.android", "fm.libro.librofm",
        ),
        "recent:PODCASTS" to listOf(
            "au.com.shiftyjelly.pocketcasts", "de.danoeh.antennapod", "com.bambuna.podcastaddict", "fm.castbox.audiobook.radio.podcast",
        ),
    )

    private fun isRecents(s: Slot?) = keyOf(s)?.startsWith(RECENT) == true

    /** One of Media's lists of recent titles as an ordinary folder of [apps], the first straight on from [at]. */
    private fun appFolder(s: Slot, at: Int, apps: (String) -> List<Slot.App>): Slot {
        val glyph = if (s is Slot.Act) s.glyph else (s as Slot.Folder).glyph
        val f = Slot.Folder(s.label, glyph = glyph?.ifEmpty { null })
        apps(keyOf(s)!!).take(Slot.SLOTS).forEachIndexed { k, a -> f.slots[Doing.actSlot(at, k)] = a }
        return f
    }

    /**
     * Media's wheel with its lists of recent titles (Music, Audiobooks, Podcasts) as ordinary folders of
     * apps, which you can fill and rearrange like any other. Layouts saved before that change too.
     */
    fun withAppFolders(layout: Slot.Folder, apps: (String) -> List<Slot.App>): Slot.Folder {
        fun walk(f: Slot.Folder): Slot.Folder {
            val out = Slot.Folder(f.name, glyph = f.glyph, live = f.live)
            f.slots.forEachIndexed { i, s ->
                out.slots[i] = when {
                    s != null && isRecents(s) -> appFolder(s, i, apps)
                    s is Slot.Folder && s.live == null -> walk(s)
                    else -> s
                }
            }
            return out
        }
        return walk(layout)
    }

    /** The same for what the picker offers. */
    fun withAppFolders(options: List<Slot>, apps: (String) -> List<Slot.App>): List<Slot> =
        options.map { if (isRecents(it)) appFolder(it, 0, apps) else it }

    /** The media tiles, round the middle from 9 o'clock to 12: their type, its folder's name, and its direction. */
    private val TILES = listOf(Triple("MUSIC", "Music", 6), Triple("PODCASTS", "Podcasts", 7), Triple("BOOKS", "Audiobooks", 0))

    /** The direction of the tile for [type] ([Zones.Tile.type]); null when there's no such tile. */
    fun tileSlot(type: String): Int? = TILES.firstOrNull { it.first == type }?.third

    /**
     * Media's wheel with its Music, Podcasts and Audiobooks folders where their tiles are, so a swipe towards a
     * tile opens that app. What was there takes the folder's old place: nothing goes.
     */
    fun towardsTiles(layout: Slot.Folder): Slot.Folder {
        val out = Slot.Folder(layout.name, layout.slots.toMutableList(), glyph = layout.glyph, live = layout.live)
        for ((type, name, at) in TILES) {
            val key = RECENT + type
            fun holds(s: Slot?) = s is Slot.Folder && s.live == null && s.slots.any { it is Slot.App && it.pkg in MEDIA_APPS.getValue(key) }
            val i = out.slots.indexOfFirst { keyOf(it) == key }.takeIf { it >= 0 }
                ?: out.slots.indexOfFirst { it is Slot.Folder && it.live == null && it.name == name }.takeIf { it >= 0 }
                ?: out.slots.indexOfFirst { holds(it) }
            if (i == at) continue
            if (i >= 0) {
                val was = out.slots[at]
                out.slots[at] = turned(out.slots[i], at - i)
                out.slots[i] = turned(was, i - at)
                continue
            }
            // Taken off the wheel: back on, if what's in its place has somewhere to go.
            if (out.slots[at] != null) {
                val free = out.slots.indices.firstOrNull { k -> out.slots[k] == null && TILES.none { it.third == k } } ?: continue
                out.slots[free] = turned(out.slots[at], free - at)
            }
            out.slots[at] = Slot.Act(Zone.MEDIA, key, name, name.take(1))
        }
        return out
    }

    /** A folder moved [by] directions round its ring: what was straight on still is. */
    private fun turned(s: Slot?, by: Int): Slot? {
        val f = (s as? Slot.Folder)?.takeIf { it.live == null } ?: return s
        val n = Slot.SLOTS
        return Slot.Folder(f.name, MutableList(n) { f.slots[((it - by) % n + n) % n] }, f.answer, f.glyph)
    }

    /** [wheel] with each tile's own app straight on in its folder: swiping towards a book from Audible opens Audible, not Libby. */
    fun tileAppsFirst(wheel: Slot.Folder, tiles: List<Zones.Tile>): Slot.Folder {
        val out = Slot.Folder(wheel.name, wheel.slots.toMutableList(), glyph = wheel.glyph, live = wheel.live)
        for (t in tiles) {
            val at = tileSlot(t.type) ?: continue
            val f = (out.slots[at] as? Slot.Folder)?.takeIf { it.live == null } ?: continue
            val i = f.slots.indexOfFirst { it is Slot.App && it.pkg == t.pkg }
            if (i < 0 || i == at) continue
            val slots = f.slots.toMutableList()
            slots[i] = f.slots[at]
            slots[at] = f.slots[i]
            out.slots[at] = Slot.Folder(f.name, slots, glyph = f.glyph)
        }
        return out
    }

    /** Every key and where it sits. */
    fun places(root: Slot.Folder): Map<String, List<Int>> {
        val out = LinkedHashMap<String, List<Int>>()
        fun walk(f: Slot.Folder, base: List<Int>) {
            f.slots.forEachIndexed { i, s ->
                val k = keyOf(s)
                if (k != null) out.putIfAbsent(k, base + i)
                else if (s is Slot.Folder) walk(s, base + i)
            }
        }
        walk(root, emptyList())
        return out
    }

    /** True at [path] inside a list its app fills: nothing there is yours to move or fill. */
    fun insideLive(root: Slot.Folder, path: List<Int>): Boolean =
        path.indices.any { root.at(path.take(it + 1))?.live != null }
}
