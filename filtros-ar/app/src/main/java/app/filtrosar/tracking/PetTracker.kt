package app.filtrosar.tracking

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import app.filtrosar.geometry.FaceGeometry
import app.filtrosar.geometry.Species
import com.google.ai.edge.litert.Accelerator
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector.ObjectDetectorOptions
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Detecta y sigue caras de gatos y perros:
 *  1. EfficientDet encuentra al animal (cada pocos cuadros).
 *  2. Un localizador ubica su cara (solo cuando el animal es nuevo).
 *  3. Un modelo de puntos faciales la sigue en cada cuadro, recortando según el cuadro anterior.
 *
 * Debe crearse, usarse y cerrarse siempre en el mismo hilo (requisito del contexto GPU).
 */
class PetTracker(context: Context) : AutoCloseable {

    private class Track(val species: Species, var animal: RectF, var face: RectF) {
        var geometry: FaceGeometry? = null
        var unconfirmed = 0
        var lost = false
    }

    private val appContext = context.applicationContext
    private val open = ArrayList<AutoCloseable>()
    private val detector: ObjectDetector
    private val localizers: Map<Species, CropModel>
    private val landmarks: Map<Species, CropModel>
    private val tracks = ArrayList<Track>()
    private var frame = 0

    init {
        try {
            detector = ObjectDetector.createFromOptions(
                appContext,
                ObjectDetectorOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("efficientdet_lite0.tflite").build())
                    .setRunningMode(RunningMode.IMAGE)
                    .setCategoryAllowlist(listOf("cat", "dog"))
                    .setScoreThreshold(KEEP_SCORE)
                    .setMaxResults(4)
                    .build(),
            ).also(open::add)
            localizers = SPECIES.mapValues { (_, name) -> cpu("${name}_face_localizer.tflite", 224).also(open::add) }
            landmarks = SPECIES.mapValues { (_, name) -> fastest("${name}_face_landmarks_full.tflite", 384).also(open::add) }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun cpu(asset: String, size: Int) = CropModel(appContext.assets, asset, size, Accelerator.CPU)

    /**
     * Usa la GPU solo si da el mismo resultado que la CPU y es más rápida. Algunos drivers
     * cierran la app al compilar el modelo: si pasó, la marca queda guardada y no se reintenta.
     */
    private fun fastest(asset: String, size: Int): CropModel {
        val cpu = cpu(asset, size)
        val prefs = appContext.getSharedPreferences("gpu", Context.MODE_PRIVATE)
        if (prefs.getBoolean(GPU_PENDING, false)) return cpu
        prefs.edit().putBoolean(GPU_PENDING, true).commit()
        var gpu: CropModel? = null
        try {
            gpu = CropModel(appContext.assets, asset, size, Accelerator.GPU)
            val probe = FloatArray(size * size * 3) { (it / 3 % size) / size.toFloat() * (it % 3 + 1) / 3f }
            fun time(m: CropModel): Pair<FloatArray, Long> {
                m.infer(probe)
                val t = SystemClock.elapsedRealtimeNanos()
                val out = m.infer(probe)
                return out to SystemClock.elapsedRealtimeNanos() - t
            }
            val (expected, cpuTime) = time(cpu)
            val (actual, gpuTime) = time(gpu)
            val error = expected.indices.maxOf { abs(expected[it] - actual[it]) }
            Log.i(TAG, "$asset: CPU ${cpuTime / 1_000_000} ms, GPU ${gpuTime / 1_000_000} ms, diferencia $error")
            if (error < 0.03f && gpuTime < cpuTime) {
                cpu.close()
                return gpu
            }
            gpu.close()
        } catch (e: Exception) {
            Log.w(TAG, "$asset sin GPU", e)
            gpu?.close()
        } finally {
            prefs.edit().putBoolean(GPU_PENDING, false).commit()
        }
        return cpu
    }

    fun process(image: Bitmap): List<FaceGeometry> {
        val period = if (tracks.isEmpty()) SEARCH_PERIOD else CONFIRM_PERIOD
        if (frame++ % period == 0) detect(image)
        for (track in tracks) follow(track, image)
        tracks.removeAll { it.lost }
        return tracks.mapNotNull { it.geometry }
    }

    private fun detect(image: Bitmap) {
        val pending = tracks.toMutableList()
        for (d in detector.detect(BitmapImageBuilder(image).build()).detections()) {
            val category = d.categories().first()
            val box = RectF(d.boundingBox())
            val known = pending.filter { overlap(it.animal, box) > 0.3f }.maxByOrNull { overlap(it.animal, box) }
            if (known != null) {
                known.animal = box
                known.unconfirmed = 0
                pending -= known
                continue
            }
            val duplicate = tracks.any { overlap(it.animal, box) > 0.3f || box.contains(it.face.centerX(), it.face.centerY()) }
            if (duplicate || category.score() < NEW_SCORE || tracks.size >= MAX_PETS) continue
            val species = if (category.categoryName() == "cat") Species.CAT else Species.DOG
            tracks += Track(species, box, locateFace(species, image, box))
        }
        for (t in pending) if (++t.unconfirmed >= 3) t.lost = true
        tracks.removeAll { it.lost }
    }

    private fun locateFace(species: Species, image: Bitmap, animal: RectF): RectF {
        val half = maxOf(animal.width(), animal.height()) * 0.55f
        val square = RectF(
            animal.centerX() - half, animal.centerY() - half, animal.centerX() + half, animal.centerY() + half,
        )
        val b = localizers.getValue(species).run(image, square)
        // Este modelo entrega las X invertidas (derecha, arriba, izquierda, abajo).
        val face = RectF(
            square.left + minOf(b[0], b[2]) * half * 2, square.top + minOf(b[1], b[3]) * half * 2,
            square.left + maxOf(b[0], b[2]) * half * 2, square.top + maxOf(b[1], b[3]) * half * 2,
        )
        face.inset(-0.1f * face.width(), -0.1f * face.height())
        return face
    }

    private fun follow(track: Track, image: Bitmap) {
        if (track.face.width() < MIN_FACE || track.face.height() < MIN_FACE) {
            track.lost = true
            return
        }
        val xy = landmarks.getValue(track.species).run(image, track.face)
        for (i in xy.indices step 2) {
            xy[i] = track.face.left + xy[i] * track.face.width()
            xy[i + 1] = track.face.top + xy[i + 1] * track.face.height()
        }
        val raw = if (track.species == Species.CAT) FaceGeometry.cat(xy) else FaceGeometry.dog(xy)

        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in xy.indices step 2) {
            l = minOf(l, xy[i]); r = maxOf(r, xy[i])
            t = minOf(t, xy[i + 1]); b = maxOf(b, xy[i + 1])
        }
        // Mismo encuadre que produce el localizador, medido sobre los puntos.
        val halfW = (r - l) * 0.71f
        val halfH = (b - t) * 0.71f
        val cx = (l + r) / 2
        val cy = (t + b) / 2 + (b - t) * 0.05f
        track.face = RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)

        val eyes = hypot(raw.right.x - raw.left.x, raw.right.y - raw.left.y)
        val plausible = eyes > (r - l) * 0.12f && cx in 0f..image.width.toFloat() && cy in 0f..image.height.toFloat()
        if (plausible) track.geometry = raw.smoothedFrom(track.geometry) else track.lost = true
    }

    private fun overlap(a: RectF, b: RectF): Float {
        val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (w <= 0 || h <= 0) return 0f
        return w * h / (a.width() * a.height() + b.width() * b.height() - w * h)
    }

    override fun close() = open.forEach { it.close() }

    private companion object {
        const val TAG = "PetTracker"
        const val GPU_PENDING = "compilando"
        const val NEW_SCORE = 0.45f
        const val KEEP_SCORE = 0.25f
        const val SEARCH_PERIOD = 4
        const val CONFIRM_PERIOD = 10
        const val MAX_PETS = 2
        const val MIN_FACE = 24f
        val SPECIES = mapOf(Species.CAT to "cat", Species.DOG to "dog")
    }
}
