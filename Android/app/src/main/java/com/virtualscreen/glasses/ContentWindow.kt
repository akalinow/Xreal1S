package com.virtualscreen.glasses

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import org.json.JSONObject

/** One window on the glasses, showing either a web page or the video. */
@SuppressLint("ViewConstructor")
class ContentWindow(context: Context, val state: WindowState, private val player: Player) : FrameLayout(context) {
    private var web: WebView? = null
    private var video: PlayerView? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private val placement = Matrix()
    /** Holds this window, with room around it for its curved shape. This is what gets drawn in the room. */
    val frame = object : FrameLayout(context) {
        // Android redraws only the flat area of what changed, but the curve shows it elsewhere, so redraw everything.
        override fun onDescendantInvalidated(child: View, target: View) {
            super.onDescendantInvalidated(child, target)
            if (state.curve > 0) invalidate()
        }
    }
    private val keyboard = Keyboard(context, ::onKey, ::replaceText).apply { visibility = GONE }
    // Looks twice after a click: soon, and again for pages that are slow to move the focus.
    private val checkSoon = Runnable { if (isInTextField()) showKeyboard() }
    private val checkLater = Runnable { if (isInTextField()) showKeyboard() else hideKeyboard() }

    init {
        frame.addView(this, LayoutParams(0, 0, Gravity.CENTER))
        setBackgroundColor(Color.BLACK)
        addView(keyboard, LayoutParams(0, 0))
        if (state.video) showVideo() else showWeb(state.url)
    }

    private fun match() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

    fun showWeb(url: String) {
        video?.let { it.player = null; removeView(it) }
        video = null
        state.video = false
        state.url = url
        val w = web ?: createWeb().also { web = it; addView(it, 0, match()) }
        w.loadUrl(url)
    }

    fun showVideo() {
        closeWeb()
        state.video = true
        val v = video ?: (LayoutInflater.from(context).inflate(R.layout.player, this, false) as PlayerView)
            .also { video = it; addView(it, 0, match()) }
        v.player = player
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWeb() = WebView(context).apply {
        setBackgroundColor(Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            // Only web pages: ignore links that try to launch other apps.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.scheme !in setOf("http", "https")

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = hideKeyboard()

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                state.url = url
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                hideKeyboard()
                customView = view
                customCallback = callback
                addView(view, 1, match())
            }
            override fun onHideCustomView() = removeCustomView()
        }
    }

    /** Applies a size in pixels and the curve; [focal] is the distance to the window in pixels. */
    fun shape(width: Int, height: Int, focal: Double) {
        // Bending needs a graphics feature that came with Android 13.
        val canBend = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val curve = WindowCurve(if (canBend) state.curve else 0)
        val (sides, ends) = curve.margins(width, height, focal)
        val frameWidth = width + 2 * sides
        val frameHeight = height + 2 * ends
        if (layoutParams.width != width || layoutParams.height != height) {
            layoutParams = LayoutParams(width, height, Gravity.CENTER)
        }
        if (frame.layoutParams.width != frameWidth || frame.layoutParams.height != frameHeight) {
            frame.layoutParams = LayoutParams(frameWidth, frameHeight)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        frame.setRenderEffect(if (curve.bend == 0.0) null else {
            val shader = RuntimeShader(WindowCurve.SHADER)
            shader.setFloatUniform("middle", frameWidth / 2f, frameHeight / 2f)
            shader.setFloatUniform("focal", focal.toFloat())
            shader.setFloatUniform("bend", curve.bend.toFloat())
            RenderEffect.createRuntimeShaderEffect(shader, "content")
        })
    }

    /** Draws the window where [values] puts its frame; null hides it. */
    fun project(values: FloatArray?) {
        frame.visibility = if (values == null) INVISIBLE else VISIBLE
        if (values == null) return
        placement.setValues(values)
        frame.setAnimationMatrix(placement)
    }

    /** Closes what is on top, or goes to the previous page; false if there is nothing to go back to. */
    fun goBack(): Boolean {
        val w = web
        when {
            keyboard.visibility == VISIBLE -> hideKeyboard()
            customView != null -> exitFullscreen()
            w != null && w.canGoBack() -> w.goBack()
            else -> return false
        }
        return true
    }

    /** Goes forward again after going back; false if there is nothing ahead. */
    fun goForward(): Boolean {
        val w = web?.takeIf { it.canGoForward() } ?: return false
        w.goForward()
        return true
    }

    private fun exitFullscreen() {
        val callback = customCallback
        removeCustomView()
        callback?.onCustomViewHidden()
    }

    private fun removeCustomView() {
        customView?.let { removeView(it) }
        customView = null
        customCallback = null
    }

    fun click(x: Float, y: Float) {
        if (state.video) {
            if (player.isPlaying) player.pause() else player.play()
            return
        }
        if (isOnKeyboard(y)) { keyboard.click(x, y - keyboard.top); return }
        keyboard.forgetWord()
        val target = customView ?: web ?: return
        val down = SystemClock.uptimeMillis()
        touch(target, down, down, MotionEvent.ACTION_DOWN, x, y)
        target.postDelayed({ touch(target, down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y) }, 50)
        cancelChecks()
        postDelayed(checkSoon, 300)
        postDelayed(checkLater, 1000)
    }

    private fun isInTextField() = web?.onCheckIsTextEditor() == true

    private fun cancelChecks() {
        removeCallbacks(checkSoon)
        removeCallbacks(checkLater)
    }

    private fun isOnKeyboard(y: Float) = keyboard.visibility == VISIBLE && y >= keyboard.top

    fun repeatKey(x: Float, y: Float) = isOnKeyboard(y) && keyboard.repeat(x, y - keyboard.top)

    fun beginSwipe(x: Float, y: Float) = isOnKeyboard(y) && keyboard.beginSwipe(x, y - keyboard.top)
    fun endSwipe() = keyboard.endSwipe()
    fun cancelSwipe() = keyboard.cancelSwipe()

    /** Continues a swipe and returns the y it was kept to. */
    fun swipeTo(x: Float, y: Float): Float {
        val kept = (y - keyboard.top).coerceIn(keyboard.letterArea())
        keyboard.swipeTo(x, kept)
        return kept + keyboard.top
    }

    /** Call when the cursor moves, so the keyboard can highlight a key. */
    fun point(x: Float, y: Float) {
        if (keyboard.visibility == VISIBLE) keyboard.point(x, y - keyboard.top)
    }

    /** The page shrinks to make room, so the keyboard never covers the text field. */
    private fun showKeyboard() {
        val w = web ?: return
        if (keyboard.visibility == VISIBLE || customView != null) return
        val high = (height * KEYBOARD_PART).toInt()
        keyboard.reset()
        keyboard.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, high, Gravity.BOTTOM)
        keyboard.visibility = VISIBLE
        w.layoutParams = match().apply { bottomMargin = high }
        w.postDelayed({
            w.evaluateJavascript("document.activeElement&&document.activeElement.scrollIntoView({block:'nearest'})", null)
        }, 300)
    }

    private fun hideKeyboard() {
        cancelChecks()
        if (keyboard.visibility != VISIBLE) return
        keyboard.visibility = GONE
        web?.layoutParams = match()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (keyboard.visibility == VISIBLE) post { hideKeyboard() }
    }

    private fun onKey(action: KeyAction, text: String?) {
        when (action) {
            KeyAction.TYPE -> typeKeys(text!!)
            KeyAction.BACKSPACE -> pressKey(KeyEvent.KEYCODE_DEL)
            KeyAction.ENTER -> pressEnter()
            KeyAction.HIDE -> hideKeyboard()
            else -> Unit
        }
    }

    private fun replaceText(remove: Int, text: String) {
        if (text.all { it.code < 127 }) {
            repeat(remove) { pressKey(KeyEvent.KEYCODE_DEL) }
            if (text.isNotEmpty()) typeKeys(text)
        } else {
            // In one step, because key presses and inserted text could arrive in the wrong order.
            web?.evaluateJavascript(
                "for(let i=0;i<$remove;i++)document.execCommand('delete');" +
                    "document.execCommand('insertText',false,${JSONObject.quote(text)})", null,
            )
        }
    }

    /** Types like a real keyboard, which pages handle best; letters a plain keyboard lacks are inserted as text. */
    private fun typeKeys(text: String) {
        val w = web ?: return
        val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
        if (events == null || text.any { it.code > 126 }) { typeText(text); return }
        w.requestFocus()
        events.forEach { w.dispatchKeyEvent(it) }
    }

    private fun touch(target: View, down: Long, time: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(down, time, action, x, y, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        target.dispatchTouchEvent(e)
        e.recycle()
    }

    fun scroll(atX: Float, atY: Float, amount: Float) {
        val target = customView ?: web ?: return
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val coords = MotionEvent.PointerCoords().apply {
            x = atX
            y = atY
            setAxisValue(MotionEvent.AXIS_VSCROLL, amount)
        }
        val now = SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(
            now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(props), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        target.dispatchGenericMotionEvent(e)
        e.recycle()
    }

    fun typeText(text: String) {
        web?.evaluateJavascript("document.execCommand('insertText', false, ${JSONObject.quote(text)})", null)
    }

    fun pressEnter() = pressKey(KeyEvent.KEYCODE_ENTER)

    private fun pressKey(code: Int) {
        val w = web ?: return
        w.requestFocus()
        w.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        w.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun closeWeb() {
        hideKeyboard()
        exitFullscreen()
        web?.let { removeView(it); it.destroy() }
        web = null
    }

    /** Stops a hidden page from playing sound or using power. */
    fun setPaused(paused: Boolean) {
        web?.let { if (paused) it.onPause() else it.onResume() }
    }

    fun release() {
        closeWeb()
        video?.player = null
    }

    private companion object {
        const val KEYBOARD_PART = 0.5f
    }
}
