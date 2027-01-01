package com.virtualscreen.glasses

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class Vec(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec) = Vec(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec) = Vec(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Vec(x * k, y * k, z * k)
    fun cross(o: Vec) = Vec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun dot(o: Vec) = x * o.x + y * o.y + z * o.z
    val length get() = sqrt(dot(this))
}

data class Quat(val w: Double, val x: Double, val y: Double, val z: Double) {
    operator fun times(o: Quat) = Quat(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
    )
    fun inverse() = Quat(w, -x, -y, -z)
    fun normalized(): Quat {
        val n = sqrt(w * w + x * x + y * y + z * z)
        return Quat(w / n, x / n, y / n, z / n)
    }
    fun rotate(v: Vec): Vec {
        val u = Vec(x, y, z)
        val t = u.cross(v) * 2.0
        return v + t * w + u.cross(t)
    }

    companion object {
        val IDENTITY = Quat(1.0, 0.0, 0.0, 0.0)
        fun about(x: Double, y: Double, z: Double, angle: Double) =
            sin(angle / 2).let { Quat(cos(angle / 2), x * it, y * it, z * it) }
        /** A small rotation, given as an axis scaled by its angle in radians. */
        fun small(r: Vec) = Quat(1.0, r.x / 2, r.y / 2, r.z / 2).normalized()
        fun between(a: Vec, b: Vec): Quat {
            val c = a.cross(b)
            return Quat(1 + a.dot(b), c.x, c.y, c.z).normalized()
        }
    }
}

/**
 * One motion sample. Axes, confirmed from a guided recording: x right, y down, z forward.
 * Rotation is in rad/s and acceleration in m/s².
 */
class MotionSample(val nanos: Long, val gyro: Vec, val accel: Vec) {
    companion object {
        private const val MOTION_TYPE = 11

        /** Returns null for the other record type (magnetometer). */
        fun parse(record: ByteArray): MotionSample? {
            if (record[30].toInt() != MOTION_TYPE) return null
            val b = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN)
            fun vec(at: Int) = Vec(b.getFloat(at).toDouble(), b.getFloat(at + 4).toDouble(), b.getFloat(at + 8).toDouble())
            return MotionSample(b.getLong(14), vec(34), vec(46))
        }
    }
}

/** Where the head points (glasses to world) and how fast it is turning. */
class Pose(val orientation: Quat, val rate: Vec) {
    /** Looks slightly ahead to hide the delay before a frame is visible. */
    fun predict(seconds: Double) = orientation * Quat.small(rate * seconds)
}

/** Combines rotation speed with gravity. Gravity stops tilt from drifting; left/right can still drift slowly. */
class HeadTracker {
    private var q: Quat? = null
    private var lastNanos = 0L
    private var bias = Vec(0.0, 0.0, 0.0)
    private var sum = Vec(0.0, 0.0, 0.0)
    private var sumSquares = 0.0
    private var count = 0

    fun update(s: MotionSample): Pose {
        val up = s.accel * (1 / maxOf(s.accel.length, 1e-6))
        val previous = q ?: Quat.between(up, WORLD_UP).also { q = it; lastNanos = s.nanos }
        val dt = ((s.nanos - lastNanos) * 1e-9).coerceIn(0.0, 0.05)
        lastNanos = s.nanos
        learnBias(s.gyro)
        val rate = s.gyro - bias
        val expectedUp = previous.inverse().rotate(WORLD_UP)
        // Only trust gravity while the head is not accelerating.
        val gain = if (abs(s.accel.length - GRAVITY) < 1.0) 0.5 else 0.0
        val next = (previous * Quat.small((rate + up.cross(expectedUp) * gain) * dt)).normalized()
        q = next
        return Pose(next, rate)
    }

    /** While the head is still, whatever the sensor reports is its own error. */
    private fun learnBias(gyro: Vec) {
        sum += gyro
        sumSquares += gyro.dot(gyro)
        if (++count < 500) return
        val mean = sum * (1.0 / count)
        val variance = sumSquares / count - mean.dot(mean)
        if (variance < 0.0012 && mean.length < 0.03) bias += (mean - bias) * 0.2
        sum = Vec(0.0, 0.0, 0.0); sumSquares = 0.0; count = 0
    }

    private companion object {
        val WORLD_UP = Vec(0.0, -1.0, 0.0)
        const val GRAVITY = 9.75
    }
}

const val DIAGONAL_FOV_DEGREES = 52.0
private const val DEGREE = PI / 180

/** The distance, in pixels, at which the display would fill the same part of the view. */
fun focalLength(displayW: Int, displayH: Int) =
    hypot(displayW.toDouble(), displayH.toDouble()) / 2 / tan(DIAGONAL_FOV_DEGREES / 2 * DEGREE)

/** A direction relative to straight ahead, in degrees; right and up are positive. */
fun direction(yaw: Int, pitch: Int) = Quat.about(0.0, 1.0, 0.0, yaw * DEGREE) * Quat.about(1.0, 0.0, 0.0, pitch * DEGREE)

/** Where the head points relative to [anchor], as yaw and pitch in degrees. */
fun lookDirection(head: Quat, anchor: Quat): Pair<Int, Int> {
    val f = (anchor.inverse() * head).rotate(Vec(0.0, 0.0, 1.0))
    return (atan2(f.x, f.z) / DEGREE).roundToInt() to (asin((-f.y).coerceIn(-1.0, 1.0)) / DEGREE).roundToInt()
}

/**
 * The 3x3 matrix (row by row, for android.graphics.Matrix) that draws a window as if it hung in the room, facing the
 * user at the given direction. Null means it is beside or behind the head and must not be drawn.
 */
fun windowProjection(head: Quat, anchor: Quat, yaw: Int, pitch: Int, w: Int, h: Int, displayW: Int, displayH: Int): FloatArray? {
    val focal = focalLength(displayW, displayH)
    val r = head.inverse() * anchor * direction(yaw, pitch)
    // The window's axes and its top left corner, seen from the head. One unit is the distance to the window.
    val right = r.rotate(Vec(1 / focal, 0.0, 0.0))
    val down = r.rotate(Vec(0.0, 1 / focal, 0.0))
    val corner = r.rotate(Vec(0.0, 0.0, 1.0)) - right * (w / 2.0) - down * (h / 2.0)
    val depths = listOf(0 to 0, w to 0, 0 to h, w to h).map { (x, y) -> corner.z + right.z * x + down.z * y }
    if (depths.min() < 0.1) return null
    val cx = displayW / 2.0
    val cy = displayH / 2.0
    fun rowX(v: Vec) = (focal * v.x + cx * v.z).toFloat()
    fun rowY(v: Vec) = (focal * v.y + cy * v.z).toFloat()
    return floatArrayOf(
        rowX(right), rowX(down), rowX(corner),
        rowY(right), rowY(down), rowY(corner),
        right.z.toFloat(), down.z.toFloat(), corner.z.toFloat(),
    )
}
