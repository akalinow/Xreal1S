package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class SkyTest {
    private val warsaw = Place(52.2297, 21.0122)
    private val map = File("src/main/assets/sky.txt").bufferedReader().useLines { SkyMap(it, polish = true) }
    private fun star(name: String) = map.stars.first { it.name == name }.at

    /** Azimuths and heights calculated with the astronomy library Astropy. */
    @Test fun matchesAstropy() {
        fun check(time: String, name: String, azimuth: Double, height: Double) {
            val h = Horizon(Instant.parse(time).toEpochMilli(), warsaw)
            val v = star(name)
            val az = (atan2(v.dot(h.east), v.dot(h.north)) * 180 / PI + 360) % 360
            assertEquals("$name azimuth", azimuth, az, 0.05)
            assertEquals("$name height", height, asin(v.dot(h.up)) * 180 / PI, 0.05)
        }
        check("2027-01-01T20:00:00Z", "Sirius", 141.454, 13.055)
        check("2027-01-01T20:00:00Z", "Polaris", 359.733, 52.826)
        check("2027-01-01T20:00:00Z", "Vega", 331.688, 6.614)
        check("2027-01-01T20:00:00Z", "Capella", 111.722, 77.068)
        check("2027-07-15T22:30:00Z", "Vega", 218.006, 73.991)
        check("2027-07-15T22:30:00Z", "Capella", 22.353, 12.107)
    }

    /** With the head turned towards a star, the compass agrees and the star is in the middle of the view. */
    @Test fun starIsWhereTheHeadPoints() {
        val h = Horizon(Instant.parse("2027-01-01T20:00:00Z").toEpochMilli(), warsaw)
        val north = 0.7
        fun look(azimuth: Double, height: Double) =
            Quat.about(0.0, 1.0, 0.0, azimuth * PI / 180 + north) * Quat.about(1.0, 0.0, 0.0, height * PI / 180)
        val p = FloatArray(2)
        assertEquals(141.454f, heading(look(141.454, 13.055), north), 0.01f)
        assertTrue(SkyView(look(141.454, 13.055), north, h, 1920, 1200).project(star("Sirius"), p))
        assertEquals(960f, p[0], 3f)
        assertEquals(600f, p[1], 3f)
        // Looking further right and lower moves the star left and up.
        SkyView(look(146.454, 8.055), north, h, 1920, 1200).project(star("Sirius"), p)
        assertTrue(p[0] < 800 && p[1] < 440)
        assertFalse("behind", SkyView(look(321.0, 13.0), north, h, 1920, 1200).project(star("Sirius"), p))
        assertFalse("below the horizon", SkyView(look(141.0, -40.0), north, h, 1920, 1200).project(star("Canopus"), p))
    }

    /** Also calculated with Astropy. The Moon's short formula is less exact, by up to its own width. */
    @Test fun planetsAndMoonMatchAstropy() {
        fun check(time: String, name: String, azimuth: Double, height: Double) {
            val h = Horizon(Instant.parse(time).toEpochMilli(), warsaw)
            val v = if (name == "MOON") moonDirection(h) else Planet.valueOf(name).direction(h)
            val a = azimuth * PI / 180
            val b = height * PI / 180
            val expected = (h.north * cos(a) + h.east * sin(a)) * cos(b) + h.up * sin(b)
            val off = asin((v - expected).length / 2) * 2 * 180 / PI
            println("$time $name off by $off")
            // The reference heights include no bending of light by the air.
            assertTrue("$name off by $off", off < if (name == "MOON") 0.5 else 0.1)
        }
        check("2027-01-01T20:00:00Z", "MARS", 75.079, 2.269)
        check("2027-01-01T20:00:00Z", "JUPITER", 84.14, 12.724)
        check("2027-01-01T20:00:00Z", "SATURN", 240.377, 22.212)
        check("2027-01-01T20:00:00Z", "VENUS", 15.066, -52.58)
        check("2027-01-01T20:00:00Z", "MERCURY", 296.571, -49.116)
        check("2027-01-01T20:00:00Z", "MOON", 47.288, -48.442)
        check("2027-01-10T16:00:00Z", "MOON", 227.077, 10.564)
        check("2027-01-10T16:00:00Z", "MERCURY", 242.684, -8.28)
        check("2027-04-18T20:00:00Z", "MOON", 164.782, 31.859)
        check("2027-04-18T20:00:00Z", "MARS", 213.97, 50.183)
        check("2027-04-18T20:00:00Z", "JUPITER", 222.28, 48.209)
        check("2027-07-15T22:30:00Z", "MOON", 206.125, 5.597)
        check("2027-07-15T22:30:00Z", "VENUS", 4.672, -14.699)
        check("2027-07-15T22:30:00Z", "SATURN", 81.624, 3.911)
        check("2029-10-02T04:00:00Z", "MOON", 141.764, 51.46)
        check("2029-10-02T04:00:00Z", "MERCURY", 94.724, 9.479)
        check("2029-10-02T04:00:00Z", "SATURN", 236.017, 42.695)
    }

    @Test fun readsMap() {
        assertEquals("Sirius", map.stars[0].name)
        assertTrue(map.constellations.any { it.name == "Wielka Niedźwiedzica" })
        assertTrue(map.sketches.all { it.size > 1 })
    }
}
