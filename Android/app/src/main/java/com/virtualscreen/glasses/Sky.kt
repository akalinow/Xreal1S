package com.virtualscreen.glasses

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

private const val RAD = PI / 180

/** The direction of a place on the sky, as listed in star catalogues (for the year 2000). */
fun skyVec(rightAscension: Double, declination: Double) = Vec(
    cos(declination * RAD) * cos(rightAscension * RAD), cos(declination * RAD) * sin(rightAscension * RAD), sin(declination * RAD),
)

class Star(val at: Vec, val magnitude: Float, val name: String)
class Constellation(val at: Vec, val name: String)

/** Named bright stars, brightest first, and the constellations with the lines that sketch them. */
class SkyMap(lines: Sequence<String>, polish: Boolean) {
    val stars = mutableListOf<Star>()
    val constellations = mutableListOf<Constellation>()
    val sketches = mutableListOf<List<Vec>>()

    init {
        for (line in lines) {
            val f = line.split('\t')
            when (f[0]) {
                "S" -> stars += Star(skyVec(f[1].toDouble(), f[2].toDouble()), f[3].toFloat(), f[4])
                "C" -> constellations += Constellation(skyVec(f[1].toDouble(), f[2].toDouble()), f[if (polish) 4 else 3])
                "L" -> sketches += f.drop(1).chunked(2).map { (ra, dec) -> skyVec(ra.toDouble(), dec.toDouble()) }
            }
        }
    }
}

/** East, north and up at a place and time, as directions among the stars of the year 2000. */
class Horizon(millis: Long, place: Place) {
    val east: Vec
    val north: Vec
    val up: Vec
    val centuries: Double // since the year 2000

    init {
        val days = millis / 86_400_000.0 - 10_957.5 // since noon on 1 January 2000
        centuries = days / 36_525
        val sidereal = (280.46061837 + 360.98564736629 * days + place.longitude) * RAD
        val latitude = place.latitude * RAD
        fun then(v: Vec) = toYear2000(v, centuries)
        east = then(Vec(-sin(sidereal), cos(sidereal), 0.0))
        north = then(Vec(-sin(latitude) * cos(sidereal), -sin(latitude) * sin(sidereal), cos(latitude)))
        up = then(Vec(cos(latitude) * cos(sidereal), cos(latitude) * sin(sidereal), sin(latitude)))
    }

    /** Undoes the slow wobble of the Earth's axis, about a third of a degree since 2000. */
    private fun toYear2000(v: Vec, centuries: Double): Vec {
        val zeta = 0.6406161 * centuries * RAD
        val z = 0.6406161 * centuries * RAD
        val theta = 0.5567530 * centuries * RAD
        val a = Quat.about(0.0, 0.0, 1.0, -z).rotate(v)
        val b = Quat.about(0.0, 1.0, 0.0, theta).rotate(a)
        return Quat.about(0.0, 0.0, 1.0, -zeta).rotate(b)
    }
}

/** Lines that make the sky look like a dome: the horizon first, rings above it, and lines from it to overhead. */
fun domeLines(h: Horizon): List<List<Vec>> {
    fun at(azimuth: Int, height: Double) =
        (h.north * cos(azimuth * RAD) + h.east * sin(azimuth * RAD)) * cos(height * RAD) + h.up * sin(height * RAD)
    val rings = (0..75 step 15).map { height -> (0..360 step 5).map { at(it, height + 0.01) } }
    val meridians = (0 until 360 step 30).map { azimuth -> (0..90 step 5).map { at(azimuth, it + 0.01) } }
    return rings + meridians
}

/**
 * Puts directions among the stars on the display. [north] is where true north lies in the room, in radians clockwise
 * from the room's forward axis.
 */
class SkyView(head: Quat, north: Double, private val horizon: Horizon, private val width: Int, private val height: Int) {
    private val focal = hypot(width.toDouble(), height.toDouble()) / 2 / tan(DIAGONAL_FOV_DEGREES / 2 * RAD)
    private val right: Vec
    private val down: Vec
    private val forward: Vec

    init {
        // The room's axes among the stars: x is right, y down and z forward.
        val x = horizon.east * cos(north) + horizon.north * sin(north)
        val y = horizon.up * -1.0
        val z = horizon.north * cos(north) - horizon.east * sin(north)
        fun axis(v: Vec) = head.rotate(v).let { x * it.x + y * it.y + z * it.z }
        right = axis(Vec(1.0, 0.0, 0.0))
        down = axis(Vec(0.0, 1.0, 0.0))
        forward = axis(Vec(0.0, 0.0, 1.0))
    }

    /** Writes the pixel position to [to] at [index]; false if it is below the horizon or far outside the view. */
    fun project(v: Vec, to: FloatArray, index: Int = 0): Boolean {
        val depth = v.dot(forward)
        if (depth < 0.5 || v.dot(horizon.up) < 0) return false
        to[index] = (width / 2 + focal * v.dot(right) / depth).toFloat()
        to[index + 1] = (height / 2 + focal * v.dot(down) / depth).toFloat()
        return true
    }
}
