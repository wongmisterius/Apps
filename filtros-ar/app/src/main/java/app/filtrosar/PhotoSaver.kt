package app.filtrosar

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore.Images.Media
import java.io.IOException

object PhotoSaver {
    /** Guarda en Imágenes/FiltrosAR; lanza IOException si no se pudo. */
    fun save(resolver: ContentResolver, photo: Bitmap) {
        val values = ContentValues().apply {
            put(Media.DISPLAY_NAME, "filtro_${System.currentTimeMillis()}.jpg")
            put(Media.MIME_TYPE, "image/jpeg")
            put(Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/FiltrosAR")
            put(Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("MediaStore rechazó la foto")
        try {
            val written = resolver.openOutputStream(uri)?.use { photo.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            if (written != true) throw IOException("No se pudo escribir la foto")
            resolver.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e as? IOException ?: IOException(e)
        }
    }
}
