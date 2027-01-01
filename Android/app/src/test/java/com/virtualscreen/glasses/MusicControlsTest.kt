package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicControlsTest {
    private val controls = MusicControls(1700f, 1880f, 12f)

    @Test fun middleOfEachButtonPressesIt() {
        for (button in MusicButton.entries) {
            val box = controls.box(button)
            assertEquals(button, controls.at((box.left + box.right) / 2, (box.top + box.bottom) / 2))
        }
    }

    @Test fun nothingToPressOutsideTheButtons() {
        assertEquals(null, controls.at(1790f, controls.iconBottom - 1)) // the icon
        assertEquals(null, controls.at(1790f, controls.bottom + 1)) // the title
        assertEquals(null, controls.at(1699f, controls.iconBottom + 10))
    }
}
