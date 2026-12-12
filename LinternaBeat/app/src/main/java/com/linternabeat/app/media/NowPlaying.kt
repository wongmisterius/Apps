package com.linternabeat.app.media

import android.graphics.Bitmap
import com.linternabeat.app.data.Prefs
import com.linternabeat.app.music.MusicEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val SPOTIFY_PACKAGE = "com.spotify.music"

data class NowPlaying(
    val packageName: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val isPlaying: Boolean,
    val art: Bitmap?,
) {
    val isSpotify get() = packageName == SPOTIFY_PACKAGE
    val key get() = "${artist.trim()}|${title.trim()}".lowercase()
}

sealed interface BpmLookupState {
    data object Idle : BpmLookupState
    data object Loading : BpmLookupState
    data object NoApiKey : BpmLookupState
    data object NotFound : BpmLookupState
    data class Found(val bpm: Float, val source: String) : BpmLookupState
    data class Error(val message: String) : BpmLookupState
}

/** Canción actual (vía MediaSession) + búsqueda de su BPM. */
class NowPlayingRepository(
    private val prefs: Prefs,
    private val engine: MusicEngine,
    private val scope: CoroutineScope,
) {
    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val _lookup = MutableStateFlow<BpmLookupState>(BpmLookupState.Idle)
    val lookup: StateFlow<BpmLookupState> = _lookup.asStateFlow()

    private var lastKey: String? = null
    private var job: Job? = null

    fun publish(np: NowPlaying?) {
        _nowPlaying.value = np
        engine.playerPaused = np != null && !np.isPlaying
        val key = np?.key
        if (key != lastKey) {
            lastKey = key
            refreshLookup()
        }
    }

    fun refreshLookup() {
        job?.cancel()
        engine.setSongBpm(0f)
        val np = _nowPlaying.value
        if (np == null || np.title.isBlank()) {
            _lookup.value = BpmLookupState.Idle
            return
        }
        job = scope.launch { lookup(np) }
    }

    /** Guarda el BPM (detectado o manual) para esta canción. */
    fun saveBpmForCurrent(bpm: Float) {
        val np = _nowPlaying.value ?: return
        val rounded = Math.round(bpm * 10f) / 10f
        prefs.cacheBpm(np.key, rounded)
        _lookup.value = BpmLookupState.Found(rounded, "guardado")
        engine.setSongBpm(rounded)
    }

    private suspend fun lookup(np: NowPlaying) {
        prefs.cachedBpm(np.key)?.let {
            _lookup.value = BpmLookupState.Found(it, "guardado")
            engine.setSongBpm(it)
            return
        }
        val apiKey = prefs.apiKey
        if (apiKey.isBlank()) {
            _lookup.value = BpmLookupState.NoApiKey
            return
        }
        _lookup.value = BpmLookupState.Loading
        val result = withContext(Dispatchers.IO) {
            runCatching { BpmLookup.search(apiKey, np.title, np.artist) }
        }
        result.fold(
            onSuccess = { bpm ->
                if (bpm != null) {
                    prefs.cacheBpm(np.key, bpm)
                    _lookup.value = BpmLookupState.Found(bpm, "GetSongBPM")
                    engine.setSongBpm(bpm)
                } else {
                    _lookup.value = BpmLookupState.NotFound
                }
            },
            onFailure = { _lookup.value = BpmLookupState.Error(it.message ?: "Error de red") },
        )
    }
}
