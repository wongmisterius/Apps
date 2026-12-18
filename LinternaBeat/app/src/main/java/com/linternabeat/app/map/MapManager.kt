package com.linternabeat.app.map

import android.content.Context
import android.net.Uri
import com.linternabeat.app.media.NowPlaying
import com.linternabeat.app.music.MusicEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MapUiState(
    val key: String? = null,
    val passes: Int = 0,
    val score: Float = 0f,
    val coverage: Float = 0f,
    val agreement: Float = 0f,
    val reliable: Boolean = false,
    val bpm: Float = 0f,
    val hits: Int = 0,
    val justSaved: Boolean = false,
    val fromFile: Boolean = false,
    val needsAlignment: Boolean = false,
    val fileMismatch: Boolean = false,
    val customCount: Int = 0,
)

/** Datos para abrir el editor de la canción actual. */
class EditorSeed(
    val meta: TrackMeta,
    val flashes: List<CustomFlash>,
    /** true si ya era un mapa personalizado; false si se generó desde el automático. */
    val wasCustom: Boolean,
    val bpm: Float,
    val beatOffsetMs: Double,
    val energy: FloatArray,
)

sealed interface FileAnalysis {
    data object Idle : FileAnalysis
    data class Running(val progress: Float) : FileAnalysis
    data class Done(val message: String, val warning: Boolean = false) : FileAnalysis
    data class Failed(val message: String) : FileAnalysis
}

/** Conecta canción actual ↔ mapa guardado ↔ motor de destellos. */
class MapManager(
    private val store: MapStore,
    private val engine: MusicEngine,
    private val scope: CoroutineScope,
) {
    private val _current = MutableStateFlow(MapUiState())
    val current: StateFlow<MapUiState> = _current.asStateFlow()

    private val _library = MutableStateFlow<List<MapSummary>>(emptyList())
    val library: StateFlow<List<MapSummary>> = _library.asStateFlow()

    private val _file = MutableStateFlow<FileAnalysis>(FileAnalysis.Idle)
    val fileAnalysis: StateFlow<FileAnalysis> = _file.asStateFlow()

    @Volatile private var currentKey: String? = null
    @Volatile private var currentMeta: TrackMeta? = null

    init {
        engine.recorder = MapRecorder { meta, pass -> onPass(meta, pass) }
        refreshLibrary()
    }

    fun onTrack(np: NowPlaying?) {
        val meta = np?.let { TrackMeta(it.key, it.title, it.artist, it.durationMs) }
        engine.setTrack(meta, np?.clock)
        if (meta?.key != currentKey) {
            currentKey = meta?.key
            currentMeta = meta
            if (_file.value !is FileAnalysis.Running) _file.value = FileAnalysis.Idle
            engine.setMap(meta?.key, null)
            engine.setCustom(meta?.key, null)
            _current.value = MapUiState(key = meta?.key)
            if (meta != null) scope.launch(Dispatchers.IO) {
                val e = store.load(meta.key)
                if (meta.key == currentKey) publish(e, justSaved = false)
            }
        }
    }

    private fun onPass(meta: TrackMeta, pass: MapPass) {
        scope.launch(Dispatchers.IO) {
            val e = store.addPass(meta, pass)
            if (meta.key == currentKey) publish(e, justSaved = true)
            refreshLibrary()
        }
    }

    private fun publish(e: MapEntry?, justSaved: Boolean) {
        val m = e?.map
        engine.setMap(e?.meta?.key, m)
        engine.setCustom(e?.meta?.key, e?.custom?.let { CustomMap(it) })
        _current.value = MapUiState(
            key = currentKey,
            passes = e?.passes?.size ?: 0,
            score = m?.score ?: 0f,
            coverage = m?.coverage ?: 0f,
            agreement = m?.agreement ?: 0f,
            reliable = m?.reliable == true,
            bpm = m?.bpm ?: 0f,
            hits = m?.onsetMs?.size ?: 0,
            justSaved = justSaved,
            fromFile = m?.fromFile == true,
            needsAlignment = m?.needsAlignment == true,
            fileMismatch = m?.fileMismatch == true,
            customCount = e?.custom?.size ?: 0,
        )
    }

    /**
     * Prepara el editor: mapa personalizado si existe; si no, los golpes del mapa automático
     * (aunque no sea confiable todavía); si no hay nada, vacío para mapear a mano.
     */
    fun editorSeed(defaultDurMs: Int): EditorSeed? {
        val meta = currentMeta ?: return null
        val e = store.load(meta.key)
        val m = e?.map
        val flashes = e?.custom ?: m?.let { map ->
            map.onsetMs.indices.map { i ->
                CustomFlash(map.onsetMs[i], defaultDurMs, (0.35f + 0.65f * map.strength[i]).coerceIn(0.05f, 1f))
            }
        } ?: emptyList()
        return EditorSeed(meta, flashes, e?.custom != null, m?.bpm ?: 0f, m?.beatOffsetMs ?: 0.0, m?.energy ?: FloatArray(0))
    }

    fun saveCustom(meta: TrackMeta, flashes: List<CustomFlash>?) {
        scope.launch(Dispatchers.IO) {
            val e = store.saveCustom(meta, flashes)
            if (meta.key == currentKey) publish(e, justSaved = true)
            refreshLibrary()
        }
    }

    fun deleteCustom() = currentMeta?.let { saveCustom(it, null) }

    /** Analiza un archivo de audio y lo guarda como mapa de la canción que suena ahora. */
    fun analyzeFile(context: Context, uri: Uri) {
        val meta = currentMeta ?: run {
            _file.value = FileAnalysis.Failed("Primero reproduce la canción en Spotify para asociar el archivo.")
            return
        }
        if (_file.value is FileAnalysis.Running) return
        _file.value = FileAnalysis.Running(0f)
        val app = context.applicationContext
        scope.launch(Dispatchers.Default) {
            try {
                val detector = engine.detector
                val r = FileMapAnalyzer.analyze(
                    app, uri, detector.thresholdK, detector.focus, detector.referenceBpm,
                ) { _file.value = FileAnalysis.Running(it) }
                val e = store.addPass(meta, r.pass)
                if (meta.key == currentKey) publish(e, justSaved = true)
                refreshLibrary()
                val diffS = if (meta.durationMs > 0) kotlin.math.abs(r.durationMs - meta.durationMs) / 1000 else 0
                val bpm = e.map?.bpm ?: 0f
                _file.value = if (diffS > 3) FileAnalysis.Done(
                    "Mapa creado, pero el archivo dura ${fmt(r.durationMs)} y la canción en Spotify " +
                        "${fmt(meta.durationMs)}. Puede ser otra versión (edit/extended).", warning = true,
                ) else FileAnalysis.Done("Mapa creado desde archivo · ${"%.1f".format(bpm)} BPM · ${e.map?.onsetMs?.size ?: 0} golpes")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _file.value = FileAnalysis.Failed(e.message ?: "No se pudo analizar el archivo")
            }
        }
    }

    private fun fmt(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

    fun deleteCurrent() = currentKey?.let { delete(it) }

    fun delete(key: String) {
        scope.launch(Dispatchers.IO) {
            store.delete(key)
            if (key == currentKey) publish(null, justSaved = false)
            refreshLibrary()
        }
    }

    fun refreshLibrary() {
        scope.launch(Dispatchers.IO) { _library.value = store.summaries() }
    }
}
