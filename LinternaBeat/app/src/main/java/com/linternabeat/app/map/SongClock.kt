package com.linternabeat.app.map

/** Posición de reproducción de la canción, extrapolada desde el último PlaybackState. */
data class SongClock(
    val basePosMs: Long,
    /** System.nanoTime() correspondiente a basePosMs. */
    val baseNanos: Long,
    val speed: Float,
    val playing: Boolean,
) {
    fun posAt(tNanos: Long): Double =
        if (playing) basePosMs + (tNanos - baseNanos) / 1e6 * speed else basePosMs.toDouble()
}

data class TrackMeta(val key: String, val title: String, val artist: String, val durationMs: Long)
