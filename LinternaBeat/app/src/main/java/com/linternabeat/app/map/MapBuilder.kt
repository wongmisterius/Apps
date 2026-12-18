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
    /** true = analizado desde un archivo de audio (completo y exacto). */
    val fromFile: Boolean = false,
) {
    val lengthMs get() = endMs - startMs

    fun shifted(d: Int): MapPass = if (d == 0) this else MapPass(
        startMs + d, endMs + d,
        IntArray(onsetMs.size) { onsetMs[it] + d }, strength,
        IntArray(energyMs.size) { energyMs[it] + d }, energy,
        bpm, createdAt, fromFile,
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
    val fromFile: Boolean = false,
    /** Mapa de archivo aún sin escuchar en Spotify para medir el desfase. */
    val needsAlignment: Boolean = false,
    /** La escucha en Spotify no coincide con el archivo (¿otra versión de la canción?). */
    val fileMismatch: Boolean = false,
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
        valid.filter { it.fromFile }.maxByOrNull { it.lengthMs }?.let { file ->
            return buildFromFile(file, valid.filter { !it.fromFile }, durationMs)
        }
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

        val bpms = aligned.map { it.bpm }.filter { it > 0f }.sorted()
        val bpm0 = if (bpms.isNotEmpty()) bpms[bpms.size / 2] else ioiBpm(consensus)
        val grid = fitGrid(consensus, outS.toFloatArray(), bpm0)
        val energy = buildEnergy(aligned, end)

        val reliable = aligned.size >= 2 && coverage >= MIN_COVERAGE &&
            agreement >= MIN_AGREEMENT && consensus.size >= 16
        val score = when {
            reliable -> 1f
            aligned.size < 2 -> 0.3f * singleCoverage
            else -> (0.5f * min(1f, coverage / MIN_COVERAGE) + 0.5f * min(1f, agreement / MIN_AGREEMENT)).coerceAtMost(0.99f)
        }
        return FlashMap(
            consensus, outS.toFloatArray(), grid.bpm, grid.offset, grid.fit, energy,
            coverage, agreement, aligned.size, reliable, score,
        )
    }

    /**
     * Mapa desde archivo: los golpes del archivo son la referencia. Las escuchas en vivo
     * solo sirven para medir el desfase archivo ↔ lo que suena (inicio distinto, latencia).
     */
    private fun buildFromFile(file: MapPass, live: List<MapPass>, durationMs: Int): FlashMap {
        val period = if (file.bpm > 0f) 60000.0 / file.bpm else 470.0
        val range = min(400, (0.45 * period).toInt())
        val shifts = live.mapNotNull { p ->
            val (d, c) = shiftScored(file, p, range)
            val inOverlap = p.onsetMs.count { it in file.startMs..file.endMs }
            if (c >= 8 && c >= inOverlap * 0.3) d else null
        }.sorted()
        // shiftScored alinea live+d ≈ archivo  →  archivo−d ≈ live
        val toLive = if (shifts.isEmpty()) 0 else -shifts[shifts.size / 2]
        val f = file.shifted(toLive)
        val on = f.onsetMs.sortedArray()

        var wSum = 0.0
        var aSum = 0.0
        for (p in live) {
            val pOn = p.onsetMs.sortedArray()
            val fOn = on.filter { it in p.startMs..p.endMs }.toIntArray()
            if (pOn.isEmpty() || fOn.isEmpty()) continue
            val m = countMatches(pOn, fOn, MATCH_TOL).toDouble()
            val prec = m / pOn.size
            val rec = m / fOn.size
            val f1 = if (prec + rec > 0) 2 * prec * rec / (prec + rec) else 0.0
            wSum += fOn.size; aSum += f1 * fOn.size
        }
        val agreement = if (wSum > 0) (aSum / wSum).toFloat() else 1f
        val end = max(durationMs, f.endMs)
        val grid = fitGrid(on, f.strength, if (f.bpm > 0f) f.bpm else ioiBpm(on))
        return FlashMap(
            on, f.strength, grid.bpm, grid.offset, grid.fit, buildEnergy(listOf(f), end),
            coverage = min(1f, f.lengthMs.toFloat() / end), agreement = agreement,
            passes = live.size + 1, reliable = true, score = 1f,
            fromFile = true,
            needsAlignment = live.isEmpty(),
            fileMismatch = live.isNotEmpty() && (shifts.isEmpty() || agreement < 0.5f),
        )
    }

    private class Grid(val bpm: Float, val offset: Double, val fit: Float)

    private fun fitGrid(onsets: IntArray, strength: FloatArray, bpm0: Float): Grid {
        if (bpm0 <= 0f || onsets.size < 8) return Grid(0f, 0.0, 0f)
        var period = 60000.0 / bpm0
        var sx = 0.0
        var sy = 0.0
        for (k in onsets.indices) {
            val ang = 2 * PI * (onsets[k] % period) / period
            val w = strength.getOrElse(k) { 1f }
            sx += cos(ang) * w; sy += sin(ang) * w
        }
        var off = atan2(sy, sx) / (2 * PI) * period
        var fit = 0f
        repeat(3) {
            var n = 0
            var sk = 0.0; var sp = 0.0; var skk = 0.0; var skp = 0.0
            for (pos in onsets) {
                val k = Math.round((pos - off) / period).toDouble()
                val resid = pos - (off + k * period)
                if (abs(resid) < 0.12 * period) {
                    n++; sk += k; sp += pos; skk += k * k; skp += k * pos
                }
            }
            fit = n.toFloat() / onsets.size
            if (n >= 8) {
                val den = n * skk - sk * sk
                if (den > 0) {
                    val b = (n * skp - sk * sp) / den
                    val a = (sp - b * sk) / n
                    if (abs(b / period - 1) < 0.03) { period = b; off = a }
                }
            }
        }
        return Grid((60000.0 / period).toFloat(), ((off % period) + period) % period, fit)
    }

    private fun buildEnergy(passes: List<MapPass>, end: Int): FloatArray {
        val eBins = end / FlashMap.ENERGY_BIN_MS + 1
        val eSum = DoubleArray(eBins)
        val eCnt = IntArray(eBins)
        for (p in passes) for (k in p.energyMs.indices) {
            val b = p.energyMs[k] / FlashMap.ENERGY_BIN_MS
            if (b in 0 until eBins) { eSum[b] += p.energy[k].toDouble(); eCnt[b]++ }
        }
        val energy = FloatArray(eBins)
        var last = 1f
        for (b in 0 until eBins) {
            if (eCnt[b] > 0) last = (eSum[b] / eCnt[b]).toFloat()
            energy[b] = last
        }
        return energy
    }

    /** Desplazamiento (ms) que mejor alinea [p] con [ref]. */
    internal fun bestShift(ref: MapPass, p: MapPass): Int {
        val (d, c) = shiftScored(ref, p, 200)
        return if (c >= 8) d else 0
    }

    /** (desplazamiento, coincidencias) que mejor alinea p+d con ref, d en ±range ms. */
    internal fun shiftScored(ref: MapPass, p: MapPass, range: Int): Pair<Int, Int> {
        val lo = max(ref.startMs, p.startMs)
        val hi = min(ref.endMs, p.endMs)
        if (hi - lo < 5000) return 0 to 0
        val r = ref.onsetMs.filter { it in lo..hi }.sorted().toIntArray()
        val base = p.onsetMs.filter { it in lo - range - 50..hi + range + 50 }.sorted().toIntArray()
        var best = 0
        var bestCount = -1
        val tmp = IntArray(base.size)
        for (d in -range..range step 4) {
            for (k in base.indices) tmp[k] = base[k] + d
            val c = countMatches(tmp, r, 20)
            if (c > bestCount || (c == bestCount && abs(d) < abs(best))) { bestCount = c; best = d }
        }
        return best to max(0, bestCount)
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
