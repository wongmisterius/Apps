package app.filtrosar.filters

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Curva suave que pasa por (x, y) sin oscilar entre nodos (Fritsch-Carlson).
 * Si las y crecen, la curva siempre crece: la imagen deformada nunca se pliega.
 * Fuera de los extremos continúa con pendiente 1.
 */
class Curve(private val x: FloatArray, private val y: FloatArray) {
    private val m = FloatArray(x.size)

    init {
        require(x.size == y.size && x.size >= 2)
        for (i in 1 until x.size) require(x[i] > x[i - 1]) { "Nodos desordenados: ${x.toList()}" }
        val d = FloatArray(x.size - 1) { (y[it + 1] - y[it]) / (x[it + 1] - x[it]) }
        m[0] = 1f
        m[x.size - 1] = 1f
        for (i in 1 until d.size) m[i] = if (d[i - 1] * d[i] <= 0) 0f else (d[i - 1] + d[i]) / 2
        for (i in d.indices) {
            if (abs(d[i]) < 1e-6f) {
                m[i] = 0f; m[i + 1] = 0f
                continue
            }
            val s = hypot(m[i] / d[i], m[i + 1] / d[i])
            if (s > 3f) {
                m[i] *= 3f / s
                m[i + 1] *= 3f / s
            }
        }
    }

    fun at(v: Float): Float {
        val n = x.size - 1
        if (v <= x[0]) return y[0] + (v - x[0])
        if (v >= x[n]) return y[n] + (v - x[n])
        var i = 0
        while (v > x[i + 1]) i++
        val h = x[i + 1] - x[i]
        val t = (v - x[i]) / h
        val t2 = t * t
        val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * y[i] + (t3 - 2 * t2 + t) * h * m[i] +
            (-2 * t3 + 3 * t2) * y[i + 1] + (t3 - t2) * h * m[i + 1]
    }
}

internal fun smoothstep(a: Float, b: Float, v: Float): Float {
    val t = ((v - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}
