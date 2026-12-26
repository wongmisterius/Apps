package app.filtrosar.geometry

import kotlin.math.abs
import kotlin.math.hypot

enum class Species { HUMAN, CAT, DOG }

/** Un ojo en píxeles: centro y semiejes (a lo largo y a lo alto del ojo). */
data class Eye(val x: Float, val y: Float, val halfWidth: Float, val halfHeight: Float)

/**
 * Descripción común de una cara, igual para personas, gatos y perros.
 * Los filtros trabajan solo con esto, sin saber qué modelo la detectó.
 *
 * Coordenadas en píxeles de la imagen. El marco local tiene origen entre los ojos,
 * eje u hacia el ojo derecho de la imagen, eje v hacia el mentón y unidad [scale].
 */
class FaceGeometry private constructor(
    val species: Species,
    private val p: FloatArray,
) {
    val left get() = Eye(p[0], p[1], p[2], p[3])
    val right get() = Eye(p[4], p[5], p[6], p[7])
    val noseX get() = p[8]
    val noseY get() = p[9]

    val originX = (p[0] + p[4]) / 2
    val originY = (p[1] + p[5]) / 2

    private val eyeDist = hypot(p[4] - p[0], p[5] - p[1]).coerceAtLeast(1f)
    val axisX = (p[4] - p[0]) / eyeDist
    val axisY = (p[5] - p[1]) / eyeDist

    /** Distancia entre ojos; de perfil se acorta, por eso se compara con el largo de la cara. */
    val scale = maxOf(eyeDist, hypot(p[10] - originX, p[11] - originY) / MAX_CHIN.getValue(species))

    /** Alturas en el marco local (negativo = por encima de los ojos). */
    val chin = localV(p[10], p[11]).coerceIn(0.7f, 2.6f)
    val crown = localV(p[12], p[13]).coerceIn(-2f, -0.5f)
    val earTip = localV(p[14], p[15]).coerceIn(-3.5f, crown)

    /** Eje horizontal de cada oreja parada, o vacío si la especie no las tiene. */
    val earsU = if (p.size > 16) floatArrayOf(localU(p[16], p[17]), localU(p[18], p[19])) else FloatArray(0)

    fun localU(x: Float, y: Float) = ((x - originX) * axisX + (y - originY) * axisY) / scale
    fun localV(x: Float, y: Float) = ((y - originY) * axisX - (x - originX) * axisY) / scale

    /** Altura local a la que la recta vertical de la cara sale de la imagen, hacia arriba y hacia abajo. */
    fun edges(width: Int, height: Int): Pair<Float, Float> {
        // Dirección del eje v en píxeles: (-axisY, axisX).
        var up = Float.NEGATIVE_INFINITY
        var down = Float.POSITIVE_INFINITY
        fun clip(origin: Float, direction: Float, size: Int) {
            if (abs(direction) < 1e-3f) return
            val a = -origin / direction / scale
            val b = (size - origin) / direction / scale
            up = maxOf(up, minOf(a, b))
            down = minOf(down, maxOf(a, b))
        }
        clip(originX, -axisY, width)
        clip(originY, axisX, height)
        return up to down
    }

    /** Suaviza el temblor: filtra mucho si la cara está quieta y casi nada si se mueve rápido. */
    fun smoothedFrom(previous: FaceGeometry?): FaceGeometry {
        if (previous == null || previous.species != species) return this
        val move = hypot(originX - previous.originX, originY - previous.originY) / scale
        val a = (0.35f + move * 6f).coerceAtMost(1f)
        return FaceGeometry(species, FloatArray(p.size) { previous.p[it] + (p[it] - previous.p[it]) * a })
    }

    companion object {
        private val MAX_CHIN = mapOf(Species.HUMAN to 2.1f, Species.CAT to 1.35f, Species.DOG to 2.1f)

        /** [xy]: 478 puntos de MediaPipe Face Landmarker. */
        fun human(xy: FloatArray) = build(
            Species.HUMAN, xy, intArrayOf(33, 133, 159, 145), intArrayOf(362, 263, 386, 374),
            nose = intArrayOf(1), chin = 152, crown = intArrayOf(10), ears = null,
            // El punto 10 está en la frente; la coronilla queda más arriba.
            crownExtra = 1.35f, chinExtra = 1f,
        )

        /** [xy]: 48 puntos CatFLW. */
        fun cat(xy: FloatArray) = build(
            Species.CAT, xy, intArrayOf(4, 5, 6, 7), intArrayOf(9, 8, 10, 11),
            nose = intArrayOf(12, 13, 14, 15, 16), chin = 2, crown = intArrayOf(26, 27),
            ears = intArrayOf(24, 29), crownExtra = 1f, chinExtra = 1.12f,
        )

        /** [xy]: 46 puntos DogFLW. */
        fun dog(xy: FloatArray) = build(
            Species.DOG, xy, intArrayOf(18, 16, 20, 22), intArrayOf(17, 19, 21, 23),
            nose = intArrayOf(25, 26, 27, 33, 34), chin = 42, crown = intArrayOf(14, 15),
            ears = null, crownExtra = 1.5f, chinExtra = 1.1f,
        )

        private fun build(
            species: Species, xy: FloatArray, l: IntArray, r: IntArray, nose: IntArray,
            chin: Int, crown: IntArray, ears: IntArray?, crownExtra: Float, chinExtra: Float,
        ): FaceGeometry {
            fun mean(idx: IntArray, c: Int) = idx.fold(0f) { s, i -> s + xy[2 * i + c] } / idx.size
            fun dist(a: Int, b: Int) = hypot(xy[2 * a] - xy[2 * b], xy[2 * a + 1] - xy[2 * b + 1])
            fun eye(e: IntArray) = floatArrayOf(mean(e, 0), mean(e, 1), dist(e[0], e[1]) / 2, dist(e[2], e[3]) / 2)
            val a = eye(l)
            val b = eye(r)
            val ox = (a[0] + b[0]) / 2
            val oy = (a[1] + b[1]) / 2
            // Prolonga la recta ojos → punto para cubrir la cabeza completa.
            fun extend(x: Float, y: Float, k: Float) = floatArrayOf(ox + (x - ox) * k, oy + (y - oy) * k)
            val top = extend(mean(crown, 0), mean(crown, 1), crownExtra)
            val tip = ears?.let { floatArrayOf(mean(it, 0), mean(it, 1)) } ?: top
            // Centro de cada oreja: promedio entre la punta y los dos lados de la base.
            val earCenters = if (species != Species.CAT) floatArrayOf() else floatArrayOf(
                mean(intArrayOf(22, 24, 26), 0), mean(intArrayOf(22, 24, 26), 1),
                mean(intArrayOf(27, 29, 31), 0), mean(intArrayOf(27, 29, 31), 1),
            )
            return FaceGeometry(
                species,
                a + b + floatArrayOf(mean(nose, 0), mean(nose, 1)) +
                    extend(xy[2 * chin], xy[2 * chin + 1], chinExtra) + top + tip + earCenters,
            )
        }
    }
}
