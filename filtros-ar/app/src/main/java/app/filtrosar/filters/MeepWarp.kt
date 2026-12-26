package app.filtrosar.filters

import app.filtrosar.geometry.Eye
import app.filtrosar.geometry.FaceGeometry
import app.filtrosar.geometry.Species
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Filtro "meep": cabeza ancha con la frente casi intacta, ojos grandes, redondos y juntos,
 * hocico comprimido hasta casi desaparecer, orejas angostas y redondeadas, y un cuello
 * enorme que empieza justo debajo de los ojos.
 *
 * Proporciones medidas en el filtro de referencia, con ancho de cabeza = 1: separación entre
 * ojos 0.35, radio del ojo 0.10, coronilla a ojos 0.26 y ojos a mentón 0.12.
 *
 * Todo se calcula en el marco local de la cara (ver [FaceGeometry]).
 */
class MeepWarp(private val face: FaceGeometry, width: Int, height: Int) : Warp {

    private class Lens(
        val outU: Float, val outV: Float, val srcU: Float, val srcV: Float, val magU: Float, val magV: Float,
    )

    private val eyesOut = maxOf(-0.24f * face.chin, face.crown * 0.97f + 0.6f)
    private val crownOut = maxOf(face.crown * 0.97f, eyesOut - 0.68f)
    private val chinOut = eyesOut + 0.36f
    private val curve = verticalCurve(width, height)
    private val eyes = arrayOf(lens(face.left, -EYE_U), lens(face.right, EYE_U))

    /** Altura en la salida -> altura en la imagen original. */
    private fun verticalCurve(width: Int, height: Int): Curve {
        val nose = face.localV(face.noseX, face.noseY).coerceIn(0.25f, face.chin - 0.2f)
        val out = ArrayList<Float>()
        val src = ArrayList<Float>()
        fun knot(o: Float, s: Float) { out += o; src += s }

        val earLength = face.crown - face.earTip
        // Los extremos no se mueven. Si la cara está cerca del borde, el extremo es el propio borde:
        // así el estiramiento no pide píxeles que no existen.
        val (up, down) = face.edges(width, height)
        val top = maxOf(face.earTip - 1.6f, up).coerceAtMost(face.earTip - 0.1f)
        knot(top, top)
        if (earLength > 0.1f) knot(crownOut - earLength * 0.9f, face.earTip)
        knot(crownOut, face.crown)
        knot(eyesOut, 0f)
        knot(eyesOut + 0.22f, nose)
        knot(chinOut, face.chin)
        val bottom = minOf(face.chin + 3f, down).coerceAtLeast(face.chin + 0.1f)
        knot(bottom, bottom)
        return Curve(out.toFloatArray(), src.toFloatArray())
    }

    private fun lens(eye: Eye, outU: Float) = Lens(
        outU, eyesOut, face.localU(eye.x, eye.y), face.localV(eye.x, eye.y),
        magU = (EYE_RADIUS * face.scale / eye.halfWidth.coerceAtLeast(1f)).coerceIn(1.25f, 2f),
        magV = (EYE_RADIUS * face.scale / eye.halfHeight.coerceAtLeast(1f)).coerceIn(1.2f, MAX_MAG_V.getValue(face.species)),
    )

    override fun addOffset(x: Float, y: Float, offset: FloatArray) {
        val u = face.localU(x, y)
        val v = face.localV(x, y)
        val side = 1f - smoothstep(1.3f, 2.8f, abs(u))
        if (side == 0f) return

        // El borde inferior de la cara se arquea hacia abajo en los lados ("boca triste").
        val near = 1f - smoothstep(0f, 0.75f, abs(v - chinOut))
        val arched = v - 0.16f * minOf(u * u, 1.5f) * near
        var dv = (curve.at(arched) - v) * side

        // Cabeza y cuello más anchos; el efecto se apaga sobre la coronilla y hacia el pecho.
        val row = smoothstep(crownOut - 0.8f, crownOut + 0.2f, v) * (1f - smoothstep(chinOut + 0.4f, chinOut + 2.2f, v))
        var du = -0.14f * u * row * side

        // Orejas: angostas en la base y anchas en la punta, para que queden redondeadas.
        if (v < crownOut + 0.12f && face.earsU.isNotEmpty()) {
            val height = ((crownOut - v) / (crownOut - face.earTip).coerceAtLeast(0.2f)).coerceIn(0f, 1.2f)
            val pinch = (1.15f - 2f * height).coerceAtLeast(-0.75f) * smoothstep(crownOut + 0.12f, crownOut - 0.15f, v) *
                (1f - smoothstep(1f, 1.2f, height))
            for (ear in face.earsU) {
                val t = u - ear
                du += t * pinch * exp(-(t / EAR_WIDTH) * (t / EAR_WIDTH))
            }
        }

        for (e in eyes) {
            val ru = u - e.outU
            val rv = v - e.outV
            val distance = hypot(ru, rv)
            val w = 1f - smoothstep(EYE_RADIUS * 0.9f, EYE_RADIUS * 1.5f, distance)
            if (w == 0f) continue
            // El centro se amplía más que el borde: pupila grande, mirada de susto.
            val rho = (distance / EYE_RADIUS).coerceAtMost(1f)
            val bulge = 0.68f + 0.32f * rho * rho
            du += (e.srcU + ru * bulge / e.magU - u - du) * w
            dv += (e.srcV + rv * bulge / e.magV - v - dv) * w
        }

        offset[0] += (du * face.axisX - dv * face.axisY) * face.scale
        offset[1] += (du * face.axisY + dv * face.axisX) * face.scale
    }

    private companion object {
        const val EYE_U = 0.49f
        const val EYE_RADIUS = 0.29f
        const val EAR_WIDTH = 0.38f

        /** El ojo humano es mucho más angosto: se permite estirarlo más para que quede redondo. */
        val MAX_MAG_V = mapOf(Species.HUMAN to 2.6f, Species.CAT to 1.9f, Species.DOG to 2.3f)
    }
}
