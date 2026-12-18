package com.linternabeat.app.map

import kotlin.math.abs

/**
 * Graba un intento mientras suena la canción: golpes detectados + energía, en posición de
 * la canción. El intento se cierra al pausar, adelantar, cambiar de tema o detener.
 */
class MapRecorder(private val onPass: (TrackMeta, MapPass) -> Unit) {
    private var meta: TrackMeta? = null
    private var clock: SongClock? = null
    @Volatile var enabled = false

    private val onsets = ArrayList<Int>()
    private val strengths = ArrayList<Float>()
    private val energyPos = ArrayList<Int>()
    private val energyVal = ArrayList<Float>()
    private val bpms = ArrayList<Float>()
    private var segStart = -1
    private var lastPos = 0.0
    private var lastTick = 0L
    private var lastEnergy = -1

    val isRecording get() = segStart >= 0

    @Synchronized
    fun setTrack(m: TrackMeta?, c: SongClock?) {
        if (m?.key != meta?.key) finish()
        meta = m
        clock = c
    }

    @Synchronized
    fun onOnset(tNanos: Long, strength: Float) {
        val c = clock ?: return
        if (segStart < 0 || !c.playing) return
        val pos = c.posAt(tNanos).toInt()
        if (pos >= segStart) { onsets += pos; strengths += strength }
    }

    /** Llamar ~cada 100 ms desde el bucle del motor. */
    @Synchronized
    fun tick(now: Long, energy: Float, bpm: Float, confidence: Float) {
        val c = clock
        if (!enabled || c == null || meta == null || !c.playing) { finish(); return }
        val pos = c.posAt(now)
        if (segStart < 0) {
            segStart = pos.toInt(); lastPos = pos; lastTick = now; lastEnergy = -1
            return
        }
        val expected = lastPos + (now - lastTick) / 1e6 * c.speed
        if (abs(pos - expected) > 1000) {
            // Salto (adelantar/retroceder): cerrar intento y empezar otro.
            finish()
            segStart = pos.toInt(); lastPos = pos; lastTick = now; lastEnergy = -1
            return
        }
        val p = pos.toInt()
        if (lastEnergy < 0 || p - lastEnergy >= 250) { energyPos += p; energyVal += energy; lastEnergy = p }
        if (confidence >= 0.5f && bpm > 0f) bpms += bpm
        lastPos = pos
        lastTick = now
    }

    @Synchronized
    fun finish() {
        val m = meta
        val end = lastPos.toInt()
        if (m != null && segStart >= 0 && end - segStart >= 20_000 && onsets.size >= 10) {
            val sortedBpm = bpms.sorted()
            onPass(m, MapPass(
                segStart, end,
                onsets.toIntArray(), strengths.toFloatArray(),
                energyPos.toIntArray(), energyVal.toFloatArray(),
                if (sortedBpm.isEmpty()) 0f else sortedBpm[sortedBpm.size / 2],
                System.currentTimeMillis(),
            ))
        }
        segStart = -1
        onsets.clear(); strengths.clear(); energyPos.clear(); energyVal.clear(); bpms.clear()
    }
}
