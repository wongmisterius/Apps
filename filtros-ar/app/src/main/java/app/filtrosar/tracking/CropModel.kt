package app.filtrosar.tracking

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel

/** Modelo LiteRT que recibe un recorte cuadrado RGB en [0, 1] y devuelve un vector de floats. */
class CropModel(assets: AssetManager, asset: String, private val size: Int, accelerator: Accelerator) : AutoCloseable {

    private val model = CompiledModel.create(
        assets, asset,
        CompiledModel.Options(accelerator).apply {
            if (accelerator == Accelerator.CPU) cpuOptions = CompiledModel.CpuOptions(numThreads = 4)
        },
    )
    private val inputs = model.createInputBuffers()
    private val outputs = model.createOutputBuffers()
    private val crop = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(crop)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private val target = RectF(0f, 0f, size.toFloat(), size.toFloat())
    private val pixels = IntArray(size * size)
    private val input = FloatArray(size * size * 3)

    /** Fuera de la imagen se rellena con negro, igual que en el entrenamiento. */
    fun run(image: Bitmap, box: RectF): FloatArray {
        matrix.setRectToRect(box, target, Matrix.ScaleToFit.FILL)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(image, matrix, paint)
        crop.getPixels(pixels, 0, size, 0, 0, size, size)
        var o = 0
        for (c in pixels) {
            input[o++] = (c shr 16 and 0xFF) / 255f
            input[o++] = (c shr 8 and 0xFF) / 255f
            input[o++] = (c and 0xFF) / 255f
        }
        return infer(input)
    }

    fun infer(values: FloatArray): FloatArray {
        inputs[0].writeFloat(values)
        model.run(inputs, outputs)
        return outputs[0].readFloat()
    }

    override fun close() {
        (inputs + outputs).forEach { it.close() }
        model.close()
    }
}
