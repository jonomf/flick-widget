package com.jono.flick

/**
 * The zones' rings and every folder under them as one numbered list, for the first-touch widget: its
 * document ([TouchDoc]) walks from folder to folder by number while the finger moves. Pure Kotlin.
 */
class TouchTree(val nodes: List<Node>) {
    /** One ring. [folder]: null when its zone was never heard from. */
    class Node(val zone: Zone, val path: List<Int>, val folder: Slot.Folder?) {
        /** Which node a turn after pointing at each slot goes into; 0 (a zone's own ring, so never one of these): none. */
        val into = IntArray(Slot.SLOTS)
    }

    /** What letting go does. [path]: slots from the zone's ring. */
    sealed class Pick {
        /** Show the ring at [path]. */
        class Ring(val path: List<Int>) : Pick()
        class Do(val slot: Slot, val path: List<Int>) : Pick()
        /** An empty spot. [live]: in a list its app fills, so nothing can be put there. */
        class Spot(val path: List<Int>, val live: Boolean) : Pick()
    }

    companion object {
        /** The document's lists hold at most 2000 items, nine to a node. A turn can't go into the folders past this. */
        const val MOST = 200
        /** Android 16 also has room for fewer than 1000 variables and words together. */
        const val MOST_16 = 40

        fun of(rings: List<Pair<Zone, Slot.Folder?>>, most: Int = MOST): TouchTree {
            val out = rings.map { (z, f) -> Node(z, emptyList(), f) }.toMutableList()
            var k = 0
            while (k < out.size) { // the shallow ones first, so those are the ones that fit
                val n = out[k++]
                n.folder?.slots?.forEachIndexed { i, s ->
                    if (s is Slot.Folder && s.answer == null && out.size < most) {
                        n.into[i] = out.size
                        out += Node(n.zone, n.path + i, s)
                    }
                }
            }
            return TouchTree(out)
        }

        /**
         * Lifting while pointing at [pick] in the folder at [path], as [Recognizer.up] has it: a folder is gone
         * through the same way, down to what's there; from a ring held [open] it's shown. Null when the folder isn't there (any more).
         */
        fun resolve(ring: Slot.Folder, path: List<Int>, pick: Int, open: Boolean = false): Pick? {
            val f = ring.at(path) ?: return null
            if (pick !in 0 until Slot.SLOTS) return Pick.Ring(path)
            var p = path + pick
            var s = f.slots[pick]
            while (s is Slot.Folder && s.answer == null) {
                if (open) return Pick.Ring(p)
                p = p + pick
                s = s.slots[pick]
            }
            if (s != null) return Pick.Do(s, p)
            return Pick.Spot(p, (0 until p.size).any { ring.at(p.take(it))?.live != null })
        }
    }
}
