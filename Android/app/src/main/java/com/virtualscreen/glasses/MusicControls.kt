package com.virtualscreen.glasses

enum class MusicButton { PREVIOUS, PLAY_PAUSE, NEXT, QUIETER, LOUDER }

/** A box on the HUD. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
}

/**
 * Where the music buttons are: three in a row and two below, between the icon and the title so that they stay in place
 * when the song changes. [unit] is a hundredth of the HUD's height.
 */
class MusicControls(private val left: Float, private val right: Float, private val unit: Float) {
    val top = unit * 42
    val iconBottom = unit * 47.5f
    val bottom = iconBottom + unit * 13

    fun box(button: MusicButton): Box {
        val inFirstRow = button <= MusicButton.NEXT
        val column = if (inFirstRow) button.ordinal else button.ordinal - 3
        val wide = (right - left) / if (inFirstRow) 3 else 2
        val y = iconBottom + if (inFirstRow) 0f else unit * 6.5f
        return Box(left + column * wide, y, left + (column + 1) * wide, y + unit * 6.5f)
    }

    fun at(x: Float, y: Float) = MusicButton.entries.firstOrNull { box(it).contains(x, y) }
}
