package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenLogicTest {
    @Test fun sizes() {
        assertEquals(1f, windowScale(100), 0f)
        assertEquals(0.25f, windowScale(0), 0f)
    }

    @Test fun neighboursFollowPositionNotOrderAdded() {
        val w = listOf(WindowState("a", 0), WindowState("b", 48), WindowState("c", -48))
        assertEquals(1, neighbour(w, 0, 1))
        assertEquals(2, neighbour(w, 0, -1))
        assertEquals(null, neighbour(w, 1, 1))
        w[1].yaw = -80
        assertEquals(1, neighbour(w, 2, -1))
    }

    @Test fun closedSlotIsReused() {
        assertEquals(0, freeSlot(listOf(WindowState("b", 48), WindowState("c", -48))))
        assertEquals(null, freeSlot(WINDOW_SLOTS.map { WindowState("x", it) }))
    }

    @Test fun urls() {
        assertEquals("https://example.com/a", toUrl(" example.com/a "))
        assertEquals("http://example.com", toUrl("http://example.com"))
        assertEquals("https://www.google.com/search?q=what+is+node.js", toUrl("what is node.js"))
        assertEquals("https://www.google.com/search?q=cats", toUrl("cats"))
    }
}
