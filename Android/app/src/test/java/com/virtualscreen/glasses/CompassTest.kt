package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class CompassTest {
    private fun apart(a: Float, b: Float) = abs(wrapDegrees(a - b + 180) - 180)

    @Test fun findsNorthDespiteDifferentMagnetsOnceTheUserLooksAround() {
        val earth = Vec(0.0, 45.0, 18.0) // north is straight ahead in the room, and the field points down into it
        val error = Vec(10.0, 15.0, 5.0) // far from the built-in starting value
        val c = Compass()
        var north: Double? = null
        for (i in 0 until 1200) {
            val head = direction((60 * kotlin.math.sin(i / 40.0)).toInt(), (30 * kotlin.math.sin(i / 23.0)).toInt())
            north = c.update(head, head.inverse().rotate(earth) + error)
        }
        assertTrue(apart(heading(direction(90, 0), north!!), 90f) < 8) // turned right from north is east
        assertTrue(apart(heading(direction(-90, 0), north), 270f) < 8)
    }

    /** In the real recording, north should stay in one place however the head moves. */
    @Test fun realRecordingKeepsNorthSteady() {
        val bin = File("../recordings").listFiles { f -> f.extension == "bin" }?.maxByOrNull { it.name }
        assumeTrue(bin != null)
        val tracker = HeadTracker()
        val compass = Compass()
        var head: Quat? = null
        var readings = 0
        val norths = mutableListOf<Float>()
        val data = bin!!.readBytes()
        RecordSplitter { r ->
            MotionSample.parse(r)?.let { head = tracker.update(it).orientation }
            Compass.parse(r)?.let { m ->
                if (readings++ % 20 == 0) head?.let { h -> compass.update(h, m)?.let { norths += Math.toDegrees(it).toFloat() } }
            }
        }.feed(data, data.size)
        println("NORTH start=${norths.first()} min=${norths.min()} max=${norths.max()} end=${norths.last()} n=${norths.size}")
        assertTrue(norths.size > 1400)
        assertTrue(norths.all { apart(it, norths.last()) < 15 })
    }

    @Test fun mapDistances() {
        val (east, south) = metresBetween(Place(52.0, 21.0), Place(52.001, 21.001))
        assertEquals(68.5, east, 1.0)
        assertEquals(-111.3, south, 1.0)
        assertEquals(0.73, metresPerMapPixel(52.2, 17), 0.01)
        assertTrue(mapUrl(Place(52.5, -1.25)).contains("ll=52.500000,-1.250000&z=17"))
    }
}
