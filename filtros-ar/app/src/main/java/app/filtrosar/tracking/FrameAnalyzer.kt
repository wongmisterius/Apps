package app.filtrosar.tracking

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import app.filtrosar.geometry.FaceGeometry
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Un cuadro de cámara junto con las caras halladas en ese mismo cuadro. */
class Frame(val image: Bitmap, val faces: List<FaceGeometry>, val mirrored: Boolean)

/**
 * Analiza cada cuadro y lo entrega con sus caras. Se dibuja el cuadro analizado, no el
 * más reciente, así la deformación queda pegada a la cara sin retraso.
 */
class FrameAnalyzer(
    context: Context,
    private val onPetsReady: (ok: Boolean) -> Unit,
    private val onFrame: (Frame) -> Unit,
) : ImageAnalysis.Analyzer {

    val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val petExecutor = Executors.newSingleThreadExecutor()

    /** Cámara frontal: la imagen se muestra como en un espejo. */
    @Volatile var mirrored = false

    /** Con el filtro "Normal" no hace falta buscar caras. */
    @Volatile var enabled = true

    // Solo se tocan desde [executor] y [petExecutor] respectivamente.
    private val humans by lazy { HumanTracker(context) }
    private var pets: PetTracker? = null
    @Volatile private var petsReady = false
    private var lastTimestamp = 0L

    init {
        petExecutor.execute {
            try {
                pets = PetTracker(context)
                petsReady = true
            } catch (e: Throwable) {
                Log.e(TAG, "Sin detección de mascotas", e)
            }
            onPetsReady(petsReady)
        }
    }

    override fun analyze(proxy: ImageProxy) {
        val isMirrored = mirrored
        val image = proxy.use { it.toBitmap() }
        val faces = try {
            if (enabled) findFaces(image, proxy.imageInfo.timestamp / 1_000_000) else emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Falló el análisis del cuadro", e)
            emptyList()
        }
        onFrame(Frame(image, faces, isMirrored))
    }

    private fun findFaces(image: Bitmap, timestampMs: Long): List<FaceGeometry> {
        // Al cambiar de cámara el reloj podría retroceder y MediaPipe exige que siempre avance.
        lastTimestamp = maxOf(lastTimestamp + 1, timestampMs)
        val petTask: Future<List<FaceGeometry>>? =
            if (petsReady) petExecutor.submit(Callable { pets!!.process(image) }) else null
        val people = try {
            humans.process(image, lastTimestamp)
        } finally {
            // Nunca soltar la imagen mientras el otro hilo la usa.
            petTask?.runCatching { get() }
        }
        val animals = petTask?.get().orEmpty()
        // El detector de personas a veces "ve" una cara humana en un perro o gato.
        return animals + people.filter { p -> animals.none { it.isNear(p) } }
    }

    /** Llamar cuando la cámara ya no entrega cuadros. */
    fun close() {
        executor.execute { humans.close() }
        executor.shutdown()
        petExecutor.execute { pets?.close() }
        petExecutor.shutdown()
    }

    private companion object { const val TAG = "FrameAnalyzer" }
}
