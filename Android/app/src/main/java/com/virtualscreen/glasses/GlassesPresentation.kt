package com.virtualscreen.glasses

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.Player

/**
 * Everything drawn on the glasses: either the windows around the user with a cursor inside the active one, or the HUD
 * alone, and a message that can cover it all. Android allows only one such system window, so everything shares this one.
 */
class GlassesPresentation(
    context: Context,
    display: Display,
    private val player: Player,
    private val states: List<WindowState>,
    private val onActivate: (Int) -> Unit,
) : Presentation(context, display) {

    private lateinit var stage: FrameLayout
    private lateinit var room: FrameLayout // holds the windows
    private lateinit var message: TextView
    private lateinit var note: TextView
    private val hideNote = Runnable { note.visibility = View.GONE }
    private lateinit var cursor: View
    private var hud: Hud? = null
    private val windows = mutableListOf<ContentWindow>()
    private var active = 0
    private var cursorX = 0f
    private var cursorY = 0f
    private var head = Quat.IDENTITY
    private var anchor = Quat.IDENTITY

    private val current get() = windows[active]

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.apply {
            // Focus stays on the phone so its keyboard keeps working.
            addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setBackgroundDrawableResource(android.R.color.black)
            setDecorFitsSystemWindows(false)
        }
        stage = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        message = TextView(context).apply {
            setBackgroundColor(Color.BLACK)
            setTextColor(Color.WHITE)
            textSize = 32f
            gravity = Gravity.CENTER
            visibility = View.GONE
            elevation = 2f
        }
        cursor = View(context).apply { setBackgroundResource(R.drawable.cursor) }
        room = FrameLayout(context)
        stage.addView(room, match())
        stage.addView(message, match())
        note = TextView(context).apply {
            setBackgroundColor(Color.argb(200, 10, 16, 20))
            setTextColor(Color.WHITE)
            textSize = 24f
            setPadding(32, 16, 32, 16)
            visibility = View.GONE
            elevation = 1f
        }
        stage.addView(note, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
        ))
        setContentView(stage, match())
        window?.insetsController?.hide(WindowInsets.Type.systemBars())
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) stage.post {
                windows.indices.forEach { place(it) }
                centreCursor()
            }
        }
    }

    private fun match() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
    )

    /** Creates views for any new states; call after adding one. */
    fun addMissingWindows() {
        for (i in windows.size until states.size) {
            val w = ContentWindow(context, states[i], player)
            windows += w
            room.addView(w.frame, FrameLayout.LayoutParams(0, 0))
            place(i)
        }
    }

    /** Call after removing the state at [index], then activate another window. */
    fun removeWindow(index: Int) {
        val w = windows.removeAt(index)
        w.removeView(cursor)
        room.removeView(w.frame)
        w.release()
        active = 0
    }

    fun activate(index: Int) {
        active = index
        (cursor.parent as? FrameLayout)?.removeView(cursor)
        val size = (16 * context.resources.displayMetrics.density).toInt()
        current.addView(cursor, FrameLayout.LayoutParams(size, size))
        windows.forEachIndexed { i, w ->
            w.foreground = if (i == index && windows.size > 1) context.getDrawable(R.drawable.active_window) else null
        }
        current.frame.bringToFront()
        centreCursor()
    }

    /** Applies a changed size, position or curve. */
    fun place(index: Int) {
        if (stage.width == 0) return
        val w = windows[index]
        val scale = windowScale(w.state.size)
        val width = (stage.width * scale).toInt()
        val height = (stage.height * scale).toInt()
        val resized = w.layoutParams.width != width || w.layoutParams.height != height
        w.shape(width, height, focalLength(stage.width, stage.height))
        if (resized && index == active) drawCursorAt(width / 2f, height / 2f)
        project(w)
    }

    private fun project(w: ContentWindow) {
        val p = w.frame.layoutParams
        w.project(windowProjection(head, anchor, w.state.yaw, w.state.pitch, p.width, p.height, stage.width, stage.height))
    }

    fun look(head: Quat, anchor: Quat) {
        this.head = head
        this.anchor = anchor
        if (stage.width > 0) windows.forEach { project(it) }
    }

    /** Shows a text for a moment. */
    fun showNote(text: Int, millis: Long = 900) {
        note.setText(text)
        note.visibility = View.VISIBLE
        note.removeCallbacks(hideNote)
        note.postDelayed(hideNote, millis)
    }

    /** Covers the glasses with text; null removes it. */
    fun showMessage(text: String?) {
        message.text = text
        message.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    /** Shows the HUD instead of the windows, or the windows again; returns the HUD when on. */
    fun setHud(on: Boolean): Hud? {
        if (on && hud == null) hud = Hud(context).also { it.elevation = 1f; stage.addView(it, match()) }
        if (!on) hud?.let { stage.removeView(it); it.release(); hud = null }
        room.visibility = if (on) View.INVISIBLE else View.VISIBLE
        windows.forEach { it.setPaused(on) }
        return hud
    }

    fun showWeb(url: String) = current.showWeb(url)

    /** There is one video player, so a window already showing the video goes back to its web page. */
    fun showVideo() {
        windows.forEach { if (it !== current && it.state.video) it.showWeb(it.state.url) }
        current.showVideo()
    }

    private fun centreCursor() = drawCursorAt(current.layoutParams.width / 2f, current.layoutParams.height / 2f)

    private fun drawCursorAt(x: Float, y: Float) {
        cursorX = x
        cursorY = y
        cursor.x = x - cursor.layoutParams.width / 2f
        cursor.y = y - cursor.layoutParams.height / 2f
        current.point(x, y)
    }

    /** Moves the cursor; pushing it past a side edge takes it to the next window that way. */
    fun moveCursor(dx: Float, dy: Float) {
        if (stage.width == 0) return
        val x = cursorX + dx
        val width = current.layoutParams.width
        val height = current.layoutParams.height
        val direction = if (x < 0) -1 else if (x >= width) 1 else 0
        val next = if (direction == 0) null else neighbour(states, active, direction)
        if (next != null) {
            val heightFraction = cursorY / height
            onActivate(next)
            val p = current.layoutParams
            drawCursorAt(if (direction > 0) 1f else p.width - 1f, p.height * heightFraction)
        } else {
            drawCursorAt(x.coerceIn(0f, width - 1f), (cursorY + dy).coerceIn(0f, height - 1f))
        }
    }

    fun click() = current.click(cursorX, cursorY)

    /** Presses the key under the cursor again while it is held; false if there is nothing to repeat. */
    fun repeatKey() = current.repeatKey(cursorX, cursorY)
    /** Starts writing a word with the cursor; false if it is not on a letter key. */
    fun beginSwipe() = current.beginSwipe(cursorX, cursorY)

    /** Moves the cursor during a swipe: faster than usual, so a finger can cross the whole keyboard. */
    fun swipeBy(dx: Float, dy: Float) {
        val speed = SWIPE_SPEED * current.layoutParams.width / stage.width
        val x = (cursorX + dx * speed).coerceIn(0f, current.layoutParams.width - 1f)
        drawCursorAt(x, current.swipeTo(x, cursorY + dy * speed))
    }

    fun endSwipe() = current.endSwipe()
    fun cancelSwipe() = current.cancelSwipe()
    fun scroll(amount: Float) = current.scroll(cursorX, cursorY, amount)
    fun goBack() = current.goBack()
    fun goForward() = current.goForward()
    fun typeText(text: String) = current.typeText(text)
    fun pressEnter() = current.pressEnter()

    /** Call once, when this presentation is finished with. */
    fun release() {
        setHud(false)
        windows.forEach { it.release() }
        dismiss()
    }

    private companion object {
        const val SWIPE_SPEED = 2.2f
    }
}
