package com.virtualscreen.glasses

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bends a window around the user: its middle stays where it was and its sides come closer. At 0 it is flat, at 50 every
 * part is equally far from the eyes, and at 100 it bends twice as tightly. Lengths are measured in distances to the
 * window.
 *
 * The user only turns the head and does not move, so the bent window always looks like one flat picture hanging in its
 * place. That picture is made here, and [windowProjection] then draws it.
 */
class WindowCurve(percent: Int) {
    /** One divided by the radius. */
    val bend = percent.coerceIn(0, 100) / 50.0

    /** Where a point of the window, measured from its middle, appears in the flat picture. */
    fun flatten(x: Double, y: Double): Pair<Double, Double> {
        if (bend == 0.0) return x to y
        val a = x * bend
        val depth = 1 - (1 - cos(a)) / bend
        return sin(a) / bend / depth to y / depth
    }

    /** How many pixels the picture needs at each side and at the top and bottom, besides the window itself. */
    fun margins(width: Int, height: Int, focal: Double): Pair<Int, Int> {
        if (bend == 0.0) return 0 to 0
        val (x, y) = flatten(width / 2 / focal, height / 2 / focal)
        return ceil(x * focal - width / 2.0).toInt() + 1 to ceil(y * focal - height / 2.0).toInt() + 1
    }

    companion object {
        const val DEFAULT_PERCENT = 50

        /** Does the opposite of [flatten] for every pixel, on the graphics chip. */
        const val SHADER = """
            uniform shader content;
            uniform float2 middle;
            uniform float focal;
            uniform float bend;
            half4 main(float2 p) {
                float2 q = (p - middle) / focal;
                float a = atan(q.x) + asin(q.x * (bend - 1.0) / sqrt(1.0 + q.x * q.x));
                float depth = 1.0 - (1.0 - cos(a)) / bend;
                return content.eval(middle + float2(a / bend, q.y * depth) * focal);
            }"""
    }
}
