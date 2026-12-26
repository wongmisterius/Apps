package app.filtrosar

import app.filtrosar.filters.ArFilter
import app.filtrosar.filters.Curve
import app.filtrosar.filters.MeepWarp
import app.filtrosar.geometry.FaceGeometry
import app.filtrosar.render.WarpMesh
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class MeepWarpTest {

    /** Gato sintético con ojos separados 100 px, centrado en (cx, cy) y girado [deg] grados. */
    private fun cat(cx: Float = 500f, cy: Float = 500f, deg: Double = 0.0): FaceGeometry {
        val xy = FloatArray(96)
        val a = Math.toRadians(deg)
        fun set(i: Int, x: Float, y: Float) {
            xy[2 * i] = (cx + x * cos(a) - y * sin(a)).toFloat()
            xy[2 * i + 1] = (cy + x * sin(a) + y * cos(a)).toFloat()
        }
        listOf(4 to (-75f to 0f), 5 to (-25f to 0f), 6 to (-50f to -20f), 7 to (-50f to 20f)).forEach { (i, p) -> set(i, p.first, p.second) }
        listOf(9 to (25f to 0f), 8 to (75f to 0f), 10 to (50f to -20f), 11 to (50f to 20f)).forEach { (i, p) -> set(i, p.first, p.second) }
        for (i in 12..16) set(i, 0f, 55f)
        set(2, 0f, 95f)
        set(26, -30f, -90f); set(27, 30f, -90f)
        set(24, -90f, -170f); set(29, 90f, -170f)
        set(22, -115f, -60f); set(31, 115f, -60f)
        return FaceGeometry.cat(xy)
    }

    private fun source(face: FaceGeometry, x: Float, y: Float): FloatArray {
        val o = FloatArray(2)
        MeepWarp(face, 1000, 1200).addOffset(x, y, o)
        return floatArrayOf(x + o[0], y + o[1])
    }

    @Test fun `la curva pasa por los nodos y siempre crece`() {
        val x = floatArrayOf(-3f, -1f, -.5f, -.3f, 0f, 3f)
        val y = floatArrayOf(-3f, -1.2f, 0f, .7f, 1.5f, 3f)
        val c = Curve(x, y)
        x.indices.forEach { assertEquals(y[it], c.at(x[it]), 1e-4f) }
        var last = c.at(-5f)
        for (i in 1..1000) c.at(-5f + i * .01f).let { assertTrue(it > last); last = it }
    }

    @Test fun `lejos de la cara la imagen no cambia`() {
        assertArrayEquals(floatArrayOf(900f, 500f), source(cat(), 900f, 500f), 0f)
        assertArrayEquals(floatArrayOf(500f, 1100f), source(cat(), 500f, 1100f), .01f)
        assertArrayEquals(floatArrayOf(500f, 50f), source(cat(), 500f, 50f), .01f)
    }

    @Test fun `la imagen no se pliega`() {
        for (deg in listOf(0.0, 25.0)) {
            val face = cat(deg = deg)
            // Jacobiano positivo en toda la zona afectada.
            for (y in 100..1000 step 3) for (x in 200..800 step 3) {
                val p = source(face, x.toFloat(), y.toFloat())
                val px = source(face, x + 1f, y.toFloat())
                val py = source(face, x.toFloat(), y + 1f)
                val det = (px[0] - p[0]) * (py[1] - p[1]) - (px[1] - p[1]) * (py[0] - p[0])
                assertTrue("pliegue en $x,$y (giro $deg): $det", det > 0f)
            }
        }
    }

    @Test fun `cerca del borde no pide pixeles fuera de la imagen`() {
        val face = cat()
        val o = FloatArray(2)
        // Imagen cortada justo bajo el mentón y justo sobre las orejas (Y de 320 a 650).
        val shifted = cat(cy = 180f)
        val warp = MeepWarp(shifted, 1000, 330)
        for (y in 0..330) {
            o.fill(0f)
            warp.addOffset(face.originX, y.toFloat(), o)
            assertTrue("fila $y -> ${y + o[1]}", y + o[1] in -0.5f..330.5f)
        }
    }

    @Test fun `el efecto gira con la cara`() {
        val a = Math.toRadians(30.0)
        fun rot(x: Float, y: Float) = floatArrayOf((500 + x * cos(a) - y * sin(a)).toFloat(), (500 + x * sin(a) + y * cos(a)).toFloat())
        for ((x, y) in listOf(-50f to -30f, 0f to 10f, 60f to 120f)) {
            val s = source(cat(), 500 + x, 500 + y)
            val r = rot(x, y)
            assertArrayEquals(rot(s[0] - 500, s[1] - 500), source(cat(deg = 30.0), r[0], r[1]), .1f)
        }
    }

    @Test fun `la malla cabe en indices de 16 bits y sin filtro queda intacta`() {
        val mesh = WarpMesh()
        assertTrue(mesh.vertexCount <= 65536)
        mesh.update(ArFilter.MEEP, listOf(cat()), 1000, 1000)
        assertTrue(!mesh.texCoords.contentEquals(mesh.positions))
        mesh.update(ArFilter.NONE, listOf(cat()), 1000, 1000)
        assertArrayEquals(mesh.positions, mesh.texCoords, 0f)
    }
}
