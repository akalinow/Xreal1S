package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTest {
    private val end = Place(52.2319, 21.0174)
    private val json = javaClass.getResource("/route.json")!!.readText()
    private val route = parseRoute(json, end)!!

    @Test fun readsServiceReply() {
        assertEquals(588.8, route.length, 3.0)
        assertEquals(10, route.turns.size)
        // Turns sit on the corners given by the service.
        assertEquals(0.0, distance(Place(52.230585, 21.016227), route.at(route.turns[3].along)), 3.0)
        assertEquals(-90, route.turns[3].angle)
    }

    @Test fun rejectsRouteToSomewhereElse() {
        assertNull(parseRoute(json, Place(40.75, -73.98)))
        assertNull(parseRoute("""{"code":"NoRoute","message":"x"}""", end))
    }

    @Test fun walkCountsDownToEachTurnAndArrives() {
        val f = RouteFollower(route)
        var before = Double.MAX_VALUE
        var at = 0.0
        while (at < route.length - 20) {
            val g = f.update(route.at(at), 5.0)
            assertEquals(route.length - at, g.remaining, 1.0)
            assertTrue(g.remaining < before && !g.arrived)
            before = g.remaining
            at += 4
        }
        assertTrue(f.update(route.points.last(), 5.0).arrived)
        // Wandering off after arriving does not start a new route.
        repeat(5) { assertTrue(f.update(route.points.first(), 5.0).arrived) }
        assertFalse(f.lost)
    }

    @Test fun oneBadPositionIsIgnoredButLeavingTheRouteIsNoticed() {
        val f = RouteFollower(route)
        val off = Place(52.2290, 21.0145)
        f.update(route.at(100.0), 5.0)
        assertEquals(route.length - 100, f.update(off, 5.0).remaining, 1.0)
        f.update(route.at(110.0), 5.0)
        repeat(2) { f.update(off, 5.0) }
        assertFalse(f.lost)
        f.update(off, 5.0)
        assertTrue(f.lost)
    }

    @Test fun crossingDoesNotSkipAhead() {
        fun p(east: Int, north: Int) = Place(north / 111_320.0, east / 111_320.0)
        // Comes back 400 m later and crosses its own start.
        val f = RouteFollower(Route(listOf(p(0, 0), p(100, 0), p(100, 100), p(50, 100), p(50, -100)), emptyList()))
        f.update(p(40, 0), 5.0)
        assertEquals(400.0, f.update(p(50, -1), 5.0).remaining, 1.0)
    }

    @Test fun bearings() {
        val p = Place(52.0, 21.0)
        assertEquals(0f, bearing(p, Place(52.01, 21.0)), 0.1f)
        assertEquals(90f, bearing(p, Place(52.0, 21.01)), 0.1f)
        assertEquals(180f, bearing(p, Place(51.99, 21.0)), 0.1f)
        assertEquals(270f, bearing(p, Place(52.0, 20.99)), 0.1f)
    }

    @Test fun coordinates() {
        assertEquals(Place(52.2319, 21.0067), parsePlace("52.2319, 21.0067"))
        assertEquals(Place(-33.5, -70.0), parsePlace("(-33.5,-70)"))
        assertNull(parsePlace("95, 21"))
        assertNull(parsePlace("Main Street 5, 12"))
        assertNotNull(parsePlace(" 0, 0 "))
    }
}
