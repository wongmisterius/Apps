package com.linternabeat.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapRecorderTest {
    private val meta = TrackMeta("a|b", "b", "a", 180_000)
    private fun ms(v: Long) = v * 1_000_000L

    @Test
    fun recordsPassAndSplitsOnSeek() {
        val passes = mutableListOf<MapPass>()
        val rec = MapRecorder { _, p -> passes += p }
        rec.enabled = true
        rec.setTrack(meta, SongClock(0, 0, 1f, true))
        var nextOnset = 230L
        for (t in 0L..40_000L step 10) {
            if (t % 100 == 0L) rec.tick(ms(t), 1f, 128f, 0.9f)
            if (t >= nextOnset) { rec.onOnset(ms(t), 0.8f); nextOnset += 469 }
        }
        // Seek: la canción salta a 120 s en t=40 s
        rec.setTrack(meta, SongClock(120_000, ms(40_000), 1f, true))
        for (t in 40_000L..65_000L step 100) { rec.tick(ms(t), 1f, 128f, 0.9f); if (t % 500 == 0L) rec.onOnset(ms(t), 0.8f) }
        rec.setTrack(meta, SongClock(145_000, ms(65_000), 1f, false)) // pausa
        rec.tick(ms(65_100), 1f, 128f, 0.9f)

        assertEquals(2, passes.size)
        val p = passes[0]
        assertTrue(p.startMs <= 100 && p.endMs in 39_800..40_000)
        assertTrue("onsets=${p.onsetMs.size}", p.onsetMs.size in 83..86)
        assertEquals(128f, p.bpm)
        assertTrue(passes[1].startMs in 120_000..120_200 && passes[1].endMs >= 144_000)
    }

    @Test
    fun shortListeningIsDiscarded() {
        val passes = mutableListOf<MapPass>()
        val rec = MapRecorder { _, p -> passes += p }
        rec.enabled = true
        rec.setTrack(meta, SongClock(0, 0, 1f, true))
        for (t in 0L..10_000L step 100) { rec.tick(ms(t), 1f, 0f, 0f); rec.onOnset(ms(t), 1f) }
        rec.finish()
        assertTrue(passes.isEmpty())
    }
}
