package com.virtualscreen.glasses

import com.virtualscreen.glasses.HeadGesture.DOUBLE_NOD
import com.virtualscreen.glasses.HeadGesture.FLICK_LEFT
import com.virtualscreen.glasses.HeadGesture.FLICK_RIGHT
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class HeadGesturesTest {
    /** Finds gestures in smooth movements, each given as degrees (right or up is positive) and milliseconds. */
    private fun find(vararg moves: Pair<Double, Int>, nod: Boolean = false): List<HeadGesture> {
        val g = HeadGestures()
        var nanos = 0L
        val found = mutableListOf<HeadGesture>()
        for ((degrees, millis) in listOf(0.0 to 500) + moves + listOf(0.0 to 800)) for (ms in 0 until millis) {
            nanos += 1_000_000
            val speed = degrees * PI / 180 * PI / 2 / (millis / 1000.0) * sin(PI * ms / millis)
            val rate = if (nod) Vec(speed, 0.2 * speed, 0.0) else Vec(0.1 * speed, speed, 0.0)
            g.update(nanos, rate, rate)?.let { found += it }
        }
        return found
    }

    private fun nods(vararg moves: Pair<Double, Int>) = find(*moves, nod = true)

    @Test fun flicks() {
        assertEquals(listOf(FLICK_LEFT), find(-15.0 to 150, 15.0 to 200))
        assertEquals(listOf(FLICK_LEFT), find(-25.0 to 200, 0.0 to 100, 25.0 to 300))
        assertEquals(listOf(FLICK_LEFT), find(-25.0 to 200, 30.0 to 250)) // a little too far back
        assertEquals(listOf(FLICK_RIGHT), find(25.0 to 200, -25.0 to 250))
        assertEquals(listOf(FLICK_RIGHT), find(45.0 to 300, -40.0 to 400))
        assertEquals(listOf(FLICK_LEFT, FLICK_RIGHT), find(-25.0 to 200, 25.0 to 250, 0.0 to 400, 25.0 to 200, -25.0 to 250))
    }

    @Test fun doubleNod() {
        assertEquals(listOf(DOUBLE_NOD), nods(-15.0 to 200, 15.0 to 200, -15.0 to 200, 15.0 to 200))
        assertEquals(listOf(DOUBLE_NOD), nods(-25.0 to 300, 22.0 to 300, 0.0 to 200, -20.0 to 250, 23.0 to 300))
    }

    @Test fun otherMovesDoNotCount() {
        val none = emptyList<HeadGesture>()
        assertEquals("stay left", none, find(-40.0 to 250, 0.0 to 1500, 40.0 to 250))
        assertEquals("slow look", none, find(-40.0 to 900, 40.0 to 900))
        assertEquals("shake", none, find(-20.0 to 150, 40.0 to 250, -40.0 to 250, 40.0 to 250, -20.0 to 150))
        assertEquals("small twitch", none, find(-5.0 to 60, 5.0 to 60))
        assertEquals("one nod", none, nods(-20.0 to 250, 20.0 to 250))
        assertEquals("three nods", none, nods(-15.0 to 200, 15.0 to 200, -15.0 to 200, 15.0 to 200, -15.0 to 200, 15.0 to 200))
        assertEquals("slow nods", none, nods(-20.0 to 700, 20.0 to 700, -20.0 to 700, 20.0 to 700))
        assertEquals("look down twice", none, nods(-25.0 to 300, 0.0 to 2000, 25.0 to 300, 0.0 to 500, -25.0 to 300, 0.0 to 2000, 25.0 to 300))
    }

    /** The guided recording has turns, tilts and slow looks up and down, but no gesture. */
    @Test fun realRecordingHasNone() {
        val file = File("../recordings").listFiles { f -> f.extension == "bin" }?.maxByOrNull { it.name }
        assumeTrue(file != null)
        val tracker = HeadTracker()
        val g = HeadGestures()
        val found = mutableListOf<HeadGesture>()
        val data = file!!.readBytes()
        RecordSplitter { r ->
            MotionSample.parse(r)?.let { s ->
                val p = tracker.update(s)
                g.update(s.nanos, p.orientation.rotate(p.rate), p.rate)?.let { found += it }
            }
        }.feed(data, data.size)
        assertEquals(emptyList<HeadGesture>(), found)
    }
}
