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
    const val PANEL = "panel"
    private const val ACT = "act:"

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
        return root
    }

    /** What picking [key] tells Now; null when it isn't an answer, or there's no planned step. */
    fun answer(key: String, ring: Doing.Ring?): Doing.Answer? = when {
        key == NOTHING -> Doing.Answer(Doing.Pick.NOTHING)
        key == NOTE -> Doing.Answer(Doing.Pick.NOTE)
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
