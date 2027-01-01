package com.virtualscreen.glasses

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.display.DisplayManager
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.method.LinkMovementMethod
import android.view.Choreographer
import android.view.Display
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.virtualscreen.glasses.databinding.ActivityMainBinding
import kotlin.math.hypot

class MainActivity : ComponentActivity() {
    private lateinit var ui: ActivityMainBinding
    private lateinit var displays: DisplayManager
    private lateinit var player: ExoPlayer
    private var glasses: GlassesPresentation? = null
    private lateinit var windows: MutableList<WindowState>
    private var active = 0
    private var dimmed = false
    private var tracking = false
    private var gestures = true
    private var started = false
    private var reader: MotionReader? = null
    private var anchor: Quat? = null
    private var head: Quat? = null
    private var hudOn = false
    private var skyOn = false
    private var curve = Curve.DEFAULT_PERCENT
    private var poisOn = false
    private lateinit var nearby: Nearby
    private val removedPois = mutableSetOf<String>() // names; until Places nearby is turned on again
    // How far the user moved the drawn sky to match the real one, in degrees.
    private var skyRight = 0.0
    private var skyDown = 0.0
    private var hud: Hud? = null
    private var hudStatus = HudStatus()
    private var place: Place? = null
    private var walk: Walk? = null
    private lateinit var directions: WalkingDirections
    private var declination = 0f

    private val askHealth = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshStatus() }
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        updateLocation()
        if (HealthReader.permissions.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED })
            askHealth.launch(HealthReader.permissions)
    }

    private val locationListener = LocationListener { l ->
        place = Place(l.latitude, l.longitude).also { hud?.setPlace(it) }
        showPois()
        // The map uses true north, which differs from magnetic north by this much.
        declination = GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), l.time).declination
        // The first location can be an old one from before the app was opened.
        if (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos < FRESH_NANOS)
            directions.onPlace(Place(l.latitude, l.longitude), l.accuracy.toDouble())
    }

    private val statusTimer = object : Runnable {
        override fun run() {
            refreshStatus()
            showPois() // searches again after a failure, even when standing still
            ui.root.postDelayed(this, STATUS_MILLIS)
        }
    }

    private val songTimer = object : Runnable {
        override fun run() {
            showMusic()
            ui.root.postDelayed(this, SONG_MILLIS)
        }
    }

    private val endSelection = Runnable {
        hud?.clearSelection()
        ui.poiPad.setText(R.string.poi_pad)
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val r = reader ?: return
            Choreographer.getInstance().postFrameCallback(this)
            val g = glasses ?: return
            val pose = r.pose
            val north = r.north
            hud?.setHeading(if (pose == null || north == null) null else wrapDegrees(heading(pose.orientation, north) + declination))
            hud?.setSky(
                if (pose == null || north == null || !skyOn) null
                else pose.predict(PREDICTION_SECONDS) * Quat.about(1.0, 0.0, 0.0, Math.toRadians(skyDown)),
                Math.toRadians(skyRight - declination) + (north ?: 0.0),
            )
            if (pose == null) { anchor = null; head = null; return }
            if (!tracking) return
            val h = pose.predict(PREDICTION_SECONDS)
            head = h
            g.look(h, anchor ?: h.also { anchor = it })
        }
    }

    /** Reads motion data only while it is used, which leaves the connection free for the recorder. */
    private fun updateTracking() {
        val wanted = (tracking || hudOn || gestures) && started
        if (wanted && reader == null) {
            reader = MotionReader(getSystemService(ConnectivityManager::class.java)) { runOnUiThread { onGesture(it) } }
            anchor = null
            Choreographer.getInstance().postFrameCallback(frame)
        } else if (!wanted && reader != null) {
            reader?.stop()
            reader = null
            head = null
            Choreographer.getInstance().removeFrameCallback(frame)
        }
        if (!tracking) { head = null; glasses?.look(Quat.IDENTITY, Quat.IDENTITY) }
        ui.track.setText(if (tracking) R.string.track_on else R.string.track_off)
        ui.gestures.setText(if (gestures) R.string.gestures_on else R.string.gestures_off)
    }

    private fun showWalk(w: Walk?) {
        walk = w
        hud?.setWalk(w)
        val g = w?.guide
        ui.walkStatus.text = when {
            w == null -> getString(R.string.walk_none)
            w.notice != null -> "${w.destination.name}\n${w.notice}"
            g == null -> w.destination.name
            g.arrived -> "${w.destination.name}\n${getString(R.string.walk_arrived)}"
            else -> "${w.destination.name}\n${distanceText(g.remaining)}"
        }
        ui.walkStop.isEnabled = w != null
    }

    private fun findDestination() {
        val text = ui.destination.text.toString()
        if (text.isBlank()) return
        hideKeyboard()
        ui.walkStatus.setText(R.string.walk_searching)
        directions.search(text) { found ->
            showWalk(walk)
            when {
                found == null -> toast("The search did not work. Check the internet connection.")
                found.isEmpty() -> toast("Nothing found for \"$text\"")
                found.size == 1 -> directions.start(found[0])
                else -> AlertDialog.Builder(this).setTitle(R.string.walk_choose)
                    .setItems(found.map { it.name }.toTypedArray()) { _, i -> directions.start(found[i]) }
                    .show()
            }
        }
    }

    /** The HUD has no pages, so gestures do nothing there. */
    private fun onGesture(gesture: HeadGesture) {
        val g = glasses ?: return
        if (!gestures || !started || hudOn || message != null) return
        g.showNote(when (gesture) {
            HeadGesture.FLICK_LEFT -> if (g.goBack()) R.string.gesture_back else R.string.gesture_no_back
            HeadGesture.FLICK_RIGHT -> if (g.goForward()) R.string.gesture_forward else R.string.gesture_no_forward
            HeadGesture.DOUBLE_NOD -> { openPage(HOME_PAGE); R.string.gesture_home }
        })
    }

    private fun showPois() {
        val here = place
        if (poisOn && hudOn && started && here != null) nearby.onPlace(here)
        val found = nearby.pois
        val seen = if (poisOn && here != null && found != null) seenFrom(here, found, removedPois) else emptyList()
        hud?.setPois(seen)
        ui.poiPad.visibility = if (poisOn) View.VISIBLE else View.GONE
        ui.pois.text = when {
            !poisOn -> getString(R.string.pois_off)
            nearby.failed -> getString(R.string.pois_failed)
            found == null || here == null -> getString(R.string.pois_searching)
            else -> getString(R.string.pois_on, seen.size)
        }
    }

    /** Location and health are read only while the HUD is on and this screen is open. */
    private fun updateHud() {
        hud = glasses?.setHud(hudOn)
        hud?.setCurve(curve)
        hud?.setStatus(hudStatus)
        place?.let { hud?.setPlace(it) }
        hud?.setWalk(walk)
        showPois()
        if (hudOn) player.pause()
        ui.windowControls.visibility = if (hudOn) View.GONE else View.VISIBLE
        ui.hudControls.visibility = if (hudOn) View.VISIBLE else View.GONE
        ui.reset.visibility = ui.windowControls.visibility
        ui.sky.visibility = ui.hudControls.visibility
        ui.sky.setText(if (skyOn) R.string.sky_on else R.string.sky_off)
        ui.skyPad.visibility = if (skyOn) View.VISIBLE else View.GONE
        ui.hud.setText(if (hudOn) R.string.hud_on else R.string.hud_off)
        ui.root.removeCallbacks(statusTimer)
        if (hudOn && started) statusTimer.run()
        ui.root.removeCallbacks(songTimer)
        if (hudOn && started) songTimer.run()
        ui.music.visibility = if (NowPlaying.isAllowed(this)) View.GONE else View.VISIBLE
        updateLocation()
    }

    private fun updateLocation() {
        val manager = getSystemService(LocationManager::class.java)
        manager.removeUpdates(locationListener)
        if (!hudOn || !started) { directions.forgetPlace(); return }
        val precise = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val rough = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!precise && !rough) return
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .firstOrNull { manager.hasProvider(it) } ?: return
        manager.getLastKnownLocation(provider)?.let(locationListener::onLocationChanged)
        val request = LocationRequest.Builder(2000)
            .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
            .setMinUpdateDistanceMeters(3f)
            .build()
        manager.requestLocationUpdates(provider, request, mainExecutor, locationListener)
    }

    private fun refreshStatus() {
        fun set(s: HudStatus) { hudStatus = s; hud?.setStatus(s) }
        set(hudStatus.copy(battery = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)))
        HealthReader.read(this, { set(hudStatus.copy(heart = it)) }, { set(hudStatus.copy(steps = it)) })
    }

    private fun toggleHud() {
        hudOn = !hudOn
        getSharedPreferences("windows", MODE_PRIVATE).edit().putBoolean("hud", hudOn).apply()
        updateTracking()
        updateHud()
        if (hudOn) askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    override fun onStart() {
        super.onStart()
        started = true
        updateTracking()
        updateHud()
    }

    override fun onStop() {
        started = false
        updateTracking()
        updateHud()
        getSharedPreferences("windows", MODE_PRIVATE).edit().putString("list", saveWindows(windows)).putInt("curve", curve).apply()
        super.onStop()
    }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            windows.forEachIndexed { i, w -> w.video = w.video && glasses != null || i == active && glasses == null }
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            glasses?.showVideo()
            player.playWhenReady = glasses != null
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = connect()
        override fun onDisplayChanged(displayId: Int) { if (glasses == null) connect() else showStatus() }
        override fun onDisplayRemoved(displayId: Int) {
            if (glasses?.display?.displayId == displayId) { disconnect(); connect() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        ui.root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout(),
            )
            v.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsets.CONSUMED
        }
        // Locking the phone would end the session on the glasses.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player = ExoPlayer.Builder(this).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = toast("Can't play this video: ${error.errorCodeName}")
        })
        windows = loadWindows(getSharedPreferences("windows", MODE_PRIVATE).getString("list", null)).toMutableList()
        hudOn = getSharedPreferences("windows", MODE_PRIVATE).getBoolean("hud", false)
        skyOn = getSharedPreferences("windows", MODE_PRIVATE).getBoolean("sky", false)
        poisOn = getSharedPreferences("windows", MODE_PRIVATE).getBoolean("pois", false)
        nearby = Nearby(::showPois)
        curve = getSharedPreferences("windows", MODE_PRIVATE).getInt("curve", curve)
        gestures = getSharedPreferences("windows", MODE_PRIVATE).getBoolean("gestures", true)
        directions = WalkingDirections(applicationContext, ::showWalk)
        setUpControls()
        setUpTrackpad()
        setUpSky()
        setUpPoiPad()
        setUpMusicPad()
        activate(0)
        displays = getSystemService(DisplayManager::class.java)
        current = this
        displays.registerDisplayListener(displayListener, null)
        connect()
    }

    private fun connect() {
        if (glasses == null) findGlasses(displays)?.let { display ->
            val p = GlassesPresentation(this, display, player, windows, ::activate)
            try {
                p.show()
                glasses = p
                p.setOnDismissListener { if (glasses === p) disconnect() }
                p.showMessage(message)
                p.addMissingWindows()
                p.activate(active)
                updateHud()
            } catch (e: WindowManager.InvalidDisplayException) {
                toast("The glasses display is not ready: ${e.message}")
            }
        }
        showStatus()
    }

    private fun disconnect() {
        val p = glasses ?: return
        glasses = null
        hud = null
        player.pause()
        p.release()
        showStatus()
    }

    private fun showStatus() {
        val d = glasses?.display
        ui.status.text = if (d == null) "No glasses display. Plug in the glasses by USB-C."
        else d.mode.let { "Connected: ${d.name}, ${it.physicalWidth}x${it.physicalHeight} at ${it.refreshRate.toInt()} Hz" }
    }

    private fun setUpControls() {
        ui.go.setOnClickListener { openTypedUrl() }
        ui.url.setOnEditorActionListener { _, action, key ->
            // The keyboard app sends "go"; a physical Enter key can arrive as a plain key press.
            val enter = key?.keyCode == KeyEvent.KEYCODE_ENTER && key.action == KeyEvent.ACTION_DOWN
            (action == EditorInfo.IME_ACTION_GO || enter).also { if (it) openTypedUrl() }
        }
        ui.back.setOnClickListener { glasses?.goBack() }
        ui.send.setOnClickListener {
            glasses?.typeText(ui.text.text.toString())
            ui.text.text.clear()
            hideKeyboard()
        }
        ui.enter.setOnClickListener { glasses?.pressEnter() }
        ui.openVideo.setOnClickListener { pickVideo.launch(arrayOf("video/*")) }
        ui.playPause.setOnClickListener { if (player.isPlaying) player.pause() else player.play() }
        ui.rewind.setOnClickListener { player.seekTo(maxOf(0, player.currentPosition - 10_000)) }
        ui.forward.setOnClickListener { player.seekTo(player.currentPosition + 10_000) }
        ui.diagnostics.setOnClickListener { startActivity(Intent(this, DiagnosticsActivity::class.java)) }
        ui.track.setOnClickListener { tracking = !tracking; anchor = null; updateTracking() }
        ui.gestures.setOnClickListener {
            gestures = !gestures
            getSharedPreferences("windows", MODE_PRIVATE).edit().putBoolean("gestures", gestures).apply()
            updateTracking()
            if (gestures) {
                glasses?.showNote(R.string.gestures_help, HELP_MILLIS) ?: toast(getString(R.string.gestures_help))
            }
        }
        ui.hud.setOnClickListener { toggleHud() }
        ui.music.setOnClickListener {
            AlertDialog.Builder(this).setTitle(R.string.music_allow).setMessage(R.string.music_why)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.music_open) { _, _ ->
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, NowPlaying.component(this).flattenToString()))
                }
                .show()
        }
        ui.pois.setOnClickListener {
            poisOn = !poisOn
            removedPois.clear()
            getSharedPreferences("windows", MODE_PRIVATE).edit().putBoolean("pois", poisOn).apply()
            showPois()
        }
        ui.walk.setOnClickListener { findDestination() }
        ui.destination.setOnEditorActionListener { _, action, key ->
            val enter = key?.keyCode == KeyEvent.KEYCODE_ENTER && key.action == KeyEvent.ACTION_DOWN
            (action == EditorInfo.IME_ACTION_GO || enter).also { if (it) findDestination() }
        }
        ui.walkStop.setOnClickListener { directions.stop() }
        ui.credit.movementMethod = LinkMovementMethod.getInstance()
        showWalk(null)
        ui.recenter.setOnClickListener { anchor = null }
        ui.moveHere.setOnClickListener { moveHere() }
        ui.windowNext.setOnClickListener { activate((active + 1) % windows.size) }
        ui.windowAdd.setOnClickListener { addWindow() }
        ui.windowClose.setOnClickListener { closeWindow() }
        ui.dim.setOnClickListener {
            dimmed = !dimmed
            window.attributes = window.attributes.apply {
                screenBrightness = if (dimmed) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }

        ui.size.max = 100
        ui.horizontal.max = 2 * MAX_YAW
        ui.vertical.max = 2 * MAX_PITCH
        onSlide(ui.size) { windows[active].size = it }
        onSlide(ui.horizontal) { windows[active].yaw = it - MAX_YAW }
        onSlide(ui.vertical) { windows[active].pitch = MAX_PITCH - it }
        onSlide(ui.windowCurve) { windows[active].curve = it }
        // Bending needs a graphics feature that came with Android 13.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ui.curveControls.visibility = View.VISIBLE
            ui.windowCurveControls.visibility = View.VISIBLE
        }
        ui.curve.progress = curve
        onSlide(ui.curve) { curve = it; hud?.setCurve(it) }
        ui.reset.setOnClickListener { windows[active].resetPlace(); placeActive() }
    }

    private fun onSlide(bar: SeekBar, change: (Int) -> Unit) =
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) { change(value); glasses?.place(active) }
            }
            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = Unit
        })

    /** Makes a window the one the trackpad and buttons control. */
    private fun activate(index: Int) {
        active = index
        glasses?.activate(index)
        showActive()
    }

    private fun showActive() {
        val w = windows[active]
        ui.windowNext.text = getString(R.string.window_n, active + 1, windows.size)
        ui.windowAdd.isEnabled = freeSlot(windows) != null
        ui.windowClose.isEnabled = windows.size > 1
        ui.url.setText(if (w.video) "" else w.url)
        ui.size.progress = w.size
        ui.horizontal.progress = w.yaw + MAX_YAW
        ui.vertical.progress = MAX_PITCH - w.pitch
        ui.windowCurve.progress = w.curve
    }

    private fun placeActive() {
        glasses?.place(active)
        showActive()
    }

    private fun addWindow() {
        windows += WindowState(HOME_PAGE, freeSlot(windows) ?: return)
        glasses?.addMissingWindows()
        activate(windows.lastIndex)
        // Side windows are outside the view until the user can turn towards them.
        if (!tracking) { tracking = true; anchor = null; updateTracking() }
    }

    private fun closeWindow() {
        if (windows.size == 1) return
        if (windows[active].video) player.stop()
        windows.removeAt(active)
        glasses?.removeWindow(active)
        activate(minOf(active, windows.lastIndex))
    }

    /** Puts the active window where the user is looking. */
    private fun moveHere() {
        val h = head
        val a = anchor
        val (yaw, pitch) = if (h != null && a != null) lookDirection(h, a) else 0 to 0
        windows[active].yaw = yaw.coerceIn(-MAX_YAW, MAX_YAW)
        windows[active].pitch = pitch.coerceIn(-MAX_PITCH, MAX_PITCH)
        placeActive()
    }

    private fun openTypedUrl() {
        hideKeyboard()
        openPage(if (ui.url.text.isBlank()) HOME_PAGE else toUrl(ui.url.text.toString()))
    }

    private fun openPage(url: String) {
        val w = windows[active]
        if (w.video) player.pause()
        w.video = false
        w.url = url
        ui.url.setText(url)
        glasses?.showWeb(url) ?: toast("The page will open when the glasses are connected")
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setUpTrackpad() {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var lastX = 0f
        var lastY = 0f
        var startX = 0f
        var startY = 0f
        var isTap = false
        var isSwipe = false
        // Holding still on a letter key starts a swiped word.
        val startSwipe = Runnable { if (isTap) isSwipe = glasses?.beginSwipe() == true }
        // Starts once a press is too long for a tap, and stops when the finger lifts or moves away.
        val hold = object : Runnable {
            override fun run() {
                if (isTap && glasses?.repeatKey() == true) ui.trackpad.postDelayed(this, REPEAT_MILLIS)
            }
        }
        fun stopTimers() {
            ui.trackpad.removeCallbacks(hold)
            ui.trackpad.removeCallbacks(startSwipe)
        }
        fun cancelSwipe() {
            if (isSwipe) glasses?.cancelSwipe()
            isSwipe = false
        }
        ui.trackpad.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = e.x; startY = e.y; lastX = e.x; lastY = e.y; isTap = true
                    isSwipe = false
                    v.postDelayed(startSwipe, SWIPE_HOLD_MILLIS)
                    v.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_POINTER_DOWN -> { isTap = false; cancelSwipe() }
                // Ignore the jump when one of two fingers lifts.
                MotionEvent.ACTION_POINTER_UP -> {
                    val remaining = if (e.actionIndex == 0) 1 else 0
                    lastX = e.getX(remaining); lastY = e.getY(remaining)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot(e.x - startX, e.y - startY) > slop) isTap = false
                    if (e.pointerCount > 1) glasses?.scroll((e.y - lastY) / 40f)
                    else if (isSwipe) { if (!isTap) glasses?.swipeBy(e.x - lastX, e.y - lastY) }
                    else if (!isTap) glasses?.moveCursor((e.x - lastX) * 1.5f, (e.y - lastY) * 1.5f)
                    lastX = e.x; lastY = e.y
                }
                MotionEvent.ACTION_CANCEL -> { stopTimers(); cancelSwipe() }
                MotionEvent.ACTION_UP -> {
                    stopTimers()
                    if (isSwipe && !isTap) glasses?.endSwipe()
                    else if (isSwipe) { cancelSwipe(); glasses?.click() }
                    else if (isTap && e.eventTime - e.downTime < ViewConfiguration.getLongPressTimeout()) glasses?.click()
                }
            }
            true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setUpSky() {
        ui.sky.setOnClickListener {
            skyOn = !skyOn
            getSharedPreferences("windows", MODE_PRIVATE).edit().putBoolean("sky", skyOn).apply()
            updateHud()
        }
        val drag = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onScroll(first: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
                skyRight -= dx * SKY_DEGREES_PER_PIXEL
                skyDown = (skyDown - dy * SKY_DEGREES_PER_PIXEL).coerceIn(-30.0, 30.0)
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                skyRight = 0.0
                skyDown = 0.0
                return true
            }
        })
        ui.skyPad.setOnTouchListener { _, e -> drag.onTouchEvent(e) }
    }

    /** Sliding left or right highlights a place on the glasses; a tap starts walking directions to it, a double tap removes it. */
    @SuppressLint("ClickableViewAccessibility")
    private fun setUpPoiPad() {
        val stepPixels = POI_STEP_DP * resources.displayMetrics.density
        var slid = 0f
        fun select(step: Int) {
            val poi = hud?.selectPoi(step)
            ui.poiPad.text = if (poi == null) getString(R.string.poi_none)
            else getString(R.string.poi_selected, poi.name, distanceText(poi.metres))
            ui.root.removeCallbacks(endSelection)
            ui.root.postDelayed(endSelection, SELECTION_MILLIS)
        }
        val touch = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { slid = 0f; return true }
            override fun onScroll(first: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
                slid -= dx
                val steps = (slid / stepPixels).toInt()
                if (steps != 0) { slid -= steps * stepPixels; select(steps) }
                return true
            }
            // Waits until it cannot become a double tap.
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val poi = hud?.selectedPoi()
                if (poi == null) { select(0); return true }
                ui.root.removeCallbacks(endSelection)
                endSelection.run()
                directions.start(Destination(poi.name, poi.place))
                return true
            }
            /** Removes the highlighted place, or without one the place the user is walking to. */
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val poi = hud?.selectedPoi()
                if (poi == null) { directions.stop(); return true }
                removedPois += poi.name
                hud?.clearSelection()
                showPois()
                ui.poiPad.text = getString(R.string.poi_removed, poi.name)
                ui.root.removeCallbacks(endSelection)
                ui.root.postDelayed(endSelection, SELECTION_MILLIS)
                return true
            }
        })
        touch.setIsLongpressEnabled(false)
        ui.poiPad.setOnTouchListener { _, e -> touch.onTouchEvent(e) }
    }

    private fun showMusic() {
        val music = NowPlaying.find(this)
        hud?.setSong(music?.let(NowPlaying::song), music != null && NowPlaying.isPlaying(music))
        ui.musicPad.visibility = if (music == null) View.GONE else View.VISIBLE
    }

    private fun press(button: MusicButton) {
        val music = NowPlaying.find(this) ?: return
        val controls = music.transportControls
        when (button) {
            MusicButton.PREVIOUS -> controls.skipToPrevious()
            MusicButton.PLAY_PAUSE -> if (NowPlaying.isPlaying(music)) controls.pause() else controls.play()
            MusicButton.NEXT -> controls.skipToNext()
            MusicButton.QUIETER -> music.adjustVolume(AudioManager.ADJUST_LOWER, 0)
            MusicButton.LOUDER -> music.adjustVolume(AudioManager.ADJUST_RAISE, 0)
        }
        ui.root.removeCallbacks(songTimer)
        ui.root.postDelayed(songTimer, SONG_CHANGE_MILLIS)
    }

    /** Moves the dot on the HUD; a tap presses the music button under it. The pad itself is blank. */
    @SuppressLint("ClickableViewAccessibility")
    private fun setUpMusicPad() {
        val touch = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onScroll(first: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
                hud?.moveCursor(-dx * 1.5f, -dy * 1.5f)
                return true
            }
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                hud?.click()?.let(::press)
                return true
            }
        })
        touch.setIsLongpressEnabled(false)
        touch.setOnDoubleTapListener(null) // or every second of several quick taps would be lost
        ui.musicPad.setOnTouchListener { _, e -> touch.onTouchEvent(e) }
    }

    private fun hideKeyboard() {
        window.insetsController?.hide(WindowInsets.Type.ime())
        ui.root.requestFocus()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        if (current === this) current = null
        displays.unregisterDisplayListener(displayListener)
        directions.release()
        nearby.release()
        disconnect()
        player.release()
        ui.root.removeCallbacks(endSelection)
        super.onDestroy()
    }

    companion object {
        private const val PREDICTION_SECONDS = 0.025
        private const val SWIPE_HOLD_MILLIS = 250L
        private const val HELP_MILLIS = 10_000L
        private const val SKY_DEGREES_PER_PIXEL = 0.03
        private const val POI_STEP_DP = 40
        private const val SELECTION_MILLIS = 15_000L
        private const val SONG_MILLIS = 2000L
        private const val SONG_CHANGE_MILLIS = 400L // players need a moment to react
        private const val REPEAT_MILLIS = 80L
        private const val FRESH_NANOS = 60_000_000_000L
        private const val STATUS_MILLIS = 60_000L
        private var current: MainActivity? = null
        private var message: String? = null

        /** Shows text on the glasses from any screen of the app; null removes it. */
        fun showMessage(text: String?) {
            message = text
            current?.glasses?.showMessage(text)
        }
    }
}

fun findGlasses(displays: DisplayManager): Display? =
    displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
        ?: displays.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
