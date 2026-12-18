package com.linternabeat.app.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Un intento de mapeo: golpes detectados en una escucha (posiciones en ms de la canción). */
class MapPass(
    val startMs: Int,
    val endMs: Int,
    val onsetMs: IntArray,
    val strength: FloatArray,
    val energyMs: IntArray,
    val energy: FloatArray,
    val bpm: Float,
    val createdAt: Long,
) {
    val lengthMs get() = endMs - startMs

    fun shifted(d: Int): MapPass = if (d == 0) this else MapPass(
        startMs + d, endMs + d,
        IntArray(onsetMs.size) { onsetMs[it] + d }, strength,
        IntArray(energyMs.size) { energyMs[it] + d }, energy,
        bpm, createdAt,
    )
}

/** Mapa consolidado listo para reproducir. */
class FlashMap(
    val onsetMs: IntArray,
    val strength: FloatArray,
    val bpm: Float,
    /** Posición (ms) del primer beat de la rejilla, en [0, periodo). */
    val beatOffsetMs: Double,
    /** Fracción de golpes que caen sobre la rejilla de BPM. */
    val gridFit: Float,
    /** Energía de graves relativa, bins de [ENERGY_BIN_MS]. */
    val energy: FloatArray,
    val coverage: Float,
    val agreement: Float,
    val passes: Int,
    val reliable: Boolean,
    /** 0..1, 1 = confiable. */
    val score: Float,
) {
    fun energyAt(posMs: Double): Float {
        if (energy.isEmpty()) return 1f
        return energy[(posMs / ENERGY_BIN_MS).toInt().coerceIn(0, energy.size - 1)]
    }

    /** Primer índice con onsetMs >= posMs. */
    fun lowerBound(posMs: Double): Int {
        var lo = 0
        var hi = onsetMs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (onsetMs[mid] < posMs) lo = mid + 1 else hi = mid
        }
        return lo
    }

    companion object {
        const val ENERGY_BIN_MS = 500
    }
}

/**
 * Combina varios intentos en un mapa:
 * 1. Alinea cada intento con el más largo (corrige diferencias de latencia entre escuchas).
 * 2. Consenso: un golpe se confirma si aparece en ≥2 intentos y en al menos la mitad de los que cubren ese tramo.
 * 3. Confiabilidad = cobertura (tramo de la canción con ≥2 intentos) + coincidencia entre intentos.
 * 4. Ajusta una rejilla de BPM (regresión lineal) sobre los golpes confirmados.
 */
object MapBuilder {
    const val MATCH_TOL = 40
    const val MIN_COVERAGE = 0.85f
    const val MIN_AGREEMENT = 0.75f
    private const val COVER_BIN = 100

    fun build(passes: List<MapPass>, durationMs: Int): FlashMap? {
        val valid = passes.filter { it.onsetMs.isNotEmpty() && it.lengthMs > 0 }
        if (valid.isEmpty()) return null
        val ref = valid.maxBy { it.lengthMs }
        val aligned = valid.map { if (it === ref) it else it.shifted(bestShift(ref, it)) }

        val end = max(durationMs, aligned.maxOf { it.endMs })
        val bins = end / COVER_BIN + 1
        val cover = IntArray(bins)
        for (p in aligned) {
            for (b in max(0, p.startMs / COVER_BIN) until min(bins, p.endMs / COVER_BIN)) cover[b]++
        }
        fun coveringAt(ms: Int) = cover[(ms / COVER_BIN).coerceIn(0, bins - 1)]

        // ---- Consenso ----
        class Ev(val pos: Int, val s: Float, val pass: Int)
        val evs = ArrayList<Ev>()
        aligned.forEachIndexed { pi, p -> for (i in p.onsetMs.indices) evs += Ev(p.onsetMs[i], p.strength[i], pi) }
        evs.sortBy { it.pos }
        val outPos = ArrayList<Int>()
        val outS = ArrayList<Float>()
        var i = 0
        while (i < evs.size) {
            var j = i + 1
            while (j < evs.size && evs[j].pos - evs[i].pos <= MATCH_TOL) j++
            val cluster = evs.subList(i, j)
            val distinct = cluster.map { it.pass }.toSet().size
            val med = cluster.map { it.pos }.sorted()[cluster.size / 2]
            val cov = max(1, coveringAt(med))
            if (distinct >= 2 && distinct * 2 >= cov) {
                outPos += med
                outS += cluster.map { it.s }.average().toFloat()
            }
            i = j
        }
        val consensus = outPos.toIntArray()

        // ---- Cobertura y coincidencia ----
        val coverage = cover.count { it >= 2 }.toFloat() / bins
        val singleCoverage = cover.count { it >= 1 }.toFloat() / bins
        var wSum = 0.0
        var aSum = 0.0
        for (p in aligned) {
            val pOn = p.onsetMs.filter { coveringAt(it) >= 2 }.sorted().toIntArray()
            val cOn = consensus.filter { it in p.startMs..p.endMs && coveringAt(it) >= 2 }.toIntArray()
            if (cOn.isEmpty() || pOn.isEmpty()) continue
            val m = countMatches(pOn, cOn, MATCH_TOL).toDouble()
            val prec = m / pOn.size
            val rec = m / cOn.size
            val f1 = if (prec + rec > 0) 2 * prec * rec / (prec + rec) else 0.0
            wSum += cOn.size
            aSum += f1 * cOn.size
        }
        val agreement = if (wSum > 0) (aSum / wSum).toFloat() else 0f

        // ---- Rejilla de BPM ----
        var bpm = 0f
        var offset = 0.0
        var fit = 0f
        val bpms = aligned.map { it.bpm }.filter { it > 0f }.sorted()
        val bpm0 = if (bpms.isNotEmpty()) bpms[bpms.size / 2] else ioiBpm(consensus)
        if (bpm0 > 0f && consensus.size >= 8) {
            var period = 60000.0 / bpm0
            var sx = 0.0
            var sy = 0.0
            for (k in consensus.indices) {
                val ang = 2 * PI * (consensus[k] % period) / period
                sx += cos(ang) * outS[k]; sy += sin(ang) * outS[k]
            }
            var off = atan2(sy, sx) / (2 * PI) * period
            repeat(3) {
                var n = 0
                var sk = 0.0; var sp = 0.0; var skk = 0.0; var skp = 0.0
                for (pos in consensus) {
                    val k = Math.round((pos - off) / period).toDouble()
                    val resid = pos - (off + k * period)
                    if (abs(resid) < 0.12 * period) {
                        n++; sk += k; sp += pos; skk += k * k; skp += k * pos
                    }
                }
                fit = n.toFloat() / consensus.size
                if (n >= 8) {
                    val den = n * skk - sk * sk
                    if (den > 0) {
                        val b = (n * skp - sk * sp) / den
                        val a = (sp - b * sk) / n
                        if (abs(b / period - 1) < 0.03) { period = b; off = a }
                    }
                }
            }
            bpm = (60000.0 / period).toFloat()
            offset = ((off % period) + period) % period
        }

        // ---- Energía por tramo ----
        val eBins = end / FlashMap.ENERGY_BIN_MS + 1
        val eSum = DoubleArray(eBins)
        val eCnt = IntArray(eBins)
        for (p in aligned) for (k in p.energyMs.indices) {
            val b = p.energyMs[k] / FlashMap.ENERGY_BIN_MS
            if (b in 0 until eBins) { eSum[b] += p.energy[k].toDouble(); eCnt[b]++ }
        }
        val energy = FloatArray(eBins)
        var last = 1f
        for (b in 0 until eBins) {
            if (eCnt[b] > 0) last = (eSum[b] / eCnt[b]).toFloat()
            energy[b] = last
        }

        val reliable = aligned.size >= 2 && coverage >= MIN_COVERAGE &&
            agreement >= MIN_AGREEMENT && consensus.size >= 16
        val score = when {
            reliable -> 1f
            aligned.size < 2 -> 0.3f * singleCoverage
            else -> (0.5f * min(1f, coverage / MIN_COVERAGE) + 0.5f * min(1f, agreement / MIN_AGREEMENT)).coerceAtMost(0.99f)
        }
        return FlashMap(
            consensus, outS.toFloatArray(), bpm, offset, fit, energy,
            coverage, agreement, aligned.size, reliable, score,
        )
    }

    /** Desplazamiento (ms) que mejor alinea [p] con [ref]. */
    internal fun bestShift(ref: MapPass, p: MapPass): Int {
        val lo = max(ref.startMs, p.startMs)
        val hi = min(ref.endMs, p.endMs)
        if (hi - lo < 5000) return 0
        val r = ref.onsetMs.filter { it in lo..hi }.sorted().toIntArray()
        val base = p.onsetMs.filter { it in lo - 250..hi + 250 }.sorted().toIntArray()
        var best = 0
        var bestCount = -1
        val tmp = IntArray(base.size)
        for (d in -200..200 step 4) {
            for (k in base.indices) tmp[k] = base[k] + d
            val c = countMatches(tmp, r, 20)
            if (c > bestCount || (c == bestCount && abs(d) < abs(best))) { bestCount = c; best = d }
        }
        return if (bestCount >= 8) best else 0
    }

    internal fun countMatches(a: IntArray, b: IntArray, tol: Int): Int {
        var i = 0; var j = 0; var m = 0
        while (i < a.size && j < b.size) {
            val d = a[i] - b[j]
            when {
                abs(d) <= tol -> { m++; i++; j++ }
                d < 0 -> i++
                else -> j++
            }
        }
        return m
    }

    private fun ioiBpm(on: IntArray): Float {
        val iois = (1 until on.size).map { on[it] - on[it - 1] }.filter { it in 316..857 }.sorted()
        return if (iois.size >= 8) 60000f / iois[iois.size / 2] else 0f
    }
}
