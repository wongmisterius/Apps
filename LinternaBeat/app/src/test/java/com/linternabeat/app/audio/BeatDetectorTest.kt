package com.linternabeat.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class BeatDetectorTest {

    /** Genera PCM sintético tipo techno: bombo 4x4 + hats a contratiempo + ruido. */
    private fun synth(bpm: Double, seconds: Double, sr: Int = 44100, hats: Boolean = true, seed: Int = 1): FloatArray {
        val rnd = Random(seed)
        val n = (seconds * sr).toInt()
        val out = FloatArray(n)
        val period = 60.0 / bpm
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val tb = t % period
            // bombo: seno con caída de pitch 120->50 Hz
            val kickEnv = exp(-tb / 0.12)
            val freq = 50 + 70 * exp(-tb / 0.03)
            var s = 0.8 * kickEnv * sin(2 * PI * freq * tb)
            if (hats) {
                val th = (t + period / 2) % period
                s += 0.15 * exp(-th / 0.02) * (rnd.nextDouble() * 2 - 1)
            }
            s += 0.02 * (rnd.nextDouble() * 2 - 1)
            out[i] = s.toFloat()
        }
        return out
    }

    private fun run(bpm: Double, focus: BeatDetector.Focus = BeatDetector.Focus.KICK, ref: Float = 0f): Pair<BeatDetector, List<Long>> {
        val sr = 44100
        val det = BeatDetector().apply { this.focus = focus; referenceBpm = ref }
        val onsets = mutableListOf<Long>()
        det.onOnset = { t, _ -> onsets += t }
        val analyzer = PcmAnalyzer(sr, { m, hz, t -> det.process(m, hz, t) })
        val pcm = synth(bpm, 16.0)
        val block = 512
        var pos = 0
        val buf = FloatArray(block)
        while (pos + block <= pcm.size) {
            System.arraycopy(pcm, pos, buf, 0, block)
            pos += block
            val endNanos = pos.toLong() * 1_000_000_000L / sr
            analyzer.feed(buf, block, endNanos)
        }
        return det to onsets
    }

    @Test
    fun detects128() = checkBpm(128.0)

    @Test
    fun detects140() = checkBpm(140.0)

    @Test
    fun detects122() = checkBpm(122.0)

    @Test
    fun detects174FullFocus() = checkBpm(174.0, BeatDetector.Focus.FULL)

    @Test
    fun referenceBpmHelps() = checkBpm(132.0, ref = 132f)

    private fun checkBpm(bpm: Double, focus: BeatDetector.Focus = BeatDetector.Focus.KICK, ref: Float = 0f) {
        val (det, onsets) = run(bpm, focus, ref)
        val tempo = det.tempo
        requireNotNull(tempo) { "sin tempo" }
        println("bpm real=$bpm estimado=${tempo.bpm} conf=${tempo.confidence} onsets=${onsets.size}")
        assertEquals(bpm, tempo.bpm.toDouble(), 1.5)
        assertTrue("confianza baja ${tempo.confidence}", tempo.confidence > 0.3f)

        // Onsets en los últimos 8 s ≈ beats
        val last8 = onsets.count { it > 8_000_000_000L }
        val expected = 8 * bpm / 60
        assertTrue("onsets=$last8 esperado≈$expected", abs(last8 - expected) <= 3)

        // Fase: el ancla debe caer cerca de un beat real (con latencia de análisis < 60 ms)
        val periodNs = 60e9 / bpm
        val phaseErr = ((tempo.anchorNanos % periodNs) + periodNs) % periodNs
        val errMs = minOf(phaseErr, periodNs - phaseErr) / 1e6
        println("error de fase ${"%.1f".format(errMs)} ms")
        assertTrue("error de fase $errMs ms", errMs < 60)
    }
}
