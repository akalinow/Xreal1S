package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class HeadTrackingTest {
    private val still = Vec(0.0, -9.75, 0.0)

    /** How far a full-size window moved: pixels right/down, and degrees clockwise. */
    private data class Shift(val x: Float, val y: Float, val degrees: Float)

    private fun map(m: FloatArray, x: Float, y: Float): Pair<Float, Float> {
        val d = m[6] * x + m[7] * y + m[8]
        return (m[0] * x + m[1] * y + m[2]) / d to (m[3] * x + m[4] * y + m[5]) / d
    }

    private fun shift(head: Quat, anchor: Quat): Shift? {
        // A tiny window, so that even large turns keep all of it in front.
        val m = windowProjection(head, anchor, 0, 0, 2, 2, 1920, 1200) ?: return null
        val (x, y) = map(m, 1f, 1f)
        val (rx, ry) = map(m, 2f, 1f)
        return Shift(x - 960, y - 600, Math.toDegrees(kotlin.math.atan2(ry - y, rx - x).toDouble()).toFloat())
    }

    @Test fun windowStraightAheadFillsViewExactly() {
        val m = windowProjection(Quat.IDENTITY, Quat.IDENTITY, 0, 0, 1920, 1200, 1920, 1200)!!
        for ((x, y) in listOf(0f to 0f, 1920f to 1200f, 300f to 900f)) {
            assertEquals(x, map(m, x, y).first, 0.01f)
            assertEquals(y, map(m, x, y).second, 0.01f)
        }
    }

    @Test fun sideWindowIsCentredWhenFacedAndEdgesStayApart() {
        val head = direction(48, 10)
        val (x, y) = map(windowProjection(head, Quat.IDENTITY, 48, 10, 1920, 1200, 1920, 1200)!!, 960f, 600f)
        assertEquals(960f, x, 0.1f)
        assertEquals(600f, y, 0.1f)
        // Looking between two windows, the left one ends before the right one starts.
        val between = direction(24, 0)
        val left = map(windowProjection(between, Quat.IDENTITY, 0, 0, 1920, 1200, 1920, 1200)!!, 1920f, 600f).first
        val right = map(windowProjection(between, Quat.IDENTITY, 48, 0, 1920, 1200, 1920, 1200)!!, 0f, 600f).first
        assertTrue("$left $right", left < 960 && right > 960 && right - left < 200)
    }

    @Test fun lookDirectionMatchesPlacement() {
        assertEquals(30 to -20, lookDirection(direction(30, -20), Quat.IDENTITY))
    }

    /** Holds still, then turns at [rate] rad/s for one second, and returns where the picture goes. */
    private fun turn(rate: Vec): Shift? {
        val t = HeadTracker()
        var pose = t.update(MotionSample(0, Vec(0.0, 0.0, 0.0), still))
        val anchor = pose.orientation
        for (ms in 1..1000) {
            // Gravity as the glasses would feel it in this orientation.
            val up = pose.orientation.inverse().rotate(Vec(0.0, -1.0, 0.0))
            pose = t.update(MotionSample(ms * 1_000_000L, rate, up * 9.75))
        }
        return shift(pose.orientation, anchor)
    }

    @Test fun turningRightMovesPictureLeft() {
        val s = turn(Vec(0.0, 0.2, 0.0))!!
        assertEquals(-470f, s.x, 10f) // focal length 2321 px * tan(0.2 rad)
        assertEquals(0f, s.y, 1f)
    }

    @Test fun lookingUpMovesPictureDown() {
        val s = turn(Vec(0.2, 0.0, 0.0))!!
        assertEquals(470f, s.y, 10f)
        assertEquals(0f, s.x, 1f)
    }

    @Test fun tiltingRightTurnsPictureAnticlockwise() = assertEquals(-11.5f, turn(Vec(0.0, 0.0, 0.2))!!.degrees, 0.3f)

    @Test fun pictureBehindIsHidden() = assertNull(turn(Vec(0.0, 2.5, 0.0)))

    /** Replays the real guided recording, if this PC has one. */
    @Test fun realRecordingMovesAsInstructed() {
        val csv = File("../recordings").listFiles { f -> f.extension == "csv" }?.maxByOrNull { it.name }
        assumeTrue(csv != null)
        val steps = csv!!.readLines().drop(1).map { it.split(",") }
        val data = File(csv.path.removeSuffix("csv") + "bin").readBytes()
        val tracker = HeadTracker()
        val poses = ArrayList<Pair<Int, Quat>>()
        var at = 0
        RecordSplitter { r ->
            MotionSample.parse(r)?.let { poses += at to tracker.update(it).orientation }
            at += RecordSplitter.SIZE
        }.feed(data, data.size)
        val peaks = steps.associate { (name, from, to) ->
            val part = poses.filter { it.first >= from.toInt() && it.first < to.toInt() }
            val shifts = part.map { shift(it.second, part[0].second)!! }
            val p = Shift(
                shifts.maxByOrNull { abs(it.x) }!!.x,
                shifts.maxByOrNull { abs(it.y) }!!.y,
                shifts.maxByOrNull { abs(it.degrees) }!!.degrees,
            )
            println("REPLAY $name peak=$p end=${shifts.last()}")
            name to p
        }
        assertTrue(peaks.getValue("turn_left").x > 800)
        assertTrue(peaks.getValue("turn_right").x < -800)
        assertTrue(peaks.getValue("look_up").y > 800)
        assertTrue(peaks.getValue("look_down").y < -800)
        assertTrue(peaks.getValue("tilt_left").degrees > 20)
        assertTrue(peaks.getValue("tilt_right").degrees < -20)
        assertTrue(abs(peaks.getValue("still_end").x) < 60)
    }
}
