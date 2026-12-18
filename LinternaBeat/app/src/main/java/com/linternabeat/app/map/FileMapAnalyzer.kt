package com.linternabeat.app.map

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.linternabeat.app.audio.BeatDetector
import com.linternabeat.app.audio.PcmAnalyzer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/** Decodifica un archivo de audio completo y lo analiza más rápido que en tiempo real. */
object FileMapAnalyzer {

    class Result(val pass: MapPass, val durationMs: Long)

    suspend fun analyze(
        context: Context,
        uri: Uri,
        thresholdK: Float,
        focus: BeatDetector.Focus,
        referenceBpm: Float,
        onProgress: (Float) -> Unit,
    ): Result {
        val det = BeatDetector().apply {
            this.thresholdK = thresholdK
            this.focus = focus
            this.referenceBpm = referenceBpm
        }
        val onsets = ArrayList<Int>()
        val strengths = ArrayList<Float>()
        val ePos = ArrayList<Int>()
        val eVal = ArrayList<Float>()
        val bpms = ArrayList<Float>()
        var lastE = -1_000
        var lastBpmSample = -1_000
        det.onOnset = { t, s -> onsets += (t / 1_000_000L).toInt(); strengths += s }

        var analyzer: PcmAnalyzer? = null
        var samples = 0L
        var lastMs = 0
        val sink = { mags: FloatArray, binHz: Float, t: Long ->
            det.process(mags, binHz, t)
            val ms = (t / 1_000_000L).toInt()
            lastMs = ms
            if (ms - lastE >= 250) { ePos += ms; eVal += det.energyRatio; lastE = ms }
            if (ms - lastBpmSample >= 1000) {
                det.tempo?.takeIf { it.confidence >= 0.5f }?.let { bpms += it.bpm }
                lastBpmSample = ms
            }
        }

        val durationUs = decode(context, uri, onProgress) { buf, n, sr ->
            val a = analyzer ?: PcmAnalyzer(sr, { m, hz, t -> sink(m, hz, t) }).also { analyzer = it }
            samples += n
            a.feed(buf, n, samples * 1_000_000_000L / sr)
        }
        if (onsets.size < 16) error("No se detectaron golpes en el archivo")
        val sortedBpm = bpms.sorted()
        val durationMs = if (durationUs > 0) durationUs / 1000 else lastMs.toLong()
        val pass = MapPass(
            0, durationMs.toInt(),
            onsets.toIntArray(), strengths.toFloatArray(),
            ePos.toIntArray(), eVal.toFloatArray(),
            if (sortedBpm.isEmpty()) 0f else sortedBpm[sortedBpm.size / 2],
            System.currentTimeMillis(),
            fromFile = true,
        )
        return Result(pass, durationMs)
    }

    /** @return duración en µs. Entrega PCM mono float a [onPcm]. */
    private suspend fun decode(
        context: Context,
        uri: Uri,
        onProgress: (Float) -> Unit,
        onPcm: (FloatArray, Int, Int) -> Unit,
    ): Long {
        val ex = MediaExtractor()
        ex.setDataSource(context, uri, null)
        val idx = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run { ex.release(); error("El archivo no tiene audio") }
        val fmt = ex.getTrackFormat(idx)
        ex.selectTrack(idx)
        val mime = fmt.getString(MediaFormat.KEY_MIME)!!
        val durationUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
        var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var floatPcm = false

        val codec = try {
            MediaCodec.createDecoderByType(mime)
        } catch (e: Exception) {
            ex.release(); error("Formato no soportado: $mime")
        }
        codec.configure(fmt, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var mono = FloatArray(4096)
        var inEos = false
        var outEos = false
        var lastProgress = -1f
        try {
            while (!outEos) {
                coroutineContext.ensureActive()
                if (!inEos) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inEos = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = codec.outputFormat
                    sr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (oi >= 0) {
                    val out = codec.getOutputBuffer(oi)!!
                    out.position(info.offset)
                    out.limit(info.offset + info.size)
                    out.order(ByteOrder.nativeOrder())
                    val frames: Int
                    if (floatPcm) {
                        val fb = out.asFloatBuffer()
                        frames = fb.remaining() / ch
                        if (mono.size < frames) mono = FloatArray(frames)
                        for (f in 0 until frames) {
                            var acc = 0f
                            for (c in 0 until ch) acc += fb.get()
                            mono[f] = acc / ch
                        }
                    } else {
                        val sb = out.asShortBuffer()
                        frames = sb.remaining() / ch
                        if (mono.size < frames) mono = FloatArray(frames)
                        for (f in 0 until frames) {
                            var acc = 0f
                            for (c in 0 until ch) acc += sb.get()
                            mono[f] = acc / (ch * 32768f)
                        }
                    }
                    if (frames > 0) onPcm(mono, frames, sr)
                    codec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outEos = true
                    if (durationUs > 0) {
                        val p = (info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f)
                        if (p - lastProgress >= 0.01f) { onProgress(p); lastProgress = p }
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            ex.release()
        }
        return durationUs
    }
}
