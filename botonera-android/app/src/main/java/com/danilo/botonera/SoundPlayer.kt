package com.danilo.botonera

import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File

/**
 * Un MediaPlayer por botón. Cada pulsación reinicia el sonido desde el principio,
 * así suena siempre que se presiona aunque ya estuviera sonando.
 * Botones distintos pueden sonar a la vez.
 */
class SoundPlayer {

    private val players = mutableMapOf<String, MediaPlayer>()

    fun play(id: String, file: File) {
        val existing = players[id]
        if (existing != null) {
            existing.seekTo(0)
            if (!existing.isPlaying) existing.start()
            return
        }
        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            setDataSource(file.absolutePath)
            prepare()
        }
        players[id] = mp
        mp.start()
    }

    fun release(id: String) {
        players.remove(id)?.release()
    }

    fun stopAll() {
        players.values.forEach { if (it.isPlaying) { it.pause(); it.seekTo(0) } }
    }

    fun releaseAll() {
        players.values.forEach { it.release() }
        players.clear()
    }
}
