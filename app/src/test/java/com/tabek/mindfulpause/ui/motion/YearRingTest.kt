package com.tabek.mindfulpause.ui.motion

import com.tabek.mindfulpause.ui.screens.topApps
import org.junit.Assert.*
import org.junit.Test

class YearRingTest {
    @Test fun aYearHasThreeHundredSixtyFivePoints() {
        val dots = YearDots(3)
        assertEquals(365, dots.all.size)
        for (n in listOf(0, 1, 7, 12, 40)) assertEquals(n, dots.around(n).toSet().size)
        for (n in listOf(0, 21, 365, 900)) assertEquals(minOf(n, 365), dots.bottom(n).toSet().size)
    }

    @Test fun theNumberEndsAtTheRealLossAndNeverGoesBack() {
        for (n in listOf(0, 1, 7, 12, 13, 90, 365)) {
            val t = LossTiming(n, 12, hold = 600f, maxStep = 220f, flight = 1200f, span = 2400f)
            var last = 0
            for (ms in 0..t.end.toInt() + 16 step 16) {
                val now = t.shown(t.arrived(ms.toFloat()))
                assertTrue(now >= last)
                last = now
            }
            assertEquals(n, last)
            assertEquals(n, t.shown(t.departed(t.end)))
            // A long history must not keep the question waiting.
            assertTrue(t.end <= 4200f)
            for (i in 0 until t.embers) {
                assertEquals(0f, t.progress(i, 0f), 0f)
                assertEquals(1f, t.progress(i, t.end), 0f)
            }
        }
        assertEquals(0, LossTiming(7, 12, 600f, 220f, 1200f, 2400f).arrived(1700f))
    }

    @Test fun arrowsLightUpTowardsThePortalAndRest() {
        assertTrue(chevronPeak(0) < chevronPeak(8))
        for (i in 0..8) for (w in 0..100) assertTrue(com.tabek.mindfulpause.overlay.chevronLight(w / 100f, i) in 0f..1f)
    }

    private fun chevronPeak(i: Int) = (0..999).maxBy { com.tabek.mindfulpause.overlay.chevronLight(it / 1000f, i) }

    @Test fun smallAppsShareOneRowOnlyWhenThereAreMany() {
        assertEquals(5, topApps(List(5) { it }).size)
        assertEquals(4, topApps(List(6) { it }).size)
    }
}
