package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardTest {
    private val k = KeyboardLayout()
    private fun key(label: String) = k.rows.flatten().first { it.label == label }
    private fun action(a: KeyAction) = k.rows.flatten().first { it.action == a }

    @Test fun rowsFit() {
        repeat(2) {
            k.rows.forEach { row -> assertTrue(row.sumOf { it.width.toDouble() } < 10.001) }
            k.press(action(KeyAction.SYMBOLS))
        }
    }

    @Test fun findsKeys() {
        assertEquals("1", k.keyAt(0.01f, 0.01f)?.label)
        assertEquals("p", k.keyAt(0.99f, 0.3f)?.label)
        assertNull(k.keyAt(0.01f, 0.5f)) // beside the shorter row
        assertEquals("a", k.keyAt(0.06f, 0.5f)?.label)
        assertEquals(KeyAction.HIDE, k.keyAt(0.99f, 0.99f)?.action)
        assertNull(k.keyAt(0.5f, 1f))
    }

    @Test fun shiftIsForOneLetterThenLocks() {
        k.press(action(KeyAction.SHIFT))
        assertEquals("A", k.press(key("A")))
        assertEquals("a", k.press(key("a")))
        repeat(2) { k.press(action(KeyAction.SHIFT)) }
        k.press(key("A"))
        assertEquals("A", k.press(key("A")))
        k.press(action(KeyAction.SHIFT))
        assertEquals("a", k.press(key("a")))
    }

    @Test fun accentsAndSpace() {
        k.press(action(KeyAction.ACCENTS))
        k.press(action(KeyAction.SHIFT))
        assertEquals("Ł", k.press(key("Ł")))
        assertEquals("l", k.press(key("l")))
        assertEquals(" ", k.press(key("")))
        assertNull(k.press(action(KeyAction.BACKSPACE)))
    }
}
