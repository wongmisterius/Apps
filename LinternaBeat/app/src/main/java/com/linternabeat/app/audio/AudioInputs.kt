package com.linternabeat.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.Visualizer
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

fun interface SpectrumSink {
    fun onSpectrum(mags: FloatArray, binHz: Float, tNanos: Long)
}

interface AudioInput {
    /** Lanza excepción con mensaje legible si no se puede iniciar. */
    fun start(sink: SpectrumSink)
    fun stop()
}

/** Ventana deslizante + FFT sobre PCM mono. */
class PcmAnalyzer(
    private val sampleRate: Int,
    private val sink: SpectrumSink,
    private val frameSize: Int = 2048,
    private val hop: Int = 512,
) {
    private val fft = Fft(frameSize)
    private val window = FloatArray(frameSize) { (0.5 - 0.5 * cos(2 * PI * it / (frameSize - 1))).toFloat() }
    private val ring = FloatArray(frameSize)
    private val re = FloatArray(frameSize)
    private val im = FloatArray(frameSize)
    private val mags = FloatArray(frameSize / 2 + 1)
    private val binHz = sampleRate.toFloat() / frameSize
    private val norm = 4f / frameSize
    private var writePos = 0
    private var filled = 0
    private var sinceHop = 0

    /** @param endNanos instante en que terminó de llegar la última muestra del bloque. */
    fun feed(samples: FloatArray, count: Int, endNanos: Long) {
        for (i in 0 until count) {
            ring[writePos] = samples[i]
            writePos = (writePos + 1) % frameSize
            if (filled < frameSize) filled++
            sinceHop++
            if (sinceHop >= hop && filled == frameSize) {
                sinceHop = 0
                val remaining = count - 1 - i
                val t = endNanos - (remaining + frameSize / 2).toLong() * 1_000_000_000L / sampleRate
                analyze(t)
            }
        }
    }

    private fun analyze(t: Long) {
        for (j in 0 until frameSize) {
            re[j] = ring[(writePos + j) % frameSize] * window[j]
            im[j] = 0f
        }
        fft.transform(re, im)
        for (k in mags.indices) mags[k] = sqrt(re[k] * re[k] + im[k] * im[k]) * norm
        sink.onSpectrum(mags, binHz, t)
    }
}

/** Base para fuentes basadas en AudioRecord (micrófono o captura interna). */
abstract class AudioRecordInput : AudioInput {
    protected val sampleRate = 44100
    @Volatile private var running = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null

    protected abstract fun createRecord(bufferBytes: Int): AudioRecord

    override fun start(sink: SpectrumSink) {
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = createRecord(max(minBuf, 4096) * 2)
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw IllegalStateException("No se pudo abrir la fuente de audio")
        }
        rec.startRecording()
        record = rec
        running = true
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val analyzer = PcmAnalyzer(sampleRate, sink)
            val buf = ShortArray(512)
            val f = FloatArray(512)
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                val t = System.nanoTime()
                for (i in 0 until n) f[i] = buf[i] / 32768f
                analyzer.feed(f, n, t)
            }
        }, "audio-in").also { it.start() }
    }

    override fun stop() {
        running = false
        thread?.join(500)
        thread = null
        record?.let {
            runCatching { it.stop() }
            it.release()
        }
        record = null
    }
}

class MicInput(private val context: Context) : AudioRecordInput() {
    @SuppressLint("MissingPermission")
    override fun createRecord(bufferBytes: Int): AudioRecord {
        val am = context.getSystemService(AudioManager::class.java)
        // UNPROCESSED evita AGC / supresión de ruido que aplastan el bombo.
        val source = if (am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true")
            MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
        return AudioRecord(source, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferBytes)
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
class PlaybackCaptureInput(private val projection: MediaProjection) : AudioRecordInput() {
    @SuppressLint("MissingPermission")
    override fun createRecord(bufferBytes: Int): AudioRecord {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        return AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(config)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .build()
    }
}

/**
 * Lee la mezcla global de salida (sesión 0) vía Visualizer. No usa el micrófono pero
 * requiere RECORD_AUDIO. Algunos fabricantes lo bloquean.
 */
class VisualizerInput : AudioInput {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var visualizer: Visualizer? = null

    override fun start(sink: SpectrumSink) {
        val v = try {
            Visualizer(0)
        } catch (e: Throwable) {
            throw IllegalStateException("Este dispositivo no permite leer el audio interno. Usa Micrófono o Captura.")
        }
        try {
            v.enabled = false
            v.captureSize = Visualizer.getCaptureSizeRange()[1]
            v.scalingMode = Visualizer.SCALING_MODE_NORMALIZED
            v.enabled = true
        } catch (e: Throwable) {
            v.release()
            throw IllegalStateException("No se pudo configurar el Visualizer: ${e.message}")
        }
        visualizer = v
        running = true
        val size = v.captureSize
        val binHz = v.samplingRate / 1000f / size
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val bytes = ByteArray(size)
            val mags = FloatArray(size / 2 + 1)
            var lastHash = 0
            while (running) {
                if (v.getFft(bytes) == Visualizer.SUCCESS) {
                    val h = bytes.contentHashCode()
                    if (h != lastHash) {
                        lastHash = h
                        mags[0] = kotlin.math.abs(bytes[0].toFloat()) / 128f
                        mags[size / 2] = kotlin.math.abs(bytes[1].toFloat()) / 128f
                        for (k in 1 until size / 2) {
                            val r = bytes[2 * k].toFloat()
                            val i = bytes[2 * k + 1].toFloat()
                            mags[k] = sqrt(r * r + i * i) / 128f
                        }
                        sink.onSpectrum(mags, binHz, System.nanoTime())
                    }
                }
                try { Thread.sleep(6) } catch (_: InterruptedException) { break }
            }
        }, "visualizer-in").also { it.start() }
    }

    override fun stop() {
        running = false
        thread?.interrupt()
        thread?.join(500)
        thread = null
        visualizer?.let {
            runCatching { it.enabled = false }
            it.release()
        }
        visualizer = null
    }
}
