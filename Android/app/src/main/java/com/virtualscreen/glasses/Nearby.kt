package com.virtualscreen.glasses

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

const val NEARBY_METRES = 500.0

/** A sight is worth showing from further away than a shop. */
data class Poi(val name: String, val place: Place, val isSight: Boolean)

/** A place as seen from where the user is. */
class SeenPoi(val name: String, val metres: Double, val bearing: Float, val place: Place)

/**
 * The places in range, most interesting first. Of several with one name, such as bus stops, only the nearest.
 * Leaves out the names in [removed].
 */
fun seenFrom(here: Place, pois: List<Poi>, removed: Set<String> = emptySet()): List<SeenPoi> = pois
    .filter { it.name !in removed }
    .map { it to distance(here, it.place) }
    .filter { it.second <= NEARBY_METRES }
    .sortedBy { it.second }
    .distinctBy { it.first.name }
    .sortedBy { (poi, metres) -> if (poi.isSight) metres * 0.3 else metres }
    .map { (poi, metres) -> SeenPoi(poi.name, metres, bearing(here, poi.place), poi.place) }

/**
 * The place to select after moving [step] places to the right (left if negative). [shown] has the name of each place on
 * the glasses and how far right of the middle it is. Without a selected place that is shown, starts nearest the middle.
 */
fun stepSelection(shown: List<Pair<String, Float>>, selected: String?, step: Int): String? {
    val sorted = shown.sortedBy { it.second }
    val now = sorted.indexOfFirst { it.first == selected }
    if (now < 0) return sorted.minByOrNull { abs(it.second) }?.first
    return sorted[(now + step).coerceIn(sorted.indices)].first
}

/** Reads the reply of the place search. */
fun parsePois(json: String): List<Poi> {
    val reply = JSONObject(json)
    val found = reply.getJSONArray("elements")
    // A search that ran out of time or memory still answers, with a remark instead of places.
    if (found.length() == 0 && reply.has("remark")) throw IOException(reply.getString("remark"))
    return (0 until found.length()).mapNotNull { i ->
        val e = found.getJSONObject(i)
        val at = e.optJSONObject("center") ?: e // buildings and areas give their middle
        val tags = e.optJSONObject("tags")
        val name = tags?.optString("name").orEmpty()
        if (name.isEmpty() || !at.has("lat")) null
        else Poi(name, Place(at.getDouble("lat"), at.getDouble("lon")),
            tags!!.optString("tourism") in SIGHTS || tags.has("historic") || tags.optString("railway") == "station")
    }
}

private val SIGHTS = setOf("attraction", "museum", "gallery", "viewpoint", "zoo", "theme_park")

private val KINDS = listOf(
    "amenity" to "restaurant|cafe|fast_food|bar|pub|ice_cream|pharmacy|hospital|clinic|bank|post_office|cinema|theatre|" +
        "library|university|place_of_worship|fuel|police|marketplace",
    "tourism" to "attraction|museum|gallery|viewpoint|hotel|hostel|zoo|theme_park",
    "shop" to "supermarket|convenience|mall|department_store|bakery",
    "historic" to "castle|monument|ruins|fort|archaeological_site",
    "railway" to "station|halt|tram_stop|subway_entrance",
    "leisure" to "park|sports_centre|swimming_pool|stadium",
)

/** Finds places around the user in OpenStreetMap, and again after some walking. */
class Nearby(private val onChange: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var centre: Place? = null // of the places in [pois]
    private var notBefore = 0L
    private var busy = false
    var pois: List<Poi>? = null
        private set
    var failed = false
        private set

    /** Call with each new position while the places are shown. */
    fun onPlace(p: Place) {
        val c = centre
        val now = SystemClock.elapsedRealtime()
        if (busy || now < notBefore || c != null && distance(c, p) < MOVED_METRES) return
        // Rounded to about 100 m: the service does not need to know exactly where the user is.
        val around = Place((p.latitude * 1000).roundToInt() / 1000.0, (p.longitude * 1000).roundToInt() / 1000.0)
        busy = true
        notBefore = now + PAUSE_MILLIS
        worker.execute {
            val result = runCatching { parsePois(download(around)) }
            main.post {
                busy = false
                val error = result.exceptionOrNull()
                if (error != null && error !is IOException && error !is JSONException) throw error
                failed = error != null
                result.onSuccess { pois = it; centre = p }
                onChange()
            }
        }
    }

    private fun download(p: Place): String {
        val near = String.format(Locale.US, "(around:%d,%.3f,%.3f)", SEARCH_METRES, p.latitude, p.longitude)
        val query = "[out:json][timeout:20];(" +
            KINDS.joinToString("") { (key, values) -> "nwr$near[name][$key~\"^($values)$\"];" } + ");out center 1500;"
        val c = URL("https://overpass-api.de/api/interpreter").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 25_000
            c.setRequestProperty("User-Agent", "VirtualScreenGlasses/1.0")
            c.doOutput = true
            c.outputStream.use { it.write("data=${URLEncoder.encode(query, "UTF-8")}".toByteArray()) }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun release() {
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
    }

    private companion object {
        const val MOVED_METRES = 150.0
        const val SEARCH_METRES = 720 // covers the range until the next search, even after rounding
        const val PAUSE_MILLIS = 30_000L
    }
}
