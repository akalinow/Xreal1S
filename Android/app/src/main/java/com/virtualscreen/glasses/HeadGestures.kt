package com.virtualscreen.glasses

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

enum class HeadGesture { FLICK_LEFT, FLICK_RIGHT, DOUBLE_NOD }

/** Recognises deliberate head movements among ordinary ones. */
class HeadGestures {
    private val flick = FlickDetector()
    private val nod = NodDetector()

    /** Takes the head's turning speed in rad/s, both in room directions and in the head's own axes. */
    fun update(nanos: Long, room: Vec, head: Vec): HeadGesture? {
        val side = flick.update(nanos, room)
        val nodded = nod.update(nanos, head)
        return side ?: if (nodded) HeadGesture.DOUBLE_NOD else null
    }
}

private const val CALM_SPEED = 40.0 // degrees a second
private const val CALM_NANOS = 120_000_000L
private const val TO_DEGREES = 180 / PI

/**
 * A quick turn of the head to one side and straight back. Turning and staying there is looking at something, and
 * swinging on to the other side is shaking the head, so neither counts.
 */
private class FlickDetector {
    private enum class Phase { READY, OUT, BACK, SETTLE }
    private var phase = Phase.READY
    private var side = 1        // 1 is right, -1 is left
    private var since = 0L      // start of the phase
    private var calmSince = 0L
    private var last = 0L
    private var out = 0.0       // degrees turned to the side
    private var net = 0.0       // degrees from where the flick began, towards the side
    private var tilt = 0.0      // degrees turned any other way
    private var fastest = 0.0

    fun update(nanos: Long, rate: Vec): HeadGesture? {
        val dt = ((nanos - last) * 1e-9).coerceIn(0.0, 0.05)
        last = nanos
        val turn = rate.y * TO_DEGREES
        val calm = abs(turn) < CALM_SPEED
        if (!calm && phase == Phase.READY && nanos - calmSince > CALM_NANOS) {
            go(Phase.OUT, nanos)
            side = if (turn > 0) 1 else -1
            net = 0.0
            tilt = 0.0
            fastest = 0.0
        }
        val speed = turn * side
        net += speed * dt
        tilt += hypot(rate.x, rate.z) * TO_DEGREES * dt
        val inPhase = nanos - since
        when (phase) {
            Phase.READY -> Unit
            Phase.OUT -> {
                fastest = maxOf(fastest, speed)
                out = net
                if (inPhase > OUT_NANOS) phase = Phase.READY
                else if (speed < CALM_SPEED) {
                    val isFlick = fastest > FLICK_SPEED && out in MIN_DEGREES..MAX_DEGREES && tilt < out * 0.7
                    go(if (isFlick) Phase.BACK else Phase.READY, nanos)
                }
            }
            Phase.BACK -> if (net < out / 2) go(Phase.SETTLE, nanos) else if (inPhase > BACK_NANOS) phase = Phase.READY
            Phase.SETTLE -> {
                if (net < -out * 0.6 || inPhase > BACK_NANOS) phase = Phase.READY
                else if (calm && nanos - calmSince > CALM_NANOS) {
                    phase = Phase.READY
                    if (net < out / 2) return if (side > 0) HeadGesture.FLICK_RIGHT else HeadGesture.FLICK_LEFT
                }
            }
        }
        if (!calm) calmSince = nanos
        return null
    }

    private fun go(next: Phase, nanos: Long) {
        phase = next
        since = nanos
    }

    private companion object {
        const val FLICK_SPEED = 120.0  // an ordinary look to the side stayed below 60 in a recording
        const val MIN_DEGREES = 10.0
        const val MAX_DEGREES = 70.0
        const val OUT_NANOS = 500_000_000L
        const val BACK_NANOS = 600_000_000L
    }
}

/** Exactly two quick nods and then a pause. One nod, or a longer row of them, is how people say yes. */
private class NodDetector {
    private enum class Phase { READY, DOWN, UP, BETWEEN }
    private var phase = Phase.READY
    private var since = 0L
    private var calmSince = 0L
    private var last = 0L
    private var nods = 0
    private var net = 0.0       // degrees below where this nod began
    private var depth = 0.0
    private var fastest = 0.0
    private var aside = 0.0     // degrees turned to the side or tilted since the first nod began
    private var total = 0.0     // degrees nodded down so far

    fun update(nanos: Long, rate: Vec): Boolean {
        val dt = ((nanos - last) * 1e-9).coerceIn(0.0, 0.05)
        last = nanos
        val down = -rate.x * TO_DEGREES
        val calm = abs(down) < CALM_SPEED
        net += down * dt
        aside += hypot(rate.y, rate.z) * TO_DEGREES * dt
        val inPhase = nanos - since
        when (phase) {
            Phase.READY -> if (down > CALM_SPEED && nanos - calmSince > CALM_NANOS) {
                nods = 0
                aside = 0.0
                total = 0.0
                startNod(nanos)
            }
            Phase.DOWN -> {
                fastest = maxOf(fastest, down)
                depth = net
                if (inPhase > SWING_NANOS) phase = Phase.READY
                else if (down <= 0) {
                    total += depth
                    val isNod = fastest > NOD_SPEED && depth in MIN_DEGREES..MAX_DEGREES && aside < total * 0.6
                    go(if (isNod) Phase.UP else Phase.READY, nanos)
                }
            }
            Phase.UP -> if (net < depth / 2) { nods++; go(Phase.BETWEEN, nanos) } else if (inPhase > SWING_NANOS) phase = Phase.READY
            Phase.BETWEEN -> {
                if (down > CALM_SPEED) { if (nods == 2) phase = Phase.READY else startNod(nanos) }
                else if (nods == 2 && nanos - calmSince > PAUSE_NANOS) { phase = Phase.READY; if (aside < total * 0.6) return true }
                else if (inPhase > BETWEEN_NANOS) phase = Phase.READY
            }
        }
        if (!calm) calmSince = nanos
        return false
    }

    private fun startNod(nanos: Long) {
        go(Phase.DOWN, nanos)
        net = 0.0
        fastest = 0.0
    }

    private fun go(next: Phase, nanos: Long) {
        phase = next
        since = nanos
    }

    private companion object {
        const val NOD_SPEED = 60.0
        const val MIN_DEGREES = 7.0
        const val MAX_DEGREES = 50.0
        const val SWING_NANOS = 500_000_000L
        const val PAUSE_NANOS = 350_000_000L
        const val BETWEEN_NANOS = 800_000_000L
    }
}
