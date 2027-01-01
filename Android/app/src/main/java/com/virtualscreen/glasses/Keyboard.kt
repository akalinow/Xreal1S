package com.virtualscreen.glasses

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

enum class KeyAction { TYPE, SHIFT, ACCENTS, SYMBOLS, BACKSPACE, ENTER, HIDE }

data class Key(val label: String, val action: KeyAction = KeyAction.TYPE, val width: Float = 1f)

/** What the keyboard shows and what each key does, without any drawing. Every row is 10 units wide or is centred. */
class KeyboardLayout {
    private enum class Shift { OFF, ONCE, LOCKED }
    private var shift = Shift.OFF
    private var accents = false
    private var symbols = false

    var rows = build()
        private set

    /** Updates the keyboard for a pressed key and returns the text to type, if any. */
    fun press(key: Key): String? {
        when (key.action) {
            KeyAction.SHIFT -> shift = Shift.entries[(shift.ordinal + 1) % 3]
            KeyAction.ACCENTS -> accents = !accents
            KeyAction.SYMBOLS -> symbols = !symbols
            KeyAction.TYPE -> {
                if (shift == Shift.ONCE) shift = Shift.OFF
                accents = false
            }
            else -> Unit
        }
        rows = build()
        return if (key.action == KeyAction.TYPE) key.label.ifEmpty { " " } else null
    }

    fun reset() {
        shift = Shift.OFF
        accents = false
        symbols = false
        rows = build()
    }

    /** Puts a swiped word in capitals as Shift says. */
    fun inCase(words: List<String>): List<String> = when (shift) {
        Shift.OFF -> words
        Shift.ONCE -> words.map { w -> w.replaceFirstChar { it.uppercase() } }.also { shift = Shift.OFF; rows = build() }
        Shift.LOCKED -> words.map { it.uppercase() }
    }

    fun isOn(key: Key) = key.action == KeyAction.SHIFT && shift != Shift.OFF || key.action == KeyAction.ACCENTS && accents

    /** The key at a position given as fractions (0..1) of the keyboard's width and height. */
    fun keyAt(x: Float, y: Float): Key? {
        val row = rows.getOrNull((y * rows.size).toInt()) ?: return null
        var left = (UNITS - row.sumOf { it.width.toDouble() }.toFloat()) / 2
        for (key in row) {
            if (x * UNITS < left) return null
            left += key.width
            if (x * UNITS < left) return key
        }
        return null
    }

    private fun letters(s: String) = s.map { c ->
        val letter = if (accents) ACCENTS[c] ?: c else c
        Key(if (shift == Shift.OFF) letter.toString() else letter.uppercase())
    }

    private fun build(): List<List<Key>> {
        val back = Key("⌫", KeyAction.BACKSPACE, if (symbols) 1f else 1.5f)
        val upper = if (symbols) listOf(
            letters("1234567890"), letters("@#$%&*()-_"), letters("+=/\\|<>\"'~"), letters("[]{};:!?^") + back,
        ) else listOf(
            letters("1234567890"), letters("qwertyuiop"), letters("asdfghjkl"),
            listOf(Key(if (shift == Shift.LOCKED) "⇪" else "⇧", KeyAction.SHIFT, 1.5f)) + letters("zxcvbnm") + back,
        )
        return upper + listOf(listOf(
            Key(if (symbols) "abc" else "?#+", KeyAction.SYMBOLS, 1.2f),
            if (symbols) Key("`") else Key("ąę", KeyAction.ACCENTS),
            Key(","), Key("", width = 3.3f), Key("."),
            Key("Enter", KeyAction.ENTER, 1.5f), Key("▼", KeyAction.HIDE),
        ))
    }

    companion object {
        const val UNITS = 10f
        private val ACCENTS =
            mapOf('a' to 'ą', 'c' to 'ć', 'e' to 'ę', 'l' to 'ł', 'n' to 'ń', 'o' to 'ó', 's' to 'ś', 'x' to 'ź', 'z' to 'ż')
    }
}

/**
 * A keyboard drawn on the glasses and used with the cursor. The top strip has the language and, after a swipe, other
 * words to choose from. [onKey] gets single keys; [onReplace] removes some characters and then types text.
 */
@SuppressLint("ViewConstructor")
class Keyboard(
    context: Context,
    private val onKey: (KeyAction, String?) -> Unit,
    private val onReplace: (Int, String) -> Unit,
) : View(context) {
    private val layout = KeyboardLayout()
    private var pointed: Key? = null
    private var cursorX = 0f
    private var cursorY = 0f
    private var words: SwipeWords? = null
    private var choices = emptyList<String>()
    private var inserted: String? = null // what the last swipe typed, while it can still be changed
    private var needsSpace = false
    private val line = mutableListOf<Spot>()
    private val trail = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = SWIPE
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
    private val box = RectF()

    private val strips get() = layout.rows.size + 1
    private val high get() = height / strips.toFloat()
    private val unit get() = width / KeyboardLayout.UNITS

    init { setBackgroundColor(Color.rgb(18, 24, 28)) }

    fun reset() {
        layout.reset()
        pointed = null
        line.clear()
        forgetWord()
        loadWords()
    }

    /** The text cursor may have moved, so the last word can no longer be replaced. */
    fun forgetWord() {
        choices = emptyList()
        inserted = null
        needsSpace = false
        invalidate()
    }

    private fun loadWords() = WordLists.load(context) { words = it; invalidate() }

    private fun keyAt(x: Float, y: Float) = if (y < high) null else layout.keyAt(x / width, (y - high) / (height - high))

    /** Highlights the key under the cursor. */
    fun point(x: Float, y: Float) {
        val inStrip = y < high || cursorY < high
        cursorX = x
        cursorY = y
        val key = keyAt(x, y)
        if (key == pointed && !inStrip) return
        pointed = key
        invalidate()
    }

    fun click(x: Float, y: Float) {
        if (y < high) { clickStrip(x); return }
        val key = keyAt(x, y) ?: return
        val text = layout.press(key)
        pointed = null
        invalidate()
        // A short blink confirms the press.
        postDelayed({ point(cursorX, cursorY) }, 120)
        val word = inserted
        when (key.action) {
            KeyAction.TYPE -> { forgetWord(); needsSpace = text != " " }
            KeyAction.ENTER -> forgetWord()
            KeyAction.BACKSPACE -> if (word != null) {
                // Takes back the whole swiped word.
                forgetWord()
                needsSpace = word.startsWith(" ")
                onReplace(word.length, "")
                return
            }
            else -> Unit
        }
        onKey(key.action, text)
    }

    /** Presses the key again if it is one that repeats while held; returns whether it does. */
    fun repeat(x: Float, y: Float): Boolean {
        if (keyAt(x, y)?.action != KeyAction.BACKSPACE) return false
        forgetWord()
        onKey(KeyAction.BACKSPACE, null)
        return true
    }

    private fun clickStrip(x: Float) {
        if (x < unit * LANGUAGE_WIDTH) {
            WordLists.switchLanguage(context)
            words = null
            val space = needsSpace
            forgetWord()
            needsSpace = space
            loadWords()
            return
        }
        val word = choices.getOrNull(((x / unit - LANGUAGE_WIDTH) / CHOICE_WIDTH).toInt()) ?: return
        val old = inserted ?: return
        val new = if (old.startsWith(" ")) " $word" else word
        if (new != old) onReplace(old.length, new)
        inserted = new
        invalidate()
    }

    /** Starts a word if the cursor is on a letter. */
    fun beginSwipe(x: Float, y: Float): Boolean {
        val key = keyAt(x, y) ?: return false
        if (words == null || layout.rows[1].size != 10 || layout.rows[1][0].label.lowercase() != "q") return false
        if (key.label.length != 1 || SwipeWords.keysOf(key.label).isEmpty()) return false
        line.clear()
        trail.rewind()
        trail.moveTo(x, y)
        line += spot(x, y)
        invalidate()
        return true
    }

    private fun spot(x: Float, y: Float) = Spot(x / unit, y / high - 2)

    fun swipeTo(x: Float, y: Float) {
        line += spot(x, y)
        trail.lineTo(x, y)
        point(x, y)
        invalidate()
    }

    /** The y range that holds letters, so a swipe cannot wander off them. */
    fun letterArea() = high * 2..high * 5 - 1

    fun cancelSwipe() {
        line.clear()
        invalidate()
    }

    fun endSwipe() {
        val found = words?.find(line.toList()).orEmpty()
        line.clear()
        invalidate()
        if (found.isEmpty()) return
        val space = needsSpace
        choices = layout.inCase(found)
        val text = if (space) " " + choices[0] else choices[0]
        inserted = text
        needsSpace = true
        onReplace(0, text)
    }

    override fun onDraw(canvas: Canvas) {
        val gap = high * 0.06f
        drawStrip(canvas, gap)
        layout.rows.forEachIndexed { i, row ->
            var left = (width - row.sumOf { it.width.toDouble() }.toFloat() * unit) / 2
            for (key in row) {
                box.set(left + gap, (i + 1) * high + gap, left + key.width * unit - gap, (i + 2) * high - gap)
                fill.color = when {
                    key == pointed -> if (line.isEmpty()) POINTED else SWIPE
                    layout.isOn(key) -> Color.rgb(84, 110, 122)
                    key.action == KeyAction.TYPE -> Color.rgb(55, 66, 73)
                    else -> Color.rgb(36, 45, 51)
                }
                canvas.drawRoundRect(box, gap * 2, gap * 2, fill)
                write(canvas, key.label, if (key.label.length > 1) 0.34f else 0.48f)
                left += key.width * unit
            }
        }
        if (line.size > 1) {
            stroke.strokeWidth = high * 0.1f
            canvas.drawPath(trail, stroke)
        }
    }

    private fun drawStrip(canvas: Canvas, gap: Float) {
        fun cell(left: Float, wide: Float, text: String, color: Int) {
            box.set(left * unit + gap, gap, (left + wide) * unit - gap, high - gap)
            val isPointed = cursorY in 0f..high && cursorX in box.left..box.right
            fill.color = if (isPointed) POINTED else color
            canvas.drawRoundRect(box, gap * 2, gap * 2, fill)
            write(canvas, text, 0.4f)
        }
        cell(0f, LANGUAGE_WIDTH, WordLists.language(context).uppercase(), Color.rgb(36, 45, 51))
        if (choices.isEmpty()) {
            box.set(LANGUAGE_WIDTH * unit, 0f, width.toFloat(), high)
            write(canvas, context.getString(R.string.swipe_hint), 0.32f)
        }
        choices.forEachIndexed { i, word ->
            val chosen = inserted?.trim() == word
            cell(LANGUAGE_WIDTH + i * CHOICE_WIDTH, CHOICE_WIDTH, word, if (chosen) Color.rgb(84, 110, 122) else Color.rgb(55, 66, 73))
        }
    }

    /** Writes [text] in the middle of [box], smaller if it would not fit. */
    private fun write(canvas: Canvas, text: String, size: Float) {
        label.textSize = high * size
        val wide = label.measureText(text)
        if (wide > box.width() * 0.94f) label.textSize *= box.width() * 0.94f / wide
        canvas.drawText(text, box.centerX(), box.centerY() - (label.ascent() + label.descent()) / 2, label)
    }

    private companion object {
        const val LANGUAGE_WIDTH = 1.2f
        const val CHOICE_WIDTH = 2.2f
        val POINTED = Color.rgb(0, 131, 143)
        val SWIPE = Color.rgb(239, 108, 0)
    }
}
