package com.virtualscreen.glasses

import org.json.JSONObject
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A turn [along] metres from the start; [angle] is degrees clockwise from straight ahead. */
data class Turn(val along: Double, val angle: Int, val street: String)

class Route(val points: List<Place>, val turns: List<Turn>) {
    /** Metres from the start to each point. */
    val along = DoubleArray(points.size).also {
        for (i in 1 until points.size) it[i] = it[i - 1] + distance(points[i - 1], points[i])
    }
    val length get() = along.last()

    fun at(metres: Double): Place {
        val i = along.indexOfFirst { it >= metres }
        if (i <= 0) return if (i == 0) points.first() else points.last()
        val part = (metres - along[i - 1]) / (along[i] - along[i - 1])
        val (a, b) = points[i - 1] to points[i]
        return Place(a.latitude + (b.latitude - a.latitude) * part, a.longitude + (b.longitude - a.longitude) * part)
    }
}

/** What to show now. [walkTo] is a point a little further along the route. */
data class Guide(val walkTo: Place, val turn: Turn?, val turnDistance: Double, val remaining: Double, val arrived: Boolean)

/** Follows the user along a route. */
class RouteFollower(val route: Route) {
    private var progress = 0.0
    private var strayed = 0
    private var arrived = false

    /** True once several positions in a row were away from the route, so that one bad position changes nothing. */
    val lost get() = strayed >= 3

    fun update(p: Place, accuracy: Double): Guide {
        // Look near the last position first, so a route that crosses itself does not skip ahead.
        val near = nearest(p, progress - 30, progress + 150)
        val best = if (near != null && near.second <= NEAR_METRES) near else nearest(p, 0.0, route.length)!!
        val away = best.second > STRAY_METRES + accuracy.coerceAtMost(50.0)
        strayed = if (away && !arrived) strayed + 1 else 0
        if (!away) progress = best.first
        if (!away && route.length - progress <= ARRIVE_METRES) arrived = true
        val turn = route.turns.firstOrNull { it.along > progress + 3 }
        return Guide(
            route.at(minOf(progress + LEAD_METRES, route.length)), turn, (turn?.along ?: route.length) - progress,
            route.length - progress, arrived,
        )
    }

    /** Distance along the route and distance from it, for the closest part between [from] and [to] metres. */
    private fun nearest(p: Place, from: Double, to: Double): Pair<Double, Double>? {
        var best: Pair<Double, Double>? = null
        for (i in 1 until route.points.size) {
            if (route.along[i] < from || route.along[i - 1] > to) continue
            val (part, away) = nearestOnLine(p, route.points[i - 1], route.points[i])
            if (best == null || away < best.second)
                best = route.along[i - 1] + part * (route.along[i] - route.along[i - 1]) to away
        }
        return best
    }

    private companion object {
        const val NEAR_METRES = 25.0
        const val STRAY_METRES = 35.0
        const val ARRIVE_METRES = 15.0
        const val LEAD_METRES = 25.0
    }
}

/** How far along the line from [a] to [b] (0..1) is closest to [p], and how many metres away that is. */
fun nearestOnLine(p: Place, a: Place, b: Place): Pair<Double, Double> {
    val (bx, by) = metresBetween(a, b)
    val (px, py) = metresBetween(a, p)
    val square = bx * bx + by * by
    val part = if (square == 0.0) 0.0 else ((px * bx + py * by) / square).coerceIn(0.0, 1.0)
    return part to hypot(px - bx * part, py - by * part)
}

fun distance(a: Place, b: Place): Double = metresBetween(a, b).let { hypot(it.first, it.second) }

/** Degrees clockwise from true north. */
fun bearing(from: Place, to: Place): Float =
    metresBetween(from, to).let { (east, south) -> wrapDegrees((atan2(east, -south) * 180 / PI).toFloat()) }

fun distanceText(metres: Double): String = when {
    metres >= 995 -> String.format(Locale.getDefault(), "%.1f km", metres / 1000)
    metres >= 20 -> "${(metres / 10).roundToInt() * 10} m"
    else -> "${metres.roundToInt()} m"
}

/** Accepts coordinates as Google Maps copies them, such as "52.2319, 21.0067". */
fun parsePlace(text: String): Place? {
    val m = Regex("""\s*\(?(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)\)?\s*""").matchEntire(text) ?: return null
    val p = Place(m.groupValues[1].toDouble(), m.groupValues[2].toDouble())
    return p.takeIf { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
}

/**
 * Reads a reply from the route service. Null means there is no walking route. For unreachable places the service
 * returns a route to somewhere else, so one that ends far from [destination] does not count.
 */
fun parseRoute(json: String, destination: Place): Route? {
    val reply = JSONObject(json)
    if (reply.optString("code") != "Ok") return null
    val route = reply.getJSONArray("routes").getJSONObject(0)
    val line = route.getJSONObject("geometry").getJSONArray("coordinates")
    val points = (0 until line.length()).map { i -> line.getJSONArray(i).let { Place(it.getDouble(1), it.getDouble(0)) } }
    if (points.size < 2 || distance(points.last(), destination) > MAX_END_METRES) return null
    val steps = route.getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
    val total = (0 until steps.length()).sumOf { steps.getJSONObject(it).getDouble("distance") }
    val length = Route(points, emptyList()).length
    val scale = if (total > 0) length / total else 1.0 // the service measures very slightly differently
    val turns = mutableListOf<Turn>()
    var along = 0.0
    for (i in 0 until steps.length()) {
        val step = steps.getJSONObject(i)
        val maneuver = step.getJSONObject("maneuver")
        val angle = ANGLES[maneuver.optString("modifier")] ?: 0
        if (maneuver.getString("type") !in setOf("depart", "arrive") && angle != 0)
            turns += Turn(along * scale, angle, step.optString("name"))
        along += step.getDouble("distance")
    }
    return Route(points, turns)
}

private const val MAX_END_METRES = 500.0
private val ANGLES = mapOf(
    "slight right" to 45, "right" to 90, "sharp right" to 135, "uturn" to 180,
    "sharp left" to -135, "left" to -90, "slight left" to -45,
)
