package app.filtrosar.render

import app.filtrosar.filters.ArFilter
import app.filtrosar.geometry.FaceGeometry

/**
 * Malla que cubre la imagen. Los vértices quedan fijos y lo que se mueve son
 * las coordenadas de textura, según el filtro.
 */
class WarpMesh(private val cols: Int = 90, private val rows: Int = 160) {

    val vertexCount = (cols + 1) * (rows + 1)

    /** Posición de cada vértice en la imagen, 0..1 con el origen arriba a la izquierda. */
    val positions = FloatArray(vertexCount * 2).also {
        var o = 0
        for (r in 0..rows) for (c in 0..cols) {
            it[o++] = c / cols.toFloat()
            it[o++] = r / rows.toFloat()
        }
    }

    val texCoords = positions.copyOf()

    val indices = ShortArray(cols * rows * 6).also {
        var o = 0
        for (r in 0 until rows) for (c in 0 until cols) {
            val a = r * (cols + 1) + c
            val b = a + cols + 1
            for (i in intArrayOf(a, b, a + 1, a + 1, b, b + 1)) it[o++] = i.toShort()
        }
    }

    private val offset = FloatArray(2)

    fun update(filter: ArFilter, faces: List<FaceGeometry>, width: Int, height: Int) {
        val warps = filter.warp?.let { create -> faces.map { create(it, width, height) } }.orEmpty()
        if (warps.isEmpty()) {
            positions.copyInto(texCoords)
            return
        }
        for (i in 0 until vertexCount) {
            val x = positions[2 * i] * width
            val y = positions[2 * i + 1] * height
            offset.fill(0f)
            for (w in warps) w.addOffset(x, y, offset)
            texCoords[2 * i] = (x + offset[0]) / width
            texCoords[2 * i + 1] = (y + offset[1]) / height
        }
    }
}
