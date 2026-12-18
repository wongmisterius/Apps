package com.linternabeat.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class MapBuilderTest {
    private val bpm = 128.0
    private val period = 60000.0 / bpm
    private val firstBeat = 230.0
    private val duration = 180_000
    private val truth = generateSequence(firstBeat) { it + period }.takeWhile { it < duration }.map { it.toInt() }.toList()

    /** Escucha simulada: jitter, latencia distinta por intento, golpes perdidos y falsos. */
    private fun pass(seed: Int, latency: Int, start: Int = 0, end: Int = duration): MapPass {
        val r = Random(seed)
        val on = ArrayList<Int>()
        for (t in truth) if (t in start..end && r.nextFloat() > 0.1f) on += t + latency + r.nextInt(-10, 11)
        repeat(((end - start) / 10_000)) { on += r.nextInt(start, end) } // falsos positivos
        on.sort()
        val e = (start until end step 250).toList()
        return MapPass(start, end, on.toIntArray(), FloatArray(on.size) { 0.8f },
            e.toIntArray(), FloatArray(e.size) { 1f }, (bpm + r.nextDouble(-0.4, 0.4)).toFloat(), 0L)
    }

    @Test
    fun onePassIsNotReliable() {
        val m = MapBuilder.build(listOf(pass(1, 40)), duration)!!
        assertFalse(m.reliable)
        assertTrue(m.score < 0.35f)
    }

    @Test
    fun partialPassesAreNotReliable() {
        val m = MapBuilder.build(listOf(pass(1, 40, 0, 60_000), pass(2, -20, 30_000, 90_000)), duration)!!
        println("parcial: cov=${m.coverage} agr=${m.agreement} score=${m.score}")
        assertFalse(m.reliable)
    }

    @Test
    fun threePassesBecomeReliable() {
        val passes = listOf(pass(1, 40), pass(2, -30), pass(3, 10, 0, 150_000))
        val m = MapBuilder.build(passes, duration)!!
        println("3 intentos: cov=${m.coverage} agr=${m.agreement} bpm=${m.bpm} off=${m.beatOffsetMs} fit=${m.gridFit} golpes=${m.onsetMs.size}")
        assertTrue(m.reliable)
        assertEquals(bpm, m.bpm.toDouble(), 0.05)
        // el mapa queda en el dominio del intento de referencia (el más largo, latencia +40 ó -30)
        val expectedOffsets = listOf(firstBeat + 40, firstBeat - 30).map { ((it % period) + period) % period }
        val err = expectedOffsets.minOf { abs(it - m.beatOffsetMs).let { d -> minOf(d, period - d) } }
        assertTrue("offset err $err", err < 15)
        assertTrue(m.onsetMs.size > truth.size * 0.85)
    }

    @Test
    fun shiftIsRecovered() {
        val a = pass(1, 0)
        val b = pass(2, 120)
        val d = MapBuilder.bestShift(a, b)
        assertTrue("shift=$d", abs(d + 120) <= 8)
    }
}
