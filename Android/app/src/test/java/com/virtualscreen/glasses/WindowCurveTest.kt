package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

class WindowCurveTest {
    private val focal = focalLength(1920, 1200)

    @Test fun flatAtZeroAndMiddleStays() {
        assertEquals(0.4 to -0.2, WindowCurve(0).flatten(0.4, -0.2))
        assertEquals(0 to 0, WindowCurve(0).margins(1920, 1200, focal))
        assertEquals(0.0 to 0.2, WindowCurve(100).flatten(0.0, 0.2))
    }

    /** At 50 the window is part of a circle around the user, so lengths along it are angles. */
    @Test fun middleSettingIsEquallyFarEverywhere() {
        val (x, y) = WindowCurve(50).flatten(0.4, 0.2)
        assertEquals(0.4, atan(x), 1e-9)
        assertEquals(0.2, y / hypot(1.0, x), 1e-9)
    }

    /** The same steps as in the shader. */
    @Test fun shaderFormulaUndoesFlatten() {
        for (percent in listOf(1, 20, 50, 80, 100)) for (x in listOf(-0.41, -0.1, 0.0, 0.3)) {
            val c = WindowCurve(percent)
            val (u, v) = c.flatten(x, 0.25)
            val a = atan(u) + asin(u * (c.bend - 1) / sqrt(1 + u * u))
            assertEquals(x, a / c.bend, 1e-9)
            assertEquals(0.25, v * (1 - (1 - cos(a)) / c.bend), 1e-9)
        }
    }

    @Test fun marginsHoldTheWholeWindow() {
        for (percent in 1..100) {
            val c = WindowCurve(percent)
            val (sides, ends) = c.margins(1920, 1200, focal)
            for (i in 0..20) {
                val (x, y) = c.flatten(960 / focal * i / 20, 600 / focal)
                assertTrue(x * focal <= 960 + sides && y * focal <= 600 + ends)
            }
            assertTrue("$percent: $sides, $ends", sides in 1..80 && ends in 1..130)
        }
    }

    /** Side windows are 48 degrees apart. */
    @Test fun neighboursDoNotOverlap() {
        for (percent in 0..100) assertTrue(Math.toDegrees(atan(WindowCurve(percent).flatten(960 / focal, 0.0).first)) < 24)
    }

    @Test fun curveIsSavedAndOldWindowsGetOne() {
        val saved = saveWindows(listOf(WindowState("https://a.pl", 0, curve = 80)))
        assertEquals(80, loadWindows(saved).single().curve)
        assertEquals(50, loadWindows(saved.replace("\"curve\":80", "\"x\":1")).single().curve)
        assertEquals(100, loadWindows(saved.replace("80", "500")).single().curve)
    }
}
