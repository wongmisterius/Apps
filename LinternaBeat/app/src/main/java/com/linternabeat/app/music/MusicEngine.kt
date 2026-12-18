package com.linternabeat.app.music

import com.linternabeat.app.audio.AudioInput
import com.linternabeat.app.audio.BeatDetector
import com.linternabeat.app.data.Prefs
import com.linternabeat.app.map.CustomMap
import com.linternabeat.app.map.FlashMap
import com.linternabeat.app.map.MapRecorder
import com.linternabeat.app.map.SongClock
import com.linternabeat.app.map.TrackMeta
import com.linternabeat.app.torch.TorchController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.locks.LockSupport
import kotlin.math.max
import kotlin.math.min

enum class AudioSourceType(val label: String) {
    MIC("Micrófono"), VISUALIZER("Audio interno"), PLAYBACK("Captura")
}

enum class SyncMode(val label: String) {
    /** Destello en cada golpe detectado. */
    REACTIVE("Reactivo"),
    /** Rejilla de BPM con fase bloqueada (predice los beats). */
    BEAT("Al ritmo"),
    /** Al ritmo + estrobo en drops, reactivo en breakdowns. */
    AUTO("Auto / Drop"),
}

data class MusicSettings(
    val source: AudioSourceType = AudioSourceType.MIC,
    val mode: SyncMode = SyncMode.AUTO,
    /** Destellos por beat en modo "Al ritmo": 0.5, 1, 2, 4. */
    val subdivision: Float = 1f,
    val flashMs: Int = 45,
    /** 0..1 (UI). */
    val sensitivity: Float = 0.55f,
    val focus: BeatDetector.Focus = BeatDetector.Focus.KICK,
    val brightness: Float = 1f,
    /** Adelanta el destello para compensar la latencia del flash/audio. */
    val latencyMs: Int = 40,
    val screenFlash: Boolean = true,
    val pauseWithPlayer: Boolean = true,
    val useSongBpm: Boolean = true,
    val dynamicBrightness: Boolean = true,
    /** Destellar desde el mapa guardado cuando es confiable. */
    val useMaps: Boolean = true,
    /** Grabar intentos de mapeo mientras suena la canción. */
    val recordMaps: Boolean = true,
)

data class MusicState(
    val running: Boolean = false,
    val source: AudioSourceType? = null,
    val bpm: Float = 0f,
    val confidence: Float = 0f,
    val manualBpm: Float = 0f,
    val songBpm: Float = 0f,
    val energy: Float = 0f,
    val beats: Long = 0,
    val drop: Boolean = false,
    val breakdown: Boolean = false,
    val paused: Boolean = false,
    val usingMap: Boolean = false,
    val usingCustom: Boolean = false,
    val recording: Boolean = false,
    val error: String? = null,
)

class MusicEngine(private val torch: TorchController, private val prefs: Prefs) {
    val detector = BeatDetector()

    private val _settings = MutableStateFlow(prefs.loadMusic())
    val settings: StateFlow<MusicSettings> = _settings.asStateFlow()

    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()

    /** true mientras el destello está encendido (para el flash de pantalla). */
    private val _flash = MutableStateFlow(false)
    val flash: StateFlow<Boolean> = _flash.asStateFlow()

    @Volatile private var running = false
    @Volatile private var pendingStrength = -1f
    @Volatile var playerPaused = false
    @Volatile private var songBpm = 0f
    private var input: AudioInput? = null
    private var thread: Thread? = null
    private val taps = ArrayDeque<Long>()

    /** Grabador de intentos de mapeo (lo asigna MapManager). */
    @Volatile var recorder: MapRecorder? = null
    @Volatile private var songClock: SongClock? = null
    @Volatile private var trackKey: String? = null
    @Volatile private var map: FlashMap? = null
    @Volatile private var custom: CustomMap? = null

    init {
        apply(_settings.value)
        detector.onOnset = { t, s ->
            pendingStrength = s
            recorder?.onOnset(t, s)
        }
    }

    fun setTrack(meta: TrackMeta?, clock: SongClock?) {
        trackKey = meta?.key
        songClock = clock
        recorder?.setTrack(meta, clock)
    }

    fun setMap(key: String?, m: FlashMap?) {
        if (key == null || key == trackKey) map = m
    }

    /** Mapa personalizado: tiene prioridad sobre el automático. */
    fun setCustom(key: String?, c: CustomMap?) {
        if (key == null || key == trackKey) custom = c
    }

    fun update(transform: (MusicSettings) -> MusicSettings) {
        val n = transform(_settings.value)
        _settings.value = n
        prefs.saveMusic(n)
        apply(n)
    }

    private fun apply(s: MusicSettings) {
        detector.thresholdK = 2.6f - 2f * s.sensitivity
        detector.focus = s.focus
        detector.referenceBpm = if (s.useSongBpm) songBpm else 0f
    }

    fun setSongBpm(bpm: Float) {
        songBpm = bpm
        apply(_settings.value)
        _state.update { it.copy(songBpm = bpm) }
    }

    fun setError(msg: String?) = _state.update { it.copy(error = msg) }

    /** @return null si arrancó bien, o el mensaje de error. */
    @Synchronized
    fun start(source: AudioSourceType, newInput: AudioInput): String? {
        stop()
        detector.reset()
        if (detector.forcedBpm > 0f) {
            detector.setAnchor(System.nanoTime(), (60e9 / detector.forcedBpm).toLong())
        }
        running = true
        thread = Thread(::flashLoop, "flash-sync").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
        return try {
            newInput.start { m, hz, t -> detector.process(m, hz, t) }
            input = newInput
            _state.update { it.copy(running = true, source = source, error = null, beats = 0) }
            null
        } catch (e: Exception) {
            val msg = e.message ?: "No se pudo iniciar el audio"
            stop()
            _state.update { it.copy(error = msg) }
            msg
        }
    }

    @Synchronized
    fun stop() {
        recorder?.finish()
        running = false
        input?.stop()
        input = null
        thread?.join(300)
        thread = null
        torch.set(false)
        _flash.value = false
        _state.update { it.copy(running = false, drop = false, breakdown = false) }
    }

    // ---------- Tap tempo ----------

    fun tap() {
        val now = System.nanoTime()
        if (taps.isNotEmpty() && now - taps.last() > 2_000_000_000L) taps.clear()
        taps.addLast(now)
        while (taps.size > 8) taps.removeFirst()
        if (taps.size >= 3) {
            val avg = (taps.last() - taps.first()) / (taps.size - 1)
            setManualBpm(60e9f / avg, anchor = now)
        }
    }

    fun nudgeManual(delta: Float) {
        val base = detector.forcedBpm.takeIf { it > 0f } ?: _state.value.bpm.takeIf { it > 0f } ?: 128f
        setManualBpm((base + delta).coerceIn(60f, 200f), anchor = detector.tempo?.anchorNanos ?: System.nanoTime())
    }

    fun setManualBpm(bpm: Float, anchor: Long = System.nanoTime()) {
        detector.forcedBpm = bpm
        detector.setAnchor(anchor, (60e9 / bpm).toLong())
        _state.update { it.copy(manualBpm = bpm) }
    }

    fun clearManual() {
        detector.forcedBpm = 0f
        taps.clear()
        _state.update { it.copy(manualBpm = 0f) }
    }

    // ---------- Bucle de destellos ----------

    private fun flashLoop() {
        var on = false
        var offAt = 0L
        var lastFire = 0L
        var lastUi = 0L
        var lastRec = 0L
        var beats = 0L
        var dropUntil = 0L
        var breakdownSince = 0L
        var inBreakdown = false
        // Reproducción desde mapa automático
        var mapRef: FlashMap? = null
        var mapIdx = 0
        var lastLook = -1.0
        // Reproducción desde mapa personalizado
        var customRef: CustomMap? = null
        var cIdx = 0
        var lastCLook = -1.0

        while (running) {
            val now = System.nanoTime()
            val s = _settings.value
            if (on && now >= offAt) {
                torch.set(false)
                on = false
                _flash.value = false
            }

            val clock = songClock
            val forced = detector.forcedBpm > 0f
            val liveStrength = pendingStrength
            pendingStrength = -1f
            val paused = s.pauseWithPlayer && playerPaused

            val c = custom?.takeIf { s.useMaps && it.size > 0 }
            val usingCustom = c != null && clock != null && clock.playing
            val m = map?.takeIf { s.useMaps && it.reliable }
            val usingMap = !usingCustom && m != null && clock != null && clock.playing

            var tempo: BeatDetector.Tempo? = null
            var ratio: Float
            if (usingCustom) {
                // Flashes exactos del mapa personalizado (inicio, duración e intensidad propios).
                val look = clock!!.posAt(now) + s.latencyMs
                ratio = m?.energyAt(look) ?: detector.energyRatio
                if (c !== customRef || look < lastCLook - 100 || look - lastCLook > 1000) {
                    customRef = c
                    cIdx = c!!.lowerBound(look)
                } else {
                    while (cIdx < c!!.size && c.at[cIdx] <= look) {
                        if (look - c.at[cIdx] < 80 && !paused) {
                            torch.set(true, torch.levelFor(max(0.05f, s.brightness * c.level[cIdx])))
                            on = true
                            offAt = max(offAt, now + c.dur[cIdx] * 1_000_000L)
                            lastFire = now
                            beats++
                            _flash.value = true
                        }
                        cIdx++
                    }
                }
                lastCLook = look
            } else {
                customRef = null
                lastCLook = -1.0
                var strength = -1f
                if (usingMap) {
                    // Todo sale del mapa + posición de la canción; no hace falta detectar.
                    val pos = clock!!.posAt(now)
                    val look = pos + s.latencyMs
                    ratio = m!!.energyAt(look)
                    tempo = if (m.bpm > 0f && m.gridFit >= 0.5f) {
                        BeatDetector.Tempo(
                            m.bpm, 1f,
                            anchorNanos = now - ((pos - m.beatOffsetMs) * 1e6).toLong(),
                            periodNanos = (60000.0 / m.bpm * 1e6).toLong(),
                        )
                    } else null
                    if (m !== mapRef || look < lastLook - 100 || look - lastLook > 1000) {
                        mapRef = m
                        mapIdx = m.lowerBound(look)
                    } else {
                        while (mapIdx < m.onsetMs.size && m.onsetMs[mapIdx] <= look) {
                            if (look - m.onsetMs[mapIdx] < 80) strength = m.strength[mapIdx]
                            mapIdx++
                        }
                    }
                    lastLook = look
                } else {
                    mapRef = null
                    lastLook = -1.0
                    tempo = detector.tempo?.takeIf { forced || it.confidence >= 0.25f }
                    ratio = detector.energyRatio
                    strength = liveStrength
                }

                // Breakdown (sin bombo) -> Drop (vuelve el bombo tras >2.5 s): estrobo 8 beats.
                if (ratio < 0.4f) {
                    if (!inBreakdown) { inBreakdown = true; breakdownSince = now }
                } else if (ratio > 0.8f && inBreakdown) {
                    inBreakdown = false
                    if (now - breakdownSince > 2_500_000_000L && tempo != null) {
                        dropUntil = now + tempo.periodNanos * 8
                    }
                }

                var fire = -1f
                var interval = 150_000_000L
                if (!paused) {
                    val useGrid = tempo != null && s.mode != SyncMode.REACTIVE &&
                        !(s.mode == SyncMode.AUTO && inBreakdown)
                    if (!useGrid) {
                        if (strength >= 0f) fire = strength
                    } else {
                        val subdiv = when (s.mode) {
                            SyncMode.AUTO -> when {
                                now < dropUntil -> 4f
                                ratio > 1.35f -> 2f
                                else -> 1f
                            }
                            else -> s.subdivision
                        }
                        val tick = (tempo!!.periodNanos / subdiv).toLong()
                        interval = tick
                        val lat = s.latencyMs * 1_000_000L
                        val k = Math.floorDiv(now + lat - tempo.anchorNanos, tick)
                        val tickT = tempo.anchorNanos + k * tick - lat
                        if (now - tickT < tick / 4 && now - lastFire > tick * 6 / 10) {
                            fire = min(1f, 0.55f + 0.45f * ratio)
                        }
                    }
                }
                if (fire >= 0f) {
                    val dur = min(s.flashMs * 1_000_000L, interval / 2)
                    val frac = if (s.dynamicBrightness) s.brightness * (0.35f + 0.65f * fire) else s.brightness
                    torch.set(true, torch.levelFor(max(0.05f, frac)))
                    on = true
                    offAt = now + dur
                    lastFire = now
                    beats++
                    _flash.value = true
                }
            }

            // Grabación de intentos (solo mientras el mapa automático no sea confiable).
            val rec = recorder
            if (rec != null && now - lastRec > 100_000_000L) {
                lastRec = now
                rec.enabled = s.recordMaps && (map?.reliable != true || map?.needsAlignment == true)
                val t = detector.tempo
                rec.tick(now, detector.energyRatio, t?.bpm ?: 0f, if (forced) 0f else t?.confidence ?: 0f)
            }

            if (now - lastUi > 100_000_000L) {
                lastUi = now
                val t = if (usingMap) tempo else if (usingCustom) null else detector.tempo
                _state.update {
                    it.copy(
                        bpm = if (usingCustom) (m?.bpm ?: detector.tempo?.bpm ?: 0f) else t?.bpm ?: 0f,
                        confidence = if (forced || usingMap || usingCustom) 1f else t?.confidence ?: 0f,
                        energy = ratio,
                        beats = beats,
                        drop = now < dropUntil,
                        breakdown = inBreakdown,
                        paused = paused,
                        usingMap = usingMap,
                        usingCustom = usingCustom,
                        recording = rec?.isRecording == true,
                    )
                }
            }
            LockSupport.parkNanos(1_000_000L)
        }
        recorder?.finish()
        if (on) torch.set(false)
        _flash.value = false
        _state.update { it.copy(usingMap = false, usingCustom = false, recording = false) }
    }
}
