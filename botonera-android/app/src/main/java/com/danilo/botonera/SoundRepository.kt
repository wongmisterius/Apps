package com.danilo.botonera

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.util.UUID

/** Persiste la lista de botones (SharedPreferences/JSON) y los audios (filesDir/sounds). */
class SoundRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("botonera", Context.MODE_PRIVATE)
    private val soundsDir = File(context.filesDir, "sounds").apply { mkdirs() }

    fun load(): MutableList<SoundButton> =
        SoundButton.listFromJson(prefs.getString(KEY, null))
            .filter { fileFor(it).exists() }
            .toMutableList()

    fun save(list: List<SoundButton>) {
        prefs.edit().putString(KEY, SoundButton.listToJson(list)).apply()
    }

    fun fileFor(button: SoundButton) = File(soundsDir, button.fileName)

    /** Copia el audio elegido al almacenamiento interno para que siga disponible siempre. */
    fun importAudio(uri: Uri): String {
        val name = "${UUID.randomUUID()}.mp3"
        val target = File(soundsDir, name)
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "No se pudo abrir el archivo" }
            target.outputStream().use { input.copyTo(it) }
        }
        return name
    }

    fun deleteAudio(fileName: String) {
        File(soundsDir, fileName).delete()
    }

    fun displayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) return c.getString(0) }
        return uri.lastPathSegment ?: "audio.mp3"
    }

    companion object {
        private const val KEY = "buttons"
    }
}
