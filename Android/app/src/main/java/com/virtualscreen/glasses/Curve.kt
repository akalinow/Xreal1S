package com.virtualscreen.glasses

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.tan

/** The flat HUD as if it were on the inside of a round screen: the sides stay in place, the middle is further away. */
class Curve(percent: Int) {
    /** The angle from the middle of the screen to its side, in radians. */
    val edge = percent.coerceIn(0, 100) / 100.0 * MAX_EDGE_DEGREES * PI / 180

    /** Where a point appears; both are measured from the middle, with 1 at the edges. */
    fun bend(x: Double, y: Double): Pair<Double, Double> =
        if (edge == 0.0) x to y else tan(edge * x) / tan(edge) to y * cos(edge) / cos(edge * x)

    /** Left, top, right and bottom of the space a flat box takes up once bent. */
    fun bounds(left: Float, top: Float, right: Float, bottom: Float, width: Int, height: Int): FloatArray {
        val w = width / 2.0
        val h = height / 2.0
        val xs = listOf(left / w - 1, right / w - 1).let { if (it[0] < 0 && it[1] > 0) it + 0.0 else it }
        val all = xs.flatMap { x -> listOf(bend(x, top / h - 1), bend(x, bottom / h - 1)) }
        return floatArrayOf(
            ((all.minOf { it.first } + 1) * w).toFloat(), ((all.minOf { it.second } + 1) * h).toFloat(),
            ((all.maxOf { it.first } + 1) * w).toFloat(), ((all.maxOf { it.second } + 1) * h).toFloat(),
        )
    }

    companion object {
        const val MAX_EDGE_DEGREES = 45.0
        const val DEFAULT_PERCENT = 60

        /** Does the opposite of [bend] for every pixel, on the graphics chip. */
        const val SHADER = """
            uniform shader content;
            uniform float2 size;
            uniform float edge;
            half4 main(float2 p) {
                float2 middle = size * 0.5;
                float2 q = (p - middle) / middle;
                float a = atan(q.x * tan(edge));
                float2 from = float2(a / edge, q.y * cos(a) / cos(edge));
                if (abs(from.y) > 1.0) return half4(0.0);
                return content.eval(middle + from * middle);
            }"""
    }
}
