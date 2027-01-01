package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NearbyTest {
    private val here = Place(52.2300, 21.0120)

    @Test fun readsReply() {
        val pois = parsePois("""{"elements":[
            {"type":"node","lat":52.231,"lon":21.012,"tags":{"name":"Cafe","amenity":"cafe"}},
            {"type":"way","center":{"lat":52.23,"lon":21.014},"tags":{"name":"Museum","tourism":"museum"}},
            {"type":"node","lat":52.231,"lon":21.012,"tags":{"amenity":"cafe"}}]}""")
        assertEquals(listOf(Poi("Cafe", Place(52.231, 21.012), false), Poi("Museum", Place(52.23, 21.014), true)), pois)
    }

    @Test fun overloadedServiceIsAFailure() {
        assertThrows(IOException::class.java) { parsePois("""{"elements":[],"remark":"runtime error: timed out"}""") }
        assertTrue(parsePois("""{"elements":[]}""").isEmpty())
    }

    @Test fun dotPointsAtTheNearestPlaceInReach() {
        val boxes = listOf(Box(0f, 0f, 100f, 40f), Box(0f, 48f, 100f, 88f))
        assertEquals(0, pointedAt(boxes, 50f, 20f, 12f))
        assertEquals(0, pointedAt(boxes, 50f, 43f, 12f)) // in the gap
        assertEquals(1, pointedAt(boxes, 50f, 45f, 12f))
        assertEquals(1, pointedAt(boxes, 110f, 60f, 12f))
        assertEquals(null, pointedAt(boxes, 50f, 101f, 12f))
        assertEquals(null, pointedAt(emptyList(), 50f, 20f, 12f))
    }

    @Test fun removedPlacesStayAway() {
        val stops = listOf(Poi("Stop", Place(52.2320, 21.0120), false), Poi("Stop", Place(52.2310, 21.0120), false))
        val seen = seenFrom(here, stops + Poi("Cafe", Place(52.2310, 21.0130), false), setOf("Stop"))
        assertEquals(listOf("Cafe"), seen.map { it.name })
    }

    @Test fun keepsNearestInRangeAndPutsSightsForward() {
        val seen = seenFrom(here, listOf(
            Poi("Stop", Place(52.2320, 21.0120), false), Poi("Stop", Place(52.2310, 21.0120), false),
            Poi("Far", Place(52.2350, 21.0120), false), Poi("Castle", Place(52.2300, 21.0160), true),
        ))
        assertEquals(listOf("Castle", "Stop"), seen.map { it.name })
        assertEquals(111.0, seen[1].metres, 1.0)
        assertEquals(0f, seen[1].bearing, 0.1f)
        assertEquals(90f, seen[0].bearing, 0.1f)
    }
}
