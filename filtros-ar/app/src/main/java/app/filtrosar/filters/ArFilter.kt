package app.filtrosar.filters

import androidx.annotation.StringRes
import app.filtrosar.R
import app.filtrosar.geometry.FaceGeometry

/** Deformación ya calculada para una cara concreta. */
fun interface Warp {
    /**
     * Para el punto de salida (x, y) suma en [offset] cuánto hay que desplazarse
     * para llegar al punto de la imagen original que se debe pintar ahí.
     */
    fun addOffset(x: Float, y: Float, offset: FloatArray)
}

/** Para agregar un filtro: crear su Warp y sumarlo aquí; la interfaz lo muestra sola. */
enum class ArFilter(@param:StringRes val label: Int, val emoji: String, val warp: ((face: FaceGeometry, width: Int, height: Int) -> Warp)?) {
    NONE(R.string.filtro_normal, "🚫", null),
    MEEP(R.string.filtro_meep, "🐹", ::MeepWarp),
}
