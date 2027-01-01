package com.virtualscreen.glasses

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What a window shows and where it is. Angles are degrees from straight ahead: right and up are positive. */
class WindowState(
    var url: String,
    val homeYaw: Int,
    var yaw: Int = homeYaw,
    var pitch: Int = 0,
    /** 0..100, from a quarter of the view to all of it. */
    var size: Int = 100,
    var video: Boolean = false,
    /** 0..100, see [WindowCurve]. */
    var curve: Int = WindowCurve.DEFAULT_PERCENT,
) {
    fun resetPlace() { yaw = homeYaw; pitch = 0; size = 100; curve = WindowCurve.DEFAULT_PERCENT }
}

const val MAX_YAW = 90
const val MAX_PITCH = 45
const val HOME_PAGE = "https://www.google.com"

/** Centre, right, left. A full-size window is 45 degrees wide, so these sit side by side. */
val WINDOW_SLOTS = listOf(0, 48, -48)

fun freeSlot(windows: List<WindowState>): Int? = WINDOW_SLOTS.firstOrNull { slot -> windows.none { it.homeYaw == slot } }

/** The next window in the given direction (+1 right, -1 left), or null at the end. */
fun neighbour(windows: List<WindowState>, active: Int, direction: Int): Int? {
    val order = windows.indices.sortedBy { windows[it].yaw }
    return order.getOrNull(order.indexOf(active) + direction)
}

fun saveWindows(windows: List<WindowState>): String = JSONArray(windows.map {
    JSONObject().put("url", it.url).put("home", it.homeYaw).put("yaw", it.yaw).put("pitch", it.pitch).put("size", it.size)
        .put("curve", it.curve)
}).toString()

/** Videos are not remembered, so their windows come back with the last web page. */
fun loadWindows(json: String?): List<WindowState> {
    val saved = try {
        val a = JSONArray(json ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            WindowState(
                it.getString("url"), it.getInt("home"), it.getInt("yaw").coerceIn(-MAX_YAW, MAX_YAW),
                it.getInt("pitch").coerceIn(-MAX_PITCH, MAX_PITCH), it.getInt("size").coerceIn(0, 100),
                curve = it.optInt("curve", WindowCurve.DEFAULT_PERCENT).coerceIn(0, 100),
            )
        }
    } catch (_: JSONException) { emptyList() }
    return saved.take(WINDOW_SLOTS.size).ifEmpty { listOf(WindowState(HOME_PAGE, 0)) }
}
