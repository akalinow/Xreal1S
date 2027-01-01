package com.virtualscreen.glasses

import android.content.Context
import android.location.Geocoder
import android.os.Handler
import android.os.Looper
import org.json.JSONException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

data class Destination(val name: String, val place: Place)

/** What the HUD shows about the walk. [notice] is set while there is no guide to show. */
data class Walk(val destination: Destination, val route: Route?, val guide: Guide?, val notice: String?)

/** Finds a destination, gets a walking route to it, and gets a new one when the user leaves the route. */
class WalkingDirections(private val context: Context, private val onChange: (Walk?) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var destination: Destination? = null
    private var follower: RouteFollower? = null
    private var guide: Guide? = null
    private var place: Place? = null
    private var notice: String? = null
    private var requests = 0
    private var searches = 0
    private var busy = false
    private val request = Runnable { requestRoute() }

    /** Looks up [text], nearest match first. Null means the lookup itself failed. */
    fun search(text: String, onResult: (List<Destination>?) -> Unit) {
        val id = ++searches
        val near = place
        worker.execute {
            val found = try { lookUp(text, near) } catch (_: IOException) { null }
            main.post { if (id == searches) onResult(found) }
        }
    }

    @Suppress("DEPRECATION") // the replacement needs Android 13
    private fun lookUp(text: String, near: Place?): List<Destination> {
        parsePlace(text)?.let { return listOf(Destination(text.trim(), it)) }
        val coder = Geocoder(context, Locale.getDefault())
        val close = near?.let {
            val (a, b) = it
            coder.getFromLocationName(text, 5, (a - 0.2).coerceAtLeast(-90.0), (b - 0.3).coerceAtLeast(-180.0),
                (a + 0.2).coerceAtMost(90.0), (b + 0.3).coerceAtMost(180.0))
        }
        val found = if (close.isNullOrEmpty()) coder.getFromLocationName(text, 5) else close
        return found.orEmpty()
            .map { Destination(it.getAddressLine(0) ?: it.featureName ?: text, Place(it.latitude, it.longitude)) }
            .distinct()
            .sortedBy { d -> near?.let { distance(it, d.place) } ?: 0.0 }
    }

    fun start(to: Destination) {
        stop()
        destination = to
        requestRoute()
    }

    fun stop() {
        cancelRequest()
        searches++
        destination = null
        follower = null
        guide = null
        notice = null
        report()
    }

    fun onPlace(p: Place, accuracy: Double) {
        place = p
        if (destination == null) return
        val f = follower
        if (f == null) {
            if (notice == WAITING) requestRoute()
            return
        }
        guide = f.update(p, accuracy)
        if (f.lost && !busy) schedule(0)
        report()
    }

    /** Location updates stopped, so the last position may be out of date later. */
    fun forgetPlace() {
        place = null
        cancelRequest()
        if (destination != null && follower == null && notice != NO_ROUTE && notice != TOO_FAR) notice = WAITING
    }

    private fun cancelRequest() {
        main.removeCallbacks(request)
        requests++
        busy = false
    }

    private fun schedule(delay: Long) {
        busy = true
        main.postDelayed(request, delay)
    }

    private fun requestRoute() {
        val to = destination ?: return
        val from = place
        if (from == null) { busy = false; notice = WAITING; report(); return }
        if (distance(from, to.place) > MAX_METRES) { busy = false; follower = null; notice = TOO_FAR; report(); return }
        busy = true
        notice = FINDING
        report()
        val id = ++requests
        worker.execute {
            val result = runCatching { parseRoute(download(from, to.place), to.place) }
            main.post { if (id == requests) finish(result) }
        }
    }

    private fun finish(result: Result<Route?>) {
        val error = result.exceptionOrNull()
        if (error != null && error !is IOException && error !is JSONException) throw error
        if (error != null) {
            // Keep guiding along the old route, if there is one, until a new one arrives.
            notice = "No connection, trying again"
            schedule(RETRY_MILLIS)
        } else {
            busy = false
            val route = result.getOrNull()
            follower = route?.let { RouteFollower(it) }
            notice = if (route == null) NO_ROUTE else null
            guide = place?.let { follower?.update(it, 0.0) }
        }
        report()
    }

    private fun download(from: Place, to: Place): String {
        val url = String.format(
            Locale.US, "https://routing.openstreetmap.de/routed-foot/route/v1/foot/%.5f,%.5f;%.5f,%.5f" +
                "?overview=full&geometries=geojson&steps=true", from.longitude, from.latitude, to.longitude, to.latitude,
        )
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "VirtualScreenGlasses/1.0")
            // The service explains "no route" in the body of a 400 reply.
            val body = if (c.responseCode == 400) c.errorStream else c.inputStream
            return body?.bufferedReader()?.use { it.readText() } ?: throw IOException("Empty reply")
        } finally {
            c.disconnect()
        }
    }

    private fun report() = onChange(destination?.let { Walk(it, follower?.route, guide, notice) })

    fun release() {
        cancelRequest()
        searches++
        worker.shutdownNow()
    }

    private companion object {
        const val MAX_METRES = 50_000.0
        const val RETRY_MILLIS = 15_000L
        const val WAITING = "Waiting for your location"
        const val FINDING = "Finding a walking route"
        const val NO_ROUTE = "No walking route found"
        const val TOO_FAR = "Too far to walk"
    }
}
