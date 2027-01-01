package com.virtualscreen.glasses

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Finds magnetic north from the glasses' magnetometer. The glasses' own magnets add a constant error that turns with
 * the head, while the Earth's field stays fixed in the room, so looking around lets the two be told apart.
 */
class Compass {
    private var n = 0.0
    private var field = Vec(0.0, 0.0, 0.0)          // sum of readings turned into room directions
    private var reading = Vec(0.0, 0.0, 0.0)        // sum of readings as measured
    private val axes = Array(3) { Vec(0.0, 0.0, 0.0) } // sums of the head's axes in the room

    /** Returns the room direction of magnetic north in radians clockwise, or null if the reading is unusable. */
    fun update(head: Quat, magnet: Vec): Double? {
        n = n * KEEP + 1
        field = field * KEEP + head.rotate(magnet)
        reading = reading * KEEP + magnet
        for (i in 0..2) axes[i] = axes[i] * KEEP + head.rotate(UNIT[i])
        // Least squares for the constant error, pulled gently towards the value measured from a recording.
        fun entry(i: Int, j: Int) = (if (i == j) n + PRIOR_WEIGHT else 0.0) - axes[i].dot(axes[j]) / n
        val target = reading + PRIOR_ERROR * PRIOR_WEIGHT -
            Vec(axes[0].dot(field), axes[1].dot(field), axes[2].dot(field)) * (1 / n)
        val rows = (0..2).map { Vec(entry(it, 0), entry(it, 1), entry(it, 2)) } // symmetric, so also the columns
        val det = rows[0].dot(rows[1].cross(rows[2]))
        val error = Vec(
            target.dot(rows[1].cross(rows[2])), rows[0].dot(target.cross(rows[2])), rows[0].dot(rows[1].cross(target)),
        ) * (1 / det)
        val earth = (field - axes[0] * error.x - axes[1] * error.y - axes[2] * error.z) * (1 / n)
        return if (hypot(earth.x, earth.z) < 5) null else atan2(earth.x, earth.z)
    }

    companion object {
        private const val MAGNET_TYPE = 4
        private const val KEEP = 0.9992 // at 20 readings a second, older readings fade over about a minute
        private const val PRIOR_WEIGHT = 100.0
        private val PRIOR_ERROR = Vec(25.9, 4.7, -10.5) // microtesla
        private val UNIT = listOf(Vec(1.0, 0.0, 0.0), Vec(0.0, 1.0, 0.0), Vec(0.0, 0.0, 1.0))

        /** Reads a magnetometer record in the same axes as [MotionSample]; null for other records. */
        fun parse(record: ByteArray): Vec? {
            if (record[30].toInt() != MAGNET_TYPE) return null
            val b = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN)
            return Vec(b.getFloat(62).toDouble(), -b.getFloat(66).toDouble(), -b.getFloat(58).toDouble())
        }
    }
}

/** Where the head faces, in degrees clockwise from [north]: 0 is north and 90 is east. */
fun heading(head: Quat, north: Double): Float {
    val f = head.rotate(Vec(0.0, 0.0, 1.0))
    return wrapDegrees(((atan2(f.x, f.z) - north) * 180 / PI).toFloat())
}

fun wrapDegrees(d: Float) = ((d % 360) + 360) % 360
