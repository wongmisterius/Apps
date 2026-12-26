package app.filtrosar.tracking

import android.content.Context
import android.graphics.Bitmap
import app.filtrosar.geometry.FaceGeometry
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker.FaceLandmarkerOptions
import kotlin.math.hypot

class HumanTracker(context: Context) : AutoCloseable {

    private val landmarker = FaceLandmarker.createFromOptions(
        context,
        FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumFaces(3)
            .build(),
    )
    private var previous = emptyList<FaceGeometry>()

    fun process(image: Bitmap, timestampMs: Long): List<FaceGeometry> {
        val result = landmarker.detectForVideo(BitmapImageBuilder(image).build(), timestampMs)
        previous = result.faceLandmarks().map { points ->
            val xy = FloatArray(points.size * 2)
            points.forEachIndexed { i, p ->
                xy[2 * i] = p.x() * image.width
                xy[2 * i + 1] = p.y() * image.height
            }
            val face = FaceGeometry.human(xy)
            face.smoothedFrom(previous.firstOrNull { it.isNear(face) })
        }
        return previous
    }

    override fun close() = landmarker.close()
}

internal fun FaceGeometry.isNear(other: FaceGeometry) =
    hypot(originX - other.originX, originY - other.originY) < maxOf(scale, other.scale)
