package com.virtualscreen.glasses

import android.net.ConnectivityManager
import java.io.IOException
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Keeps [pose] up to date from the glasses until [stop], reconnecting if the link drops. Calls [onGesture] on its
 * own thread.
 */
class MotionReader(private val cm: ConnectivityManager, private val onGesture: (HeadGesture) -> Unit) {
    @Volatile var pose: Pose? = null
        private set
    /** Room direction of magnetic north; see [Compass]. */
    @Volatile var north: Double? = null
        private set
    @Volatile private var running = true
    @Volatile private var socket: Socket? = null

    init { thread(name = "motion-reader") { run() } }

    private fun run() {
        while (running) {
            try {
                openMotionSocket(cm).use { s ->
                    socket = s
                    val tracker = HeadTracker()
                    val compass = Compass()
                    val gestures = HeadGestures()
                    var readings = 0
                    val splitter = RecordSplitter { r ->
                        MotionSample.parse(r)?.let {
                            val p = tracker.update(it)
                            pose = p
                            val gesture = gestures.update(it.nanos, p.orientation.rotate(p.rate), p.rate)
                            if (gesture != null && running) onGesture(gesture)
                        }
                        // 20 of the 400 readings a second are plenty.
                        Compass.parse(r)?.let { if (readings++ % 20 == 0) pose?.let { p -> north = compass.update(p.orientation, it) } }
                    }
                    val buffer = ByteArray(8192)
                    while (running) {
                        val n = s.getInputStream().read(buffer)
                        if (n < 0) break
                        splitter.feed(buffer, n)
                    }
                }
            } catch (_: IOException) {
                // Retried below; the screen shows that there is no motion data.
            }
            pose = null
            north = null
            if (running) try { Thread.sleep(1000) } catch (_: InterruptedException) { }
        }
    }

    fun stop() {
        running = false
        thread { try { socket?.close() } catch (_: IOException) { } }
    }
}
