package com.linternabeat.app.map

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
)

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

    @Volatile private var currentKey: String? = null

    init {
        engine.recorder = MapRecorder { meta, pass -> onPass(meta, pass) }
        refreshLibrary()
    }

    fun onTrack(np: NowPlaying?) {
        val meta = np?.let { TrackMeta(it.key, it.title, it.artist, it.durationMs) }
        engine.setTrack(meta, np?.clock)
        if (meta?.key != currentKey) {
            currentKey = meta?.key
            engine.setMap(meta?.key, null)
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
        )
    }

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
