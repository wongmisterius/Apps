package com.linternabeat.app.audio

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Detector de golpes + estimador de BPM y fase, optimizado para música electrónica
 * (bombo 4x4). Trabaja sobre espectros de magnitud, así sirve tanto para PCM
 * (micrófono / captura) como para el FFT del Visualizer.
 *
 * - Onsets: spectral flux (log) ponderado hacia la banda del bombo + umbral adaptativo.
 * - Tempo: autocorrelación de la envolvente de onsets (100 Hz, 8 s) con prior centrado en techno.
 * - Fase: comb sobre los últimos 4 s, suavizada (PLL simple) para predecir los próximos beats.
 */
class BeatDetector {

    enum class Focus { KICK, FULL }

    data class Tempo(
        val bpm: Float,
        val confidence: Float,
        /** Instante (System.nanoTime) de un beat de referencia. */
        val anchorNanos: Long,
        val periodNanos: Long,
    )

    companion object {
        const val ENV_STEP_NS = 10_000_000L // envolvente a 100 Hz
        private const val ENV_LEN = 1200
        private const val TEMPO_WINDOW = 800
        private const val PHASE_WINDOW = 400
        private const val MIN_ENV_FOR_TEMPO = 300
        private const val TEMPO_EVERY_NS = 500_000_000L
        private const val THRESH_WINDOW_NS = 1_500_000_000L
        const val MIN_BPM = 70f
        const val MAX_BPM = 190f
        private const val LAG_SCALE = 6000f // 60 s * 100 Hz
    }

    /** k en umbral = media + k * desvío. Menor = más sensible. */
    @Volatile var thresholdK = 1.5f
    @Volatile var focus = Focus.KICK
    /** BPM conocido de la canción (0 = desconocido). Se usa como prior fuerte. */
    @Volatile var referenceBpm = 0f
    /** BPM forzado (tap tempo). 0 = automático. */
    @Volatile var forcedBpm = 0f

    @Volatile var tempo: Tempo? = null
        private set
    /** Energía de graves corto plazo / largo plazo (≈1 normal, <0.4 breakdown). */
    @Volatile var energyRatio = 0f
        private set

    var onOnset: ((tNanos: Long, strength: Float) -> Unit)? = null

    private var prevLog = FloatArray(0)

    private val env = FloatArray(ENV_LEN)
    private var envT0 = Long.MIN_VALUE
    private var envLastIdx = -1L
    private var envLastVal = 0f

    private val histVal = FloatArray(256)
    private val histT = LongArray(256)
    private var histPos = 0
    private var histCount = 0

    private var f1 = 0f
    private var f2 = 0f
    private var t1 = 0L
    private var lastT = 0L
    private var lastOnset = 0L
    private var shortE = 0f
    private var longE = 0f
    private var lastTempoCalc = 0L
    private val bpmHist = ArrayDeque<Float>()

    @Synchronized
    fun reset() {
        prevLog = FloatArray(0)
        env.fill(0f)
        envT0 = Long.MIN_VALUE
        envLastIdx = -1L
        envLastVal = 0f
        histPos = 0; histCount = 0
        f1 = 0f; f2 = 0f; t1 = 0L; lastT = 0L; lastOnset = 0L
        shortE = 0f; longE = 0f
        lastTempoCalc = 0L
        bpmHist.clear()
        tempo = null
        energyRatio = 0f
    }

    /** Fija la rejilla manualmente (tap tempo). */
    @Synchronized
    fun setAnchor(tNanos: Long, periodNanos: Long) {
        tempo = Tempo(60e9f / periodNanos, 1f, tNanos, periodNanos)
    }

    /**
     * @param mags magnitudes normalizadas (~0..1) de bins 0..N/2
     * @param binHz resolución en Hz de cada bin
     * @param tNanos instante (System.nanoTime) que representa el frame
     */
    @Synchronized
    fun process(mags: FloatArray, binHz: Float, tNanos: Long) {
        val n = mags.size
        if (prevLog.size != n) {
            prevLog = FloatArray(n) { ln1p(1000f * mags[it]) }
            lastT = tNanos
            return
        }
        val kickHi = max(1, ceil(150f / binHz).toInt()).coerceAtMost(n - 1)
        val midHi = max(kickHi + 1, (300f / binHz).toInt()).coerceAtMost(n - 1)
        val top = min(n - 1, (9000f / binHz).toInt())

        var fk = 0f; var fm = 0f; var fh = 0f; var lowE = 0f
        for (i in 1..top) {
            val m = mags[i]
            val lm = ln1p(1000f * m)
            val d = lm - prevLog[i]
            prevLog[i] = lm
            val pos = if (d > 0f) d else 0f
            when {
                i <= kickHi -> { fk += pos; lowE += m * m }
                i <= midHi -> fm += pos
                else -> fh += pos
            }
        }
        fk /= kickHi
        fm /= max(1, midHi - kickHi)
        fh /= max(1, top - midHi)
        val flux = if (focus == Focus.KICK) fk + 0.3f * fm else fk + 0.5f * fm + 0.5f * fh

        // Energía de graves: ratio corto/largo para detectar breakdowns y drops.
        val dt = if (lastT == 0L) 0.01f else ((tNanos - lastT) / 1e9f).coerceIn(0.001f, 0.5f)
        lastT = tNanos
        if (longE == 0f) { longE = lowE; shortE = lowE }
        shortE += (lowE - shortE) * (1f - exp(-dt / 0.35f))
        longE += (lowE - longE) * (1f - exp(-dt / 6f))
        energyRatio = if (longE > 1e-9f) shortE / longE else 0f

        // Peak picking sobre el frame anterior (necesita el siguiente para saber si es máximo).
        if (histCount >= 10) {
            var sum = 0f; var cnt = 0
            for (k in 0 until histCount) {
                if (t1 - histT[k] <= THRESH_WINDOW_NS) { sum += histVal[k]; cnt++ }
            }
            if (cnt > 0) {
                val mean = sum / cnt
                var v = 0f
                for (k in 0 until histCount) {
                    if (t1 - histT[k] <= THRESH_WINDOW_NS) { val d = histVal[k] - mean; v += d * d }
                }
                val std = sqrt(v / cnt)
                val thr = mean + thresholdK * std
                val minGap = tempo?.let { (it.periodNanos * 0.35).toLong() } ?: 110_000_000L
                if (f1 > f2 && f1 >= flux && f1 > thr && f1 > 1e-3f && t1 - lastOnset > minGap) {
                    lastOnset = t1
                    val z = (f1 - thr) / (std + 1e-6f)
                    val strength = (1f - exp(-0.8f * (z + 1f))).coerceIn(0f, 1f)
                    onOnset?.invoke(t1, strength)
                }
            }
        }
        histVal[histPos] = flux
        histT[histPos] = tNanos
        histPos = (histPos + 1) % histVal.size
        if (histCount < histVal.size) histCount++
        f2 = f1; f1 = flux; t1 = tNanos

        writeEnv(tNanos, flux)

        if (tNanos - lastTempoCalc >= TEMPO_EVERY_NS) {
            lastTempoCalc = tNanos
            estimateTempo()
        }
    }

    private fun writeEnv(t: Long, v: Float) {
        if (envT0 == Long.MIN_VALUE) {
            envT0 = t; envLastIdx = 0; env[0] = v; envLastVal = v
            return
        }
        val idx = (t - envT0) / ENV_STEP_NS
        if (idx <= envLastIdx) {
            val p = (envLastIdx % ENV_LEN).toInt()
            if (v > env[p]) env[p] = v
            envLastVal = env[p]
            return
        }
        val gap = idx - envLastIdx
        if (gap > ENV_LEN) {
            // Hueco enorme (pausa del stream): reiniciar envolvente.
            env.fill(0f)
            envT0 = t; envLastIdx = 0; env[0] = v; envLastVal = v
            bpmHist.clear()
            return
        }
        for (k in 1..gap) {
            val i = envLastIdx + k
            env[(i % ENV_LEN).toInt()] = when {
                k == gap -> v
                gap > 50 -> 0f
                else -> envLastVal + (v - envLastVal) * k / gap
            }
        }
        envLastIdx = idx
        envLastVal = v
    }

    private fun envAt(i: Double): Float {
        val i0 = floor(i).toLong()
        val frac = (i - i0).toFloat()
        val a = env[(Math.floorMod(i0, ENV_LEN.toLong())).toInt()]
        val b = env[(Math.floorMod(i0 + 1, ENV_LEN.toLong())).toInt()]
        return a + (b - a) * frac
    }

    private fun tempoPrior(bpm: Float, ref: Float): Float {
        return if (ref > 0f) {
            var d = Float.MAX_VALUE
            for (c in floatArrayOf(ref, ref * 2f, ref / 2f)) d = min(d, abs(log2(bpm / c)))
            0.25f + exp(-0.5f * (d / 0.04f) * (d / 0.04f))
        } else {
            val d = log2(bpm / 128f) / 0.6f
            exp(-0.5f * d * d)
        }
    }

    private fun log2(x: Float) = ln(x) / ln(2f)

    private fun estimateTempo() {
        val avail = envLastIdx + 1
        if (avail < MIN_ENV_FOR_TEMPO) return
        val count = min(avail, TEMPO_WINDOW.toLong()).toInt()
        val start = envLastIdx - count + 1
        val x = FloatArray(count) { env[((start + it) % ENV_LEN).toInt()] }
        val mean = x.average().toFloat()
        for (i in x.indices) x[i] -= mean

        val forced = forcedBpm
        val periodSamples: Float
        val conf: Float
        if (forced > 0f) {
            periodSamples = LAG_SCALE / forced
            conf = 1f
        } else {
            val minLag = floor(LAG_SCALE / MAX_BPM).toInt()
            val maxLag = ceil(LAG_SCALE / MIN_BPM).toInt()
            val acLen = min(2 * maxLag + 2, count - 1)
            val ac = FloatArray(acLen + 1)
            for (lag in 0..acLen) {
                var s = 0f
                for (i in 0 until count - lag) s += x[i] * x[i + lag]
                ac[lag] = s / (count - lag)
            }
            if (ac[0] <= 1e-9f) {
                tempo = tempo?.copy(confidence = 0f)
                return
            }
            val ref = referenceBpm
            val score = FloatArray(maxLag + 2)
            var best = -1
            var bestS = -Float.MAX_VALUE
            for (lag in minLag..maxLag) {
                val a2 = if (2 * lag <= acLen) ac[2 * lag] else 0f
                val raw = ac[lag] + 0.5f * a2
                score[lag] = raw * tempoPrior(LAG_SCALE / lag, ref)
                if (score[lag] > bestS) { bestS = score[lag]; best = lag }
            }
            if (best < 0) return
            var lf = best.toFloat()
            if (best > minLag && best < maxLag) {
                val a = score[best - 1]; val b = score[best]; val c = score[best + 1]
                val den = a - 2f * b + c
                if (den < 0f) lf += (0.5f * (a - c) / den).coerceIn(-0.5f, 0.5f)
            }
            val c = (ac[best] / ac[0] * 1.6f).coerceIn(0f, 1f)
            if (c < 0.12f) {
                tempo = tempo?.copy(confidence = c)
                return
            }
            conf = c
            bpmHist.addLast(LAG_SCALE / lf)
            while (bpmHist.size > 7) bpmHist.removeFirst()
            val sorted = bpmHist.sorted()
            periodSamples = LAG_SCALE / sorted[sorted.size / 2]
        }

        // Fase: comb sobre la envolvente reciente, más peso a lo más nuevo.
        val phaseCount = min(count, PHASE_WINDOW)
        val endIdx = envLastIdx.toDouble()
        var bestP = 0
        var bestPs = -Float.MAX_VALUE
        val pMax = ceil(periodSamples).toInt()
        for (p in 0 until pMax) {
            var s = 0f
            var k = 0
            while (true) {
                val pos = p + k * periodSamples
                if (pos >= phaseCount) break
                s += envAt(endIdx - pos) * (1f - 0.5f * pos / phaseCount)
                k++
            }
            if (s > bestPs) { bestPs = s; bestP = p }
        }
        val beatT = envT0 + (envLastIdx - bestP) * ENV_STEP_NS
        val periodNs = (periodSamples * ENV_STEP_NS).toLong()
        val old = tempo
        val anchor = if (old != null && old.periodNanos > 0) {
            val k = ((beatT - old.anchorNanos).toDouble() / old.periodNanos).roundToLong()
            val pred = old.anchorNanos + k * old.periodNanos
            val err = beatT - pred
            pred + (err * 0.4).toLong()
        } else beatT
        tempo = Tempo(LAG_SCALE / periodSamples, conf, anchor, periodNs)
    }
}
