package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.tan

class CurveTest {
    @Test fun cornersStayAndMiddleMovesAway() {
        val c = Curve(100)
        assertEquals(1.0, c.bend(1.0, 1.0).first, 1e-9)
        assertEquals(1.0, c.bend(1.0, 1.0).second, 1e-9)
        assertEquals(cos(c.edge), c.bend(0.0, 1.0).second, 1e-9)
        assertEquals(0.5 to -0.9, Curve(0).bend(0.5, -0.9))
    }

    /** The same steps as in the shader. */
    @Test fun shaderFormulaUndoesBend() {
        val c = Curve(60)
        for (x in listOf(-0.9, -0.2, 0.4, 1.0)) {
            val (u, v) = c.bend(x, 0.7)
            val a = atan(u * tan(c.edge))
            assertEquals(x, a / c.edge, 1e-9)
            assertEquals(0.7, v * cos(a) / cos(c.edge), 1e-9)
        }
    }

    @Test fun boundsHoldBentBox() {
        val b = Curve(100).bounds(700f, 0f, 1220f, 100f, 1920, 1200)
        assertTrue(b[1] > 0 && b[3] > 200 && b[0] > 700 && b[2] < 1220)
        val flat = Curve(0).bounds(700f, 10f, 1220f, 100f, 1920, 1200)
        assertEquals(700f, flat[0], 0.01f)
        assertEquals(100f, flat[3], 0.01f)
    }
}
