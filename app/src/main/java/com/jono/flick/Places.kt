package com.jono.flick

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** Where you are, as an icon: worked out from the place's name. Pure, unit-tested. */
object Places {
    enum class Kind { HOME, HOUSE, WORK, CAFE, FOOD, SHOP, GYM, PARK, CARE, CAR, PLANE, BOOK, BED, PIN }

    /** Checked in this order, whole words only: "Coffee shop" is a café. */
    private val WORDS = listOf(
        Kind.CAFE to "cafe café coffee coffeehouse espresso tea teahouse bakery",
        Kind.CARE to "hospital clinic doctor doctors dr dentist pharmacy medical therapy therapist rehab urgent",
        Kind.GYM to "gym fitness climbing yoga pool studio",
        Kind.PLANE to "airport plane flight airplane",
        Kind.CAR to "car driving drive bus train station subway road transit uber lyft",
        Kind.BED to "hotel motel hostel airbnb inn cabin",
        Kind.BOOK to "library school university college campus class",
        Kind.FOOD to "restaurant diner bar pub brewery pizza food kitchen taqueria grill",
        Kind.SHOP to "store shop market supermarket grocery groceries mall costco target walmart safeway",
        Kind.PARK to "park beach trail garden woods forest lake outside outdoors hike yard mountain",
        Kind.WORK to "work office desk coworking cowork",
    ).flatMap { (k, w) -> w.split(' ').map { it to k } }

    private val HOUSES = setOf("house", "home", "place", "apartment", "apt", "flat", "condo")

    private fun words(name: String) =
        name.lowercase().replace('’', '\'').split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() }

    fun kind(name: String): Kind {
        val w = words(name)
        if (w.isEmpty()) return Kind.PIN
        if (w.last() in HOUSES && owner(name) != null) return Kind.HOUSE
        if ("home" in w) return Kind.HOME
        WORDS.firstOrNull { (word, _) -> word in w }?.let { return it.second }
        return if (w.any { it in HOUSES && it != "place" }) Kind.HOUSE else Kind.PIN
    }

    /** Whose house: "Ana's" of "Ana's House". Null when it doesn't say. */
    fun owner(name: String): String? {
        val parts = name.trim().split(Regex("\\s+"))
        val i = parts.indexOfFirst { it.replace('’', '\'').lowercase().let { p -> p.endsWith("'s") || p.endsWith("s'") } }
        return if (i < 0) null else parts.take(i + 1).joinToString(" ")
    }

    /** What the pill says next to its icon: a house already looks like one, so only whose it is. */
    fun short(name: String): String = if (kind(name) == Kind.HOUSE) owner(name) ?: name else name

    /** The letter on the icon, to tell one house (or an unknown kind of place) from another. */
    fun letter(name: String): String? = when (kind(name)) {
        Kind.HOUSE, Kind.PIN -> name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase()
        else -> null
    }
}

/** Draws the place icons: plain shapes on a 24 by 24 grid. */
class PlaceArt {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    /** Centred at ([x], [y]), [size] big. [behind]: the colour it stands on, for what's cut out of it. */
    fun draw(c: Canvas, name: String, x: Float, y: Float, size: Float, color: Int, behind: Int) {
        c.save()
        c.translate(x - size / 2, y - size / 2)
        c.scale(size / 24, size / 24)
        fun solid(col: Int = color) = ink.apply { this.color = col; style = Paint.Style.FILL }
        fun line(w: Float, col: Int = color) = ink.apply { this.color = col; style = Paint.Style.STROKE; strokeWidth = w }
        fun shape(vararg p: Float) = Path().apply {
            moveTo(p[0], p[1])
            for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
            close()
        }
        fun box(l: Float, t: Float, r: Float, b: Float, round: Float, p: Paint) = c.drawRoundRect(l, t, r, b, round, round, p)
        fun letter(cx: Float, cy: Float, tall: Float) {
            val s = Places.letter(name) ?: return
            text.color = behind
            text.textSize = tall
            c.drawText(s, cx, cy - (text.ascent() + text.descent()) / 2, text)
        }
        when (Places.kind(name)) {
            Places.Kind.HOME, Places.Kind.HOUSE -> {
                c.drawPath(shape(12f, 2.5f, 22.5f, 11.8f, 20f, 11.8f, 20f, 21.5f, 4f, 21.5f, 4f, 11.8f, 1.5f, 11.8f), solid())
                if (Places.letter(name) == null) box(9.5f, 14f, 14.5f, 21.6f, 0.6f, solid(behind)) else letter(12f, 14.8f, 11f)
            }
            Places.Kind.WORK -> {
                box(8.5f, 3.8f, 15.5f, 10f, 1.5f, line(1.8f))
                box(2.5f, 7f, 21.5f, 20f, 2f, solid())
                c.drawLine(3f, 13f, 21f, 13f, line(1.4f, behind))
                box(10.5f, 11.6f, 13.5f, 14.8f, 0.6f, solid(behind))
            }
            Places.Kind.CAFE -> {
                box(3.5f, 9f, 16.5f, 19.5f, 3f, solid())
                box(13f, 11f, 20.5f, 16.5f, 2.6f, line(1.8f))
                c.drawLine(7.5f, 3f, 7.5f, 6.3f, line(1.7f))
                c.drawLine(12.3f, 3f, 12.3f, 6.3f, line(1.7f))
            }
            Places.Kind.FOOD -> {
                line(1.7f)
                for (k in 0..2) c.drawLine(5f + 2.4f * k, 3f, 5f + 2.4f * k, 8.5f, ink)
                c.drawLine(5f, 8.5f, 9.8f, 8.5f, ink)
                c.drawLine(7.4f, 8.5f, 7.4f, 21f, line(2.2f))
                c.drawPath(shape(17.5f, 2.5f, 17.5f, 14f, 13.8f, 14f, 13.8f, 8f), solid())
                c.drawLine(16.7f, 13f, 16.7f, 21f, line(2.2f))
            }
            Places.Kind.SHOP -> {
                box(8f, 3f, 16f, 13f, 4f, line(1.8f))
                c.drawPath(shape(4.5f, 8f, 19.5f, 8f, 21f, 21.5f, 3f, 21.5f), solid())
            }
            Places.Kind.GYM -> {
                c.drawLine(6f, 12f, 18f, 12f, line(2.4f))
                box(4.5f, 5.5f, 8f, 18.5f, 1.2f, solid())
                box(16f, 5.5f, 19.5f, 18.5f, 1.2f, solid())
                box(1.5f, 8.5f, 3.7f, 15.5f, 1f, solid())
                box(20.3f, 8.5f, 22.5f, 15.5f, 1f, solid())
            }
            Places.Kind.PARK -> {
                c.drawPath(shape(12f, 2f, 18f, 10f, 6f, 10f), solid())
                c.drawPath(shape(12f, 6.5f, 20f, 17.5f, 4f, 17.5f), solid())
                c.drawLine(12f, 17f, 12f, 21.5f, line(2.6f))
            }
            Places.Kind.CARE -> {
                box(9f, 3f, 15f, 21f, 1.2f, solid())
                box(3f, 9f, 21f, 15f, 1.2f, solid())
            }
            Places.Kind.CAR -> {
                c.drawPath(shape(6.5f, 5f, 17.5f, 5f, 20f, 11f, 4f, 11f), solid())
                box(2.5f, 10f, 21.5f, 17.5f, 2f, solid())
                box(4f, 16f, 7.5f, 20.5f, 1f, solid())
                box(16.5f, 16f, 20f, 20.5f, 1f, solid())
                c.drawPath(shape(7.8f, 6.8f, 16.2f, 6.8f, 17.6f, 10.4f, 6.4f, 10.4f), solid(behind))
                c.drawCircle(6.3f, 13.8f, 1.2f, solid(behind))
                c.drawCircle(17.7f, 13.8f, 1.2f, solid(behind))
            }
            Places.Kind.PLANE -> {
                c.rotate(45f, 12f, 12f)
                box(10.4f, 1.5f, 13.6f, 22f, 1.6f, solid())
                c.drawPath(shape(12f, 7.5f, 22f, 14f, 22f, 16.2f, 12f, 13.5f, 2f, 16.2f, 2f, 14f), solid())
                c.drawPath(shape(12f, 17.5f, 16f, 20.5f, 16f, 22f, 12f, 21f, 8f, 22f, 8f, 20.5f), solid())
            }
            Places.Kind.BOOK -> {
                c.drawPath(shape(2f, 5f, 11.3f, 6.8f, 11.3f, 20f, 2f, 18.2f), solid())
                c.drawPath(shape(22f, 5f, 12.7f, 6.8f, 12.7f, 20f, 22f, 18.2f), solid())
            }
            Places.Kind.BED -> {
                c.drawLine(2.8f, 5f, 2.8f, 20f, line(2.2f))
                box(2.5f, 12f, 22f, 17f, 1.2f, solid())
                c.drawLine(21.2f, 15f, 21.2f, 20f, line(2.2f))
                box(5f, 8f, 10.5f, 11.3f, 1.4f, solid())
            }
            Places.Kind.PIN -> {
                c.drawPath(shape(5.2f, 13.5f, 18.8f, 13.5f, 12f, 23f), solid())
                c.drawCircle(12f, 9.3f, 8f, solid())
                if (Places.letter(name) == null) c.drawCircle(12f, 9.3f, 3f, solid(behind)) else letter(12f, 9.3f, 11f)
            }
        }
        c.restore()
    }
}
