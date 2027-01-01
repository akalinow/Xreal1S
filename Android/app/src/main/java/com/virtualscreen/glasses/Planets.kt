package com.virtualscreen.glasses

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val RAD = PI / 180
private const val TILT = 23.43928 * RAD // of the Earth's axis, in the year 2000

/** Turns a direction measured along the Earth's orbit into one measured along its equator. */
private fun toEquator(x: Double, y: Double, z: Double) =
    Vec(x, y * cos(TILT) - z * sin(TILT), y * sin(TILT) + z * cos(TILT))

private fun unit(v: Vec) = v * (1 / sqrt(v.dot(v)))

/**
 * The path around the Sun, from the JPL table "Approximate Positions of the Planets" for the years 1800 to 2050:
 * size, eccentricity, inclination, mean longitude, longitude of perihelion and of the ascending node, followed by
 * the change of each in a century.
 */
private class Orbit(private vararg val table: Double) {
    /** The place relative to the Sun, in Earth distances, for centuries [t] since 2000. */
    fun at(t: Double): Vec {
        fun element(i: Int) = table[i] + table[i + 6] * t
        val size = element(0)
        val e = element(1)
        val tilt = element(2) * RAD
        val perihelion = element(4)
        val node = element(5) * RAD
        val mean = (element(3) - perihelion) % 360 * RAD
        var angle = mean + e * sin(mean)
        repeat(6) { angle -= (angle - e * sin(angle) - mean) / (1 - e * cos(angle)) }
        val x = size * (cos(angle) - e)
        val y = size * sqrt(1 - e * e) * sin(angle)
        val w = perihelion * RAD - node
        val along = x * cos(w) - y * sin(w)
        val across = x * sin(w) + y * cos(w)
        return toEquator(
            along * cos(node) - across * sin(node) * cos(tilt),
            along * sin(node) + across * cos(node) * cos(tilt),
            across * sin(tilt),
        )
    }
}

private val EARTH = Orbit(
    1.00000261, 0.01671123, -0.00001531, 100.46457166, 102.93768193, 0.0,
    0.00000562, -0.00004392, -0.01294668, 35999.37244981, 0.32327364, 0.0,
)

/** The planets that can be seen without a telescope. */
enum class Planet(val latin: String, val polish: String, private vararg val table: Double) {
    MERCURY("Mercury", "Merkury", 0.38709927, 0.20563593, 7.00497902, 252.25032350, 77.45779628, 48.33076593,
        0.00000037, 0.00001906, -0.00594749, 149472.67411175, 0.16047689, -0.12534081),
    VENUS("Venus", "Wenus", 0.72333566, 0.00677672, 3.39467605, 181.97909950, 131.60246718, 76.67984255,
        0.00000390, -0.00004107, -0.00078890, 58517.81538729, 0.00268329, -0.27769418),
    MARS("Mars", "Mars", 1.52371034, 0.09339410, 1.84969142, -4.55343205, -23.94362959, 49.55953891,
        0.00001847, 0.00007882, -0.00813131, 19140.30268499, 0.44441088, -0.29257343),
    JUPITER("Jupiter", "Jowisz", 5.20288700, 0.04838624, 1.30439695, 34.39644051, 14.72847983, 100.47390909,
        -0.00011607, -0.00013253, -0.00183714, 3034.74612775, 0.21252668, 0.20469106),
    SATURN("Saturn", "Saturn", 9.53667594, 0.05386179, 2.48599187, 49.95424423, 92.59887831, 113.66242448,
        -0.00125060, -0.00050991, 0.00193609, 1222.49362201, -0.41897216, -0.28867794);

    private val orbit = Orbit(*table)

    fun direction(horizon: Horizon) = unit(orbit.at(horizon.centuries) - EARTH.at(horizon.centuries))
}

/**
 * The Moon as seen from the place of [horizon], by the short formula of the Astronomical Almanac (about 0.3 degrees).
 * The Moon is so near that it shifts by up to a degree between places on the Earth.
 */
fun moonDirection(horizon: Horizon): Vec {
    val t = horizon.centuries
    fun s(start: Double, perCentury: Double) = sin((start + perCentury * t) % 360 * RAD)
    fun c(start: Double, perCentury: Double) = cos((start + perCentury * t) % 360 * RAD)
    val longitude = 218.32 + 481267.881 * t +
        6.29 * s(135.0, 477198.87) - 1.27 * s(259.3, -413335.36) + 0.66 * s(235.7, 890534.22) +
        0.21 * s(269.9, 954397.74) - 0.19 * s(357.5, 35999.05) - 0.11 * s(186.5, 966404.03) -
        1.397 * t // back to the directions of the year 2000
    val latitude = 5.13 * s(93.3, 483202.02) + 0.28 * s(228.2, 960400.89) -
        0.28 * s(318.3, 6003.15) - 0.17 * s(217.6, -407332.21)
    val parallax = 0.9508 + 0.0518 * c(135.0, 477198.87) + 0.0095 * c(259.3, -413335.36) +
        0.0078 * c(235.7, 890534.22) + 0.0028 * c(269.9, 954397.74)
    val l = longitude * RAD
    val b = latitude * RAD
    val earthRadii = 1 / sin(parallax * RAD)
    return unit(toEquator(cos(b) * cos(l), cos(b) * sin(l), sin(b)) * earthRadii - horizon.up)
}
