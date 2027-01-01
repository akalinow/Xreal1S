package com.virtualscreen.glasses

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Null means the value is not known. */
data class HudStatus(val heart: HeartRate? = null, val steps: Long? = null, val battery: Int? = null)

data class Place(val latitude: Double, val longitude: Double)

/** Metres east and south of [from]; accurate enough for the few hundred metres on a minimap. */
fun metresBetween(from: Place, to: Place): Pair<Double, Double> {
    val perDegree = 111_320.0
    return (to.longitude - from.longitude) * perDegree * cos(from.latitude * PI / 180) to
        (from.latitude - to.latitude) * perDegree
}

fun metresPerMapPixel(latitude: Double, zoom: Int) = 156_543.03 * cos(latitude * PI / 180) / 2.0.pow(zoom)

fun mapUrl(p: Place) =
    String.format(Locale.US, "https://maps.google.com/maps?ll=%.6f,%.6f&z=%d&output=embed", p.latitude, p.longitude, MAP_ZOOM)

const val MAP_ZOOM = 17
private const val RELOAD_METRES = 25.0
private const val RELOAD_MILLIS = 5000L
private const val CURSOR_MILLIS = 8000L // how long the dot stays after the last touch
private const val ROUTE_METRES = 400.0 // more than the minimap shows

/** Game-style display fixed to the glasses: clock and directions top left, compass at the top, minimap top right, status on the right. */
@SuppressLint("ViewConstructor")
class Hud(context: Context) : FrameLayout(context) {
    private val map = WebView(context)
    private val drawing = HudDrawing(context)
    private val sky = SkyDrawing(context)
    private val curved = FrameLayout(context) // everything but the sky, which must stay on the real stars
    private var curve = Curve(0)
    private var mapCentre: Place? = null
    private var loadedAt = 0L
    private var pageReady = false
    private var drawnRoute: Route? = null
    private var drawnCentre: Place? = null

    init {
        @SuppressLint("SetJavaScriptEnabled")
        map.settings.javaScriptEnabled = true
        map.settings.allowFileAccess = false
        map.settings.allowContentAccess = false
        map.setBackgroundColor(Color.BLACK)
        map.webViewClient = object : WebViewClient() {
            // The map lives in a frame; never let the page itself go anywhere.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame

            override fun onPageFinished(view: WebView, url: String) {
                pageReady = true
                loadMap()
            }
        }
        map.loadDataWithBaseURL("https://hud.invalid/", PAGE, "text/html", "utf-8", null)
        map.visibility = View.INVISIBLE
        map.isFocusable = false // or a button on the map could be drawn as selected
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        curved.addView(map, LayoutParams(0, 0))
        curved.addView(drawing, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(sky, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(curved, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val box = mapBox(w, h)
        map.layoutParams = LayoutParams(box.width().toInt(), box.height().toInt()).apply {
            leftMargin = box.left.toInt()
            topMargin = box.top.toInt()
        }
        post { map.requestLayout() }
        bend()
    }

    /** From 0, flat, to 100. */
    fun setCurve(percent: Int) {
        curve = Curve(percent)
        bend()
    }

    private fun bend() {
        if (width == 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        sky.curve = curve
        sky.invalidate()
        curved.setRenderEffect(if (curve.edge == 0.0) null else {
            val shader = RuntimeShader(Curve.SHADER)
            shader.setFloatUniform("size", width.toFloat(), height.toFloat())
            shader.setFloatUniform("edge", curve.edge.toFloat())
            RenderEffect.createRuntimeShaderEffect(shader, "content")
        })
    }

    fun setHeading(degrees: Float?) = drawing.setHeading(degrees)

    /** Draws the stars for a head pointing this way; null removes them. See [SkyView] for [north]. */
    fun setSky(head: Quat?, north: Double) = sky.point(head, north)

    fun setStatus(status: HudStatus) {
        drawing.status = status
        drawing.invalidate()
    }

    /** Moves the arrow, and loads a new map once the user has walked far enough. */
    fun setPlace(p: Place) {
        val now = SystemClock.elapsedRealtime()
        val moved = mapCentre?.let { metresBetween(it, p) }
        if (moved == null || hypot(moved.first, moved.second) > RELOAD_METRES && now - loadedAt > RELOAD_MILLIS) {
            mapCentre = p
            loadedAt = now
            map.visibility = View.VISIBLE
            loadMap()
        }
        val (east, south) = metresBetween(mapCentre!!, p)
        val perPixel = metresPerMapPixel(p.latitude, MAP_ZOOM) / resources.displayMetrics.density
        drawing.setArrow((east / perPixel).toFloat(), (south / perPixel).toFloat())
        drawing.place = p
        sky.place = p
        drawRoute()
    }

    /** Shows directions; null removes them. */
    fun setWalk(walk: Walk?) {
        drawing.walk = walk
        sky.hasWalk = walk != null
        drawing.invalidate()
        drawRoute()
    }

    /** Shows arrows to these places under the compass, the first ones first; empty removes them. */
    fun setPois(pois: List<SeenPoi>) {
        drawing.pois = pois
        drawing.invalidate()
        sky.hasPois = pois.isNotEmpty()
    }

    /** Highlights a place shown under the compass and returns it; null if none is shown. See [stepSelection]. */
    fun selectPoi(step: Int): SeenPoi? {
        val name = stepSelection(drawing.shownPois.map { it.first.name to it.second }, drawing.selectedPoi, step)
        drawing.selectedPoi = name
        drawing.invalidate()
        return drawing.shownPois.firstOrNull { it.first.name == name }?.first
    }

    /** The highlighted place, if it is still in view. */
    fun selectedPoi() = drawing.shownPois.firstOrNull { it.first.name == drawing.selectedPoi }?.first

    fun clearSelection() {
        drawing.selectedPoi = null
        drawing.invalidate()
    }

    /** Shows the song to the right of the status, or only the icon if it is paused; null removes it. */
    fun setSong(song: Song?, isPlaying: Boolean) {
        if (song == drawing.song && isPlaying == drawing.isPlaying) return
        drawing.song = song
        drawing.isPlaying = isPlaying
        if (song == null) hideCursor.run()
        musicChanged()
    }

    private val hideCursor = Runnable {
        drawing.hideCursor()
        musicChanged()
    }

    private fun musicChanged() {
        drawing.invalidate()
        sky.musicUnits = drawing.musicUnits()
    }

    private fun keepCursor() {
        removeCallbacks(hideCursor)
        postDelayed(hideCursor, CURSOR_MILLIS)
    }

    /** Moves the dot that presses the music buttons. They open when it reaches the music. */
    fun moveCursor(dx: Float, dy: Float) {
        keepCursor()
        drawing.moveCursor(dx, dy)
        musicChanged()
    }

    /** Presses what is under the dot. While the dot is hidden, only shows it, so nothing is pressed unseen. */
    fun click(): MusicButton? {
        keepCursor()
        return drawing.click().also { musicChanged() }
    }

    /** Prepares the part of the route around the minimap; only when the route or the map changed. */
    private fun drawRoute() {
        val route = drawing.walk?.route
        val centre = mapCentre
        if (route === drawnRoute && centre == drawnCentre) return
        drawnRoute = route
        drawnCentre = centre
        drawing.route.rewind()
        if (route == null || centre == null) return
        val perPixel = metresPerMapPixel(centre.latitude, MAP_ZOOM) / resources.displayMetrics.density
        fun pixel(p: Place) = metresBetween(centre, p).let { (it.first / perPixel).toFloat() to (it.second / perPixel).toFloat() }
        for (i in 1 until route.points.size) {
            val a = route.points[i - 1]
            val b = route.points[i]
            if (nearestOnLine(centre, a, b).second > ROUTE_METRES) continue
            pixel(a).let { (x, y) -> drawing.route.moveTo(x, y) }
            pixel(b).let { (x, y) -> drawing.route.lineTo(x, y) }
        }
    }

    /** The first location can arrive before the page that shows the map is ready; then this runs again. */
    private fun loadMap() {
        val p = mapCentre ?: return
        if (pageReady) map.evaluateJavascript("show('${mapUrl(p)}')", null)
    }

    fun release() {
        curved.removeView(map)
        map.destroy()
    }

    private companion object {
        /** The new map loads underneath and replaces the old one when ready, so the minimap never flashes. */
        const val PAGE = """<!doctype html><meta name="viewport" content="width=device-width">
<style>body{margin:0;background:#000;overflow:hidden}iframe{position:absolute;border:0;width:100vw;height:100vh}</style>
<script>
function show(u){
  var f=document.createElement('iframe');f.src=u;
  f.onload=function(){setTimeout(function(){
    while(document.body.lastChild!==f)document.body.removeChild(document.body.lastChild)},1500)};
  document.body.insertBefore(f,document.body.firstChild);
}
</script><body>"""
    }
}

private fun mapBox(w: Int, h: Int): RectF {
    val side = h * 0.28f
    val margin = h * 0.03f
    return RectF(w - margin - side, margin, w - margin, margin + side)
}

private class HudDrawing(context: Context) : View(context) {
    var status = HudStatus()
    var walk: Walk? = null
    var place: Place? = null
    var pois = emptyList<SeenPoi>()
        set(value) { field = value; poiTexts.clear() }
    private val poiTexts = HashMap<SeenPoi, Pair<String, Float>>() // with half the width; measuring is slow
    var selectedPoi: String? = null
    val shownPois = mutableListOf<Pair<SeenPoi, Float>>() // with the distance right of the middle
    var song: Song? = null
    var isPlaying = false
    private var cursorX = -1f // not placed yet
    private var cursorY = 0f
    private var hasCursor = false
    private var isDotOnMusic = false // remembered while the dot is hidden, so that the buttons come back with it
    private val isMusicOpen get() = hasCursor && isDotOnMusic
    private var pressed: MusicButton? = null
    private val release = Runnable { pressed = null; invalidate() }
    private val taken = mutableListOf<RectF>()
    val route = Path()
    private var heading: Float? = null
    private var arrowX: Float? = null
    private var arrowY = 0f
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = ACCENT }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; isFakeBoldText = true }
    private val arrow = Path()
    private val heartIcon = context.getDrawable(R.drawable.ic_heart)!!
    private val stepsIcon = context.getDrawable(R.drawable.ic_steps)!!
    private val musicIcon = context.getDrawable(R.drawable.ic_music)!!
    private val previousIcon = context.getDrawable(R.drawable.ic_previous)!!
    private val playIcon = context.getDrawable(R.drawable.ic_play)!!
    private val pauseIcon = context.getDrawable(R.drawable.ic_pause)!!
    private val nextIcon = context.getDrawable(R.drawable.ic_next)!!
    private val quieterIcon = context.getDrawable(R.drawable.ic_quieter)!!
    private val louderIcon = context.getDrawable(R.drawable.ic_louder)!!
    private val artist = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.LTGRAY }
    private val batteryIcon = context.getDrawable(R.drawable.ic_battery)!!

    fun setHeading(degrees: Float?) {
        val old = heading
        if (old != null && degrees != null && abs(old - degrees) < 0.1f || old == degrees) return
        heading = degrees
        invalidate()
    }

    fun setArrow(x: Float, y: Float) {
        arrowX = x
        arrowY = y
        invalidate()
    }

    /** Redraws when the minute changes, so the clock is right even if nothing else moves. */
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 20)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val unit = height / 100f
        line.strokeWidth = unit * 0.3f
        drawClock(canvas, unit)
        drawCompass(canvas, unit)
        drawPois(canvas, unit)
        drawWalk(canvas, unit)
        drawMap(canvas, unit)
        drawStatus(canvas, unit)
        drawSong(canvas, unit)
        if (hasCursor) {
            fill.color = CURSOR
            canvas.drawCircle(cursorX, cursorY, unit * 0.8f, fill)
        }
    }

    fun moveCursor(dx: Float, dy: Float) {
        if (width == 0) return
        showCursor()
        cursorX = (cursorX + dx).coerceIn(0f, width - 1f)
        cursorY = (cursorY + dy).coerceIn(0f, height - 1f)
        openMusic()
    }

    fun click(): MusicButton? {
        if (width == 0) return null
        if (!hasCursor) { showCursor(); openMusic(); return null }
        if (!isMusicOpen) return null
        pressed = musicControls().at(cursorX, cursorY)
        removeCallbacks(release)
        postDelayed(release, 150)
        return pressed
    }

    fun hideCursor() {
        hasCursor = false
    }

    private fun showCursor() {
        if (cursorX < 0) { cursorX = width / 2f; cursorY = height / 2f }
        hasCursor = true
    }

    /** The music opens when the dot is on it, and closes when the dot leaves it. Right of it counts too, as there is nothing else. */
    private fun openMusic() {
        val c = musicControls()
        val map = mapBox(width, height)
        val bottom = height / 100f * musicUnits()
        isDotOnMusic = song != null && cursorX >= map.centerX() && cursorY >= c.top && cursorY < bottom
    }

    private fun musicControls() = mapBox(width, height).let { MusicControls(it.centerX() + height / 100f, it.right, height / 100f) }

    /** How far down the music reaches at most, in hundredths of the height. */
    fun musicUnits() = when {
        song == null -> 0
        isMusicOpen -> 79
        isPlaying -> 66
        else -> 48
    }

    private fun panel(canvas: Canvas, box: RectF, unit: Float) {
        fill.color = PANEL
        canvas.drawRoundRect(box, unit, unit, fill)
    }

    private fun drawCompass(canvas: Canvas, unit: Float) {
        val half = width * 0.21f
        val centre = width / 2f
        val box = RectF(centre - half, unit * 3, centre + half, unit * 11)
        panel(canvas, box, unit)
        label.textAlign = Paint.Align.CENTER
        val h = heading
        if (h == null) {
            label.textSize = unit * 3
            canvas.drawText(context.getString(R.string.hud_no_compass), centre, unit * 8, label)
            return
        }
        val perDegree = half / COMPASS_HALF_DEGREES
        canvas.save()
        canvas.clipRect(box)
        for (mark in 0 until 360 step 15) {
            val offset = wrapDegrees(mark - h + 180) - 180
            if (abs(offset) > COMPASS_HALF_DEGREES + 5) continue
            val x = centre + offset * perDegree
            val name = NAMES[mark]
            if (name != null) {
                label.textSize = unit * if (name.length == 1) 4 else 3
                label.color = if (mark == 0) NORTH else Color.WHITE
                canvas.drawText(name, x, unit * 7.5f, label)
            } else {
                line.color = Color.LTGRAY
                canvas.drawLine(x, unit * 5, x, unit * 7, line)
            }
        }
        canvas.restore()
        label.color = Color.WHITE
        line.color = ACCENT
        canvas.drawLine(centre, unit * 3, centre, unit * 4.5f, line)
        label.textSize = unit * 2.5f
        canvas.drawText("${h.roundToInt() % 360}°", centre, unit * 10.4f, label)
    }

    /** An arrow in the direction of each place, with its name and distance in the first row that has room. */
    private fun drawPois(canvas: Canvas, unit: Float) {
        // While the user is choosing, places stay where they are as long as they fit.
        val before = if (selectedPoi == null) emptySet() else shownPois.map { it.first.name }.toSet()
        val order = if (before.isEmpty()) pois else pois.associateBy { it.name }.let { all ->
            before.mapNotNull { all[it] } + pois.filter { it.name !in before }
        }
        shownPois.clear()
        val h = heading ?: return
        val half = width * 0.21f
        val top = unit * if (walk == null) 12 else 19 // the destination's marker goes in between
        val leftEnd = width * 0.29f - unit * 9
        val rightEnd = mapBox(width, height).left - unit
        label.textSize = unit * 2.5f
        label.textAlign = Paint.Align.CENTER
        taken.clear()
        for (poi in order) {
            val offset = wrapDegrees(poi.bearing - h + 180) - 180
            if (abs(offset) > COMPASS_HALF_DEGREES) continue
            val x = width / 2f + offset / COMPASS_HALF_DEGREES * half
            val (text, wide) = poiTexts.getOrPut(poi) {
                val name = TextUtils.ellipsize(poi.name, label, unit * 26, TextUtils.TruncateAt.END)
                val text = "$name  ${distanceText(poi.metres)}"
                text to label.measureText(text) / 2 + unit
            }
            val middle = x.coerceIn(leftEnd + wide, rightEnd - wide)
            for (row in 0 until POI_ROWS) {
                val y = top + unit * (2.6f + row * 4)
                val box = RectF(middle - wide, y, middle + wide, y + unit * 3.5f)
                // The arrow and the line down to the name may not cross other names either.
                val stem = RectF(x - unit, top, x + unit, y)
                if (taken.any { RectF.intersects(it, box) || RectF.intersects(it, stem) }) continue
                taken += box
                taken += stem
                val isSelected = poi.name == selectedPoi
                line.color = if (isSelected) GOAL else POI
                line.strokeWidth = unit * 0.2f
                canvas.drawLine(x, top + unit * 1.5f, x, y, line)
                line.strokeWidth = unit * 0.3f
                pointer(canvas, x, top + unit, 0f, unit, line.color)
                panel(canvas, box, unit)
                if (isSelected) canvas.drawRoundRect(box, unit, unit, fill.apply { color = GOAL })
                label.color = if (isSelected) Color.BLACK else Color.WHITE
                canvas.drawText(text, middle, y + unit * 2.6f, label)
                shownPois += poi to x - width / 2f
                break
            }
            if (shownPois.size == MAX_POIS) break
        }
    }

    /** On the compass, green points the way to walk now and yellow marks the destination. */
    private fun drawWalk(canvas: Canvas, unit: Float) {
        val w = walk ?: return
        val here = place
        val h = heading
        val guide = w.guide
        if (here != null && h != null) {
            val arrived = guide?.arrived == true
            if (guide != null && !arrived) mark(canvas, unit, bearing(here, guide.walkTo) - h) { x, side ->
                pointer(canvas, x, unit * 3.2f, if (side == 0) 180f else side * 90f, unit * 1.9f, GO)
            }
            mark(canvas, unit, bearing(here, w.destination.place) - h) { x, side ->
                pointer(canvas, x, unit * 13f, side * 90f, unit * 1.9f, GOAL)
                label.color = GOAL
                label.textSize = unit * 2.5f
                label.textAlign = Paint.Align.CENTER
                canvas.drawText(distanceText(distance(here, w.destination.place)), x, unit * 17.4f, label)
            }
        }
        canvas.save()
        canvas.translate(0f, unit * 10)
        drawNextTurn(canvas, unit, w)
        canvas.restore()
    }

    /** Calls [draw] with the place on the compass; side is -1 or 1 when it is past the left or right end. */
    private fun mark(canvas: Canvas, unit: Float, degrees: Float, draw: (Float, Int) -> Unit) {
        val half = width * 0.21f
        val offset = wrapDegrees(degrees + 180) - 180
        val side = if (offset < -COMPASS_HALF_DEGREES) -1 else if (offset > COMPASS_HALF_DEGREES) 1 else 0
        canvas.save()
        draw(width / 2f + if (side == 0) offset / COMPASS_HALF_DEGREES * half else side * (half + unit * 3), side)
        canvas.restore()
    }

    /** A triangle that points up when [turn] is 0. */
    private fun pointer(canvas: Canvas, x: Float, y: Float, turn: Float, size: Float, color: Int) {
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(turn)
        arrow.rewind()
        arrow.moveTo(0f, -size)
        arrow.lineTo(size, size * 0.8f)
        arrow.lineTo(-size, size * 0.8f)
        arrow.close()
        fill.color = color
        canvas.drawPath(arrow, fill)
        canvas.restore()
    }

    private fun drawClock(canvas: Canvas, unit: Float) {
        val time = DateFormat.getTimeFormat(context).format(Date())
        label.textAlign = Paint.Align.LEFT
        label.textSize = unit * 5.5f
        panel(canvas, RectF(unit * 3, unit * 3, unit * 7 + label.measureText(time), unit * 11), unit)
        label.color = Color.WHITE
        canvas.drawText(time, unit * 5, unit * 9, label)
    }

    /** The directions under the clock; ends before the space a marker needs beside the compass. */
    private fun drawNextTurn(canvas: Canvas, unit: Float, w: Walk) {
        val box = RectF(unit * 3, unit * 3, width * 0.29f - unit * 9.4f, unit * 25)
        panel(canvas, box, unit)
        val left = box.left + unit * 2
        val room = box.right - unit * 2 - left
        label.textAlign = Paint.Align.LEFT
        label.color = Color.WHITE
        val guide = w.guide
        if (guide == null || w.notice != null || guide.arrived) {
            label.textSize = unit * 3.5f
            val notice = w.notice ?: context.getString(R.string.walk_arrived)
            canvas.save()
            canvas.translate(left, unit * 5)
            StaticLayout.Builder.obtain(notice, 0, notice.length, label, room.toInt()).build().draw(canvas)
            canvas.restore()
            label.textSize = unit * 2.7f
            text(canvas, w.destination.name, left, unit * 22.5f, room)
            return
        }
        val turn = guide.turn
        drawTurnArrow(canvas, unit, box.left + unit * 7, unit * 9.5f, turn?.angle ?: 0)
        val beside = left + unit * 11
        label.textSize = unit * 5
        text(canvas, distanceText(guide.turnDistance), beside, unit * 9, room - unit * 11)
        label.textSize = unit * 3.5f
        val action = context.getString(if (turn == null) R.string.walk_destination else turnName(turn.angle))
        text(canvas, action, beside, unit * 13.5f, room - unit * 11)
        label.textSize = unit * 2.7f
        text(canvas, turn?.street?.ifEmpty { null } ?: w.destination.name, left, unit * 18.5f, room)
        label.color = GOAL
        val minutes = ceil(guide.remaining / METRES_PER_MINUTE).toInt()
        text(canvas, context.getString(R.string.walk_left, distanceText(guide.remaining), minutes), left, unit * 22.5f, room)
    }

    private fun text(canvas: Canvas, s: String, x: Float, y: Float, room: Float) =
        canvas.drawText(TextUtils.ellipsize(s, label, room, TextUtils.TruncateAt.END).toString(), x, y, label)

    private fun turnName(angle: Int) = when (angle) {
        45 -> R.string.turn_slight_right
        90 -> R.string.turn_right
        135 -> R.string.turn_sharp_right
        -45 -> R.string.turn_slight_left
        -90 -> R.string.turn_left
        -135 -> R.string.turn_sharp_left
        else -> R.string.turn_back
    }

    private fun drawTurnArrow(canvas: Canvas, unit: Float, x: Float, y: Float, angle: Int) {
        val a = angle * PI.toFloat() / 180
        val endX = x + sin(a) * unit * 3.4f
        val endY = y - cos(a) * unit * 3.4f
        line.color = GO
        line.strokeWidth = unit * 1.1f
        // Turning right round draws two lanes, otherwise the arrow would cover its own tail.
        val tail = if (angle == 180) x - unit * 2.4f else x
        arrow.rewind()
        arrow.moveTo(tail, y + unit * 4.5f)
        arrow.lineTo(tail, y)
        arrow.lineTo(x, y)
        arrow.lineTo(endX, endY)
        canvas.drawPath(arrow, line)
        line.strokeWidth = unit * 0.3f
        pointer(canvas, endX, endY, angle.toFloat(), unit * 1.9f, GO)
    }

    private fun drawMap(canvas: Canvas, unit: Float) {
        val box = mapBox(width, height)
        val x = arrowX
        if (x == null) {
            panel(canvas, box, unit)
            label.textAlign = Paint.Align.CENTER
            label.textSize = unit * 2.5f
            canvas.drawText(context.getString(R.string.hud_no_place), box.centerX(), box.centerY(), label)
        } else {
            canvas.save()
            canvas.clipRect(box)
            canvas.translate(box.centerX(), box.centerY())
            line.color = ROUTE
            line.strokeWidth = unit * 0.7f
            canvas.drawPath(route, line)
            line.strokeWidth = unit * 0.3f
            canvas.translate(x, arrowY)
            val h = heading
            fill.color = ME
            if (h == null) canvas.drawCircle(0f, 0f, unit, fill) else {
                canvas.rotate(h)
                arrow.rewind()
                arrow.moveTo(0f, -unit * 2.2f)
                arrow.lineTo(unit * 1.5f, unit * 1.6f)
                arrow.lineTo(0f, unit * 0.8f)
                arrow.lineTo(-unit * 1.5f, unit * 1.6f)
                arrow.close()
                canvas.drawPath(arrow, fill)
                line.color = Color.WHITE
                canvas.drawPath(arrow, line)
            }
            canvas.restore()
        }
        line.color = ACCENT
        canvas.drawRect(box, line)
    }

    private fun drawStatus(canvas: Canvas, unit: Float) {
        val s = status
        val isOld = s.heart != null && Duration.between(s.heart.at, Instant.now()) > HEART_IS_RECENT
        row(canvas, unit, 0, heartIcon, 2, s.heart?.bpm?.toString(), HEART, if (isOld) Color.GRAY else Color.WHITE)
        row(canvas, unit, 1, stepsIcon, 6, s.steps?.toString(), STEPS, Color.WHITE)
        row(canvas, unit, 2, batteryIcon, 7, s.battery?.toString(), if ((s.battery ?: 100) <= 15) HEART else POWER, Color.WHITE)
    }

    /** What is playing, under the right half of the map. */
    private fun drawSong(canvas: Canvas, unit: Float) {
        val s = song ?: return
        val map = mapBox(width, height)
        val left = map.centerX() + unit * 2
        val room = (map.right - left).toInt()
        label.textAlign = Paint.Align.LEFT
        label.color = Color.WHITE
        label.textSize = unit * 2.7f
        val controls = musicControls()
        val textTop = if (isMusicOpen) controls.bottom + unit * 0.5f else controls.iconBottom
        val hasText = isMusicOpen || isPlaying
        val title = lines(s.title, room, 3)
        // The artist is smaller, so it needs its own paint.
        artist.textSize = unit * 2.3f
        val by = if (s.artist.isBlank()) null else lines(s.artist, room, 2, artist)
        val bottom = if (hasText) textTop + title.height + (by?.height ?: 0) + unit else unit * 48
        panel(canvas, RectF(left - unit, unit * 42, map.right, bottom), unit)
        val side = unit * 4
        val x = left - side * 6 / 24
        musicIcon.setBounds(x.toInt(), (unit * 43).toInt(), (x + side).toInt(), (unit * 43 + side).toInt())
        musicIcon.setTint(if (isPlaying) ACCENT else Color.GRAY)
        musicIcon.draw(canvas)
        if (isMusicOpen) MusicButton.entries.forEach { drawButton(canvas, unit, it, controls.box(it)) }
        if (!hasText) return
        canvas.save()
        canvas.translate(left, textTop)
        title.draw(canvas)
        canvas.translate(0f, title.height.toFloat())
        by?.draw(canvas)
        canvas.restore()
    }

    private fun drawButton(canvas: Canvas, unit: Float, button: MusicButton, box: Box) {
        if (button == pressed || box.contains(cursorX, cursorY)) {
            fill.color = if (button == pressed) ACCENT else HOVER
            val gap = unit * 0.3f
            canvas.drawRoundRect(box.left + gap, box.top + gap, box.right - gap, box.bottom - gap, unit, unit, fill)
        }
        val icon = when (button) {
            MusicButton.PREVIOUS -> previousIcon
            MusicButton.PLAY_PAUSE -> if (isPlaying) pauseIcon else playIcon
            MusicButton.NEXT -> nextIcon
            MusicButton.QUIETER -> quieterIcon
            MusicButton.LOUDER -> louderIcon
        }
        val half = unit * 2
        val x = (box.left + box.right) / 2
        val y = (box.top + box.bottom) / 2
        icon.setBounds((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt())
        icon.setTint(Color.WHITE)
        icon.draw(canvas)
    }

    private fun lines(text: String, room: Int, most: Int, paint: TextPaint = label) =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, room)
            .setMaxLines(most).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build()

    /** [inset] is the empty space left of the picture in the icon, in 24ths of its size. */
    private fun row(canvas: Canvas, unit: Float, index: Int, icon: Drawable, inset: Int, value: String?, iconColor: Int, textColor: Int) {
        val map = mapBox(width, height)
        val top = unit * (42 + index * 7)
        // The icons line up with the left edge of the map; only the faint panel sticks out.
        val box = RectF(map.left - unit * 0.7f, top, map.centerX(), top + unit * 6)
        panel(canvas, box, unit)
        val side = unit * 4
        val x = map.left - side * inset / 24
        val y = box.centerY() - side / 2
        icon.setBounds(x.toInt(), y.toInt(), (x + side).toInt(), (y + side).toInt())
        icon.setTint(iconColor)
        icon.draw(canvas)
        val text = value ?: "--"
        val right = box.right - unit
        label.color = textColor
        label.textAlign = Paint.Align.RIGHT
        label.textSize = unit * 3.4f
        // Five-digit step counts need smaller text.
        val room = right - map.left - side - unit * 0.5f
        val wide = label.measureText(text)
        if (wide > room) label.textSize *= room / wide
        canvas.drawText(text, right, box.centerY() - (label.ascent() + label.descent()) / 2, label)
    }

    private companion object {
        const val COMPASS_HALF_DEGREES = 60f
        const val POI_ROWS = 3
        const val MAX_POIS = 6
        val POI = Color.rgb(255, 128, 171)
        val HEART_IS_RECENT: Duration = Duration.ofMinutes(30)
        val NAMES = mapOf(0 to "N", 45 to "NE", 90 to "E", 135 to "SE", 180 to "S", 225 to "SW", 270 to "W", 315 to "NW")
        val ACCENT = Color.rgb(77, 208, 225)
        val NORTH = Color.rgb(255, 82, 82)
        val HEART = Color.rgb(255, 82, 82)
        val STEPS = Color.rgb(105, 240, 174)
        val POWER = Color.rgb(255, 213, 79)
        val GO = Color.rgb(105, 240, 174)
        val GOAL = Color.rgb(255, 213, 79)
        val ROUTE = Color.rgb(213, 0, 249)
        const val METRES_PER_MINUTE = 75
        val ME = Color.rgb(41, 121, 255)
        val PANEL = Color.argb(150, 10, 16, 20)
        val CURSOR = Color.argb(130, 255, 255, 255)
        val HOVER = Color.argb(70, 255, 255, 255)
    }
}

/** Circles and names on the stars, planets and Moon, and the sketched constellations, in line with the real sky. */
private class SkyDrawing(context: Context) : View(context) {
    var place: Place? = null
    var hasWalk = false
    var hasPois = false
    var musicUnits = 0
    var curve = Curve(0)
    private var head: Quat? = null
    private var north = 0.0
    private val polish = Locale.getDefault().language == "pl"
    private val sky by lazy { context.assets.open("sky.txt").bufferedReader().useLines { SkyMap(it, polish) } }
    private var horizon: Horizon? = null
    private var horizonMillis = 0L
    private var dome = emptyList<List<Vec>>()
    private var moon = Vec(0.0, 0.0, 0.0)
    private var planets = emptyList<Pair<Planet, Vec>>()
    private val points = FloatArray(4)
    private val labels = mutableListOf<RectF>()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true }

    fun point(head: Quat?, north: Double) {
        if (head == null && this.head == null) return
        this.head = head
        this.north = north
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val unit = height / 100f
        val head = head ?: return
        val here = place ?: return
        val now = System.currentTimeMillis()
        val h = horizon?.takeIf { now - horizonMillis in 0..2000 } ?: Horizon(now, here).also {
            horizon = it
            horizonMillis = now
            dome = domeLines(it)
            moon = moonDirection(it)
            planets = Planet.entries.map { p -> p to p.direction(it) }
        }
        val view = SkyView(head, north, h, width, height)
        line.strokeWidth = unit * 0.2f
        dome.forEachIndexed { i, ring ->
            line.color = if (i == 0) HORIZON else DOME
            drawLine(canvas, view, ring)
        }
        line.color = SKETCH
        for (sketch in sky.sketches) drawLine(canvas, view, sketch)
        labels.clear()
        // Names keep clear of the boxes: clock and directions, compass, status and map.
        reserve(0f, 0f, width * 0.29f - unit * 9.4f, unit * if (hasWalk) 35 else 11)
        reserve(width * 0.29f, unit * 3, width * 0.71f, unit * if (!hasPois) 11 else if (hasWalk) 33 else 26)
        mapBox(width, height).let {
            reserve(it.left, unit * 42, if (musicUnits > 0) it.right else it.centerX(), unit * maxOf(62, musicUnits))
            reserve(it.left, it.top, it.right, it.bottom)
        }
        line.strokeWidth = unit * 0.3f
        circle(canvas, view, moon, if (polish) "Księżyc" else "Moon", unit * 2.6f, MOON, unit)
        for ((planet, at) in planets)
            circle(canvas, view, at, if (polish) planet.polish else planet.latin, unit * 1.9f, PLANET, unit)
        // Brighter stars get bigger circles.
        for (star in sky.stars)
            circle(canvas, view, star.at, star.name, unit * (1.9f - 0.3f * star.magnitude).coerceIn(1f, 2.2f), STAR, unit)
        for (c in sky.constellations) if (view.project(c.at, points) && isVisible(points))
            skyLabel(canvas, c.name, points[0], points[1], unit * 3, SKETCH_NAME, Paint.Align.CENTER)
    }

    private fun drawLine(canvas: Canvas, view: SkyView, through: List<Vec>) {
        for (i in 1 until through.size)
            if (view.project(through[i - 1], points) && view.project(through[i], points, 2)) canvas.drawLines(points, line)
    }

    private fun reserve(left: Float, top: Float, right: Float, bottom: Float) {
        val b = curve.bounds(left, top, right, bottom, width, height)
        labels += RectF(b[0], b[1], b[2], b[3])
    }

    private fun circle(canvas: Canvas, view: SkyView, at: Vec, name: String, radius: Float, color: Int, unit: Float) {
        if (!view.project(at, points) || !isVisible(points)) return
        line.color = color
        canvas.drawCircle(points[0], points[1], radius, line)
        skyLabel(canvas, name, points[0] + radius + unit * 0.6f, points[1] + unit * 0.8f, unit * 2.4f, color, Paint.Align.LEFT)
    }

    private fun isVisible(p: FloatArray) = p[0] in 0f..width.toFloat() && p[1] in 0f..height.toFloat()

    /** Writes a name unless it would cover another one. */
    private fun skyLabel(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align) {
        label.textSize = size
        label.textAlign = align
        label.color = color
        val wide = label.measureText(text)
        val left = if (align == Paint.Align.CENTER) x - wide / 2 else x
        val box = RectF(left, y - size, left + wide, y + size * 0.3f)
        if (labels.any { RectF.intersects(it, box) }) return
        labels += box
        canvas.drawText(text, x, y, label)
    }

    private companion object {
        val MOON = Color.WHITE
        val PLANET = Color.rgb(255, 171, 92)
        val STAR = Color.rgb(255, 241, 190)
        val DOME = Color.rgb(38, 68, 68)
        val HORIZON = Color.rgb(64, 116, 116)
        val SKETCH = Color.rgb(36, 56, 104)
        val SKETCH_NAME = Color.rgb(130, 165, 240)
    }
}
