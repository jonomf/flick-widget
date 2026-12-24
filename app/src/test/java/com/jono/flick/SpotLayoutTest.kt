package com.jono.flick

import org.junit.Assert.assertEquals
import org.junit.Test

class SpotLayoutTest {
    @Test fun oneSpotStaysWhereItWasPut() {
        assertEquals(listOf(100 to 200), SpotLayout.place(100, 200, 1, 50, 80, 1000, 2000))
    }

    @Test fun twoSpotsAreOneAboveTheOther() {
        assertEquals(listOf(100 to 200, 100 to 330), SpotLayout.place(100, 200, 2, 50, 80, 1000, 2000))
    }

    @Test fun atAnEdgeTheyMoveTogether() {
        assertEquals(listOf(950 to 1820, 950 to 1950), SpotLayout.place(5000, 1990, 2, 50, 80, 1000, 2000))
    }

    @Test fun onAShortScreenTheGapShrinksAndBothFit() {
        assertEquals(listOf(0 to 0, 0 to 70), SpotLayout.place(-5, 60, 2, 50, 400, 1000, 120))
    }
}
