package com.virtualscreen.glasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

class SwipeWordsTest {
    private fun file(language: String) = File("src/main/assets/words/$language.txt")

    /** A hand-like line: misses each key a little, rounds the corners and shakes. */
    private fun draw(word: String, r: Random, miss: Double): List<Spot> {
        fun shake(p: Spot, by: Double) = Spot(p.x + (r.nextGaussian() * by).toFloat(), p.y + (r.nextGaussian() * by).toFloat())
        val keys = SwipeWords.keysOf(word).map { shake(LETTER_SPOTS.getValue(it), miss) }
        var line = keys.zipWithNext().flatMap { (a, b) ->
            (0 until 12).map { Spot(a.x + (b.x - a.x) * it / 12, a.y + (b.y - a.y) * it / 12) }
        } + keys.last()
        repeat(3) {
            line = line.mapIndexed { i, p ->
                if (i == 0 || i == line.lastIndex) p
                else Spot((line[i - 1].x + p.x + line[i + 1].x) / 3, (line[i - 1].y + p.y + line[i + 1].y) / 3)
            }
        }
        return line.map { shake(it, 0.03) }
    }

    private fun check(language: String, first: Double, listed: Double) {
        val words = file(language).bufferedReader().let(SwipeWords::read)
        val test = file(language).readLines().take(1500).map { it.substringBefore(' ') }.filter { SwipeWords.keysOf(it).length > 1 }
        val r = Random(1)
        words.find(draw(test[0], r, 0.0))
        val start = System.nanoTime()
        val places = test.map { w -> words.find(draw(w, r, 0.2)).indexOf(w) }
        val millis = (System.nanoTime() - start) / 1e6 / test.size
        val top = places.count { it == 0 } / test.size.toDouble()
        val any = places.count { it >= 0 } / test.size.toDouble()
        println("$language: first %.3f, listed %.3f, %.2f ms per word".format(top, any, millis))
        assertTrue("$language first $top", top >= first)
        assertTrue("$language listed $any", any >= listed)
    }

    @Test fun english() = check("en", 0.88, 0.97)
    @Test fun polish() = check("pl", 0.88, 0.97)

    @Test fun keys() {
        assertEquals("helo", SwipeWords.keysOf("hello"))
        assertEquals("dont", SwipeWords.keysOf("don't"))
        assertEquals("zolc", SwipeWords.keysOf("żółć"))
    }

    @Test fun ignoresEmptyLines() {
        val words = SwipeWords(sequenceOf("to 10", "broken", "on 5"))
        assertEquals(emptyList<String>(), words.find(emptyList()))
        assertEquals(listOf("to"), words.find(listOf(LETTER_SPOTS.getValue('t'), LETTER_SPOTS.getValue('o'))))
    }

    /** The spots must match the keys that are drawn. */
    @Test fun spotsMatchKeyboard() {
        val k = KeyboardLayout()
        for ((c, p) in LETTER_SPOTS) assertEquals(c.toString(), k.keyAt(p.x / 10, (p.y + 1) / k.rows.size)?.label)
    }
}
