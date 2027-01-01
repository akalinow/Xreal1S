package com.virtualscreen.glasses

import java.io.BufferedReader
import kotlin.math.hypot
import kotlin.math.ln

/** A position on the keyboard, where every key is 1 wide and 1 high. */
data class Spot(val x: Float, val y: Float)

private val ROWS = listOf("qwertyuiop" to 0f, "asdfghjkl" to 0.5f, "zxcvbnm" to 1.5f)

/** The centre of each letter key; y counts from the top letter row. */
val LETTER_SPOTS: Map<Char, Spot> = ROWS.flatMapIndexed { row, (letters, left) ->
    letters.mapIndexed { i, c -> c to Spot(left + i + 0.5f, row + 0.5f) }
}.toMap()

private val PLAIN = mapOf('ą' to 'a', 'ć' to 'c', 'ę' to 'e', 'ł' to 'l', 'ń' to 'n', 'ó' to 'o', 'ś' to 's', 'ź' to 'z', 'ż' to 'z')

/** Finds the words whose keys, joined by straight lines, lie closest to a drawn line. Common words win close calls. */
class SwipeWords(lines: Sequence<String>) {
    private class Word(val text: String, val keys: String, val weight: Float) {
        /** x and y of evenly spaced points, made when first needed. */
        val shape by lazy(LazyThreadSafetyMode.NONE) { evenly(keys.map { LETTER_SPOTS.getValue(it) }) }
    }

    private val byEnds = HashMap<Pair<Char, Char>, MutableList<Word>>()

    init {
        for (line in lines) {
            val text = line.substringBefore(' ')
            val count = line.substringAfter(' ', "").toFloatOrNull() ?: continue
            val keys = keysOf(text)
            // A word on a single key has no line to draw.
            if (keys.length > 1) byEnds.getOrPut(keys.first() to keys.last()) { mutableListOf() } += Word(text, keys, ln(count))
        }
    }

    /** The best matches, best first; empty if nothing is close. */
    fun find(line: List<Spot>, limit: Int = 4): List<String> {
        if (line.size < 2) return emptyList()
        val drawn = evenly(line)
        val best = mutableListOf<Pair<Word, Float>>()
        for (a in near(line.first())) for (b in near(line.last())) for (word in byEnds[a to b].orEmpty()) {
            val away = difference(drawn, word.shape)
            if (away < MAX_DIFFERENCE) best += word to word.weight - away * SHAPE_WEIGHT
        }
        return best.sortedByDescending { it.second }.map { it.first.text }.distinct().take(limit)
    }

    private fun near(p: Spot) = LETTER_SPOTS.filterValues { hypot(it.x - p.x, it.y - p.y) <= END_DISTANCE }.keys

    /** Mean squared distance between matching points; both ends count extra because they are aimed at. */
    private fun difference(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in 0 until POINTS) {
            val x = a[2 * i] - b[2 * i]
            val y = a[2 * i + 1] - b[2 * i + 1]
            sum += (x * x + y * y) * if (i == 0 || i == POINTS - 1) 3 else 1
        }
        return sum / (POINTS + 4)
    }

    companion object {
        private const val POINTS = 32
        private const val END_DISTANCE = 1.2f
        private const val MAX_DIFFERENCE = 0.8f
        private const val SHAPE_WEIGHT = 30f // chosen with the simulated swipes in SwipeWordsTest

        /** The keys a word passes, without accents, apostrophes or repeats. */
        fun keysOf(word: String): String {
            val plain = word.lowercase().map { PLAIN[it] ?: it }.filter { it in LETTER_SPOTS }
            return plain.filterIndexed { i, c -> i == 0 || plain[i - 1] != c }.joinToString("")
        }

        private fun evenly(line: List<Spot>): FloatArray {
            val along = FloatArray(line.size)
            for (i in 1 until line.size) along[i] = along[i - 1] + hypot(line[i].x - line[i - 1].x, line[i].y - line[i - 1].y)
            val result = FloatArray(2 * POINTS)
            var k = 1
            for (i in 0 until POINTS) {
                val at = along.last() * i / (POINTS - 1)
                while (k < line.size - 1 && along[k] < at) k++
                val length = along[k] - along[k - 1]
                val part = if (length == 0f) 0f else ((at - along[k - 1]) / length).coerceIn(0f, 1f)
                result[2 * i] = line[k - 1].x + (line[k].x - line[k - 1].x) * part
                result[2 * i + 1] = line[k - 1].y + (line[k].y - line[k - 1].y) * part
            }
            return result
        }

        fun read(reader: BufferedReader) = reader.useLines { SwipeWords(it) }
    }
}
