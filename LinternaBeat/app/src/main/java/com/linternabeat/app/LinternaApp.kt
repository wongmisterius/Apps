package com.linternabeat.app

import android.app.Application
import com.linternabeat.app.data.Prefs
import com.linternabeat.app.map.MapManager
import com.linternabeat.app.map.MapStore
import com.linternabeat.app.media.MediaSessionTracker
import com.linternabeat.app.media.NowPlayingRepository
import com.linternabeat.app.media.NowPlayingService
import com.linternabeat.app.music.MusicEngine
import com.linternabeat.app.torch.PatternPlayer
import com.linternabeat.app.torch.TorchController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class LinternaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        AppGraph.sessions.start()
        NowPlayingService.rebind(this)
    }
}

/** Singletons de la app (sin DI para mantenerlo simple). */
object AppGraph {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var prefs: Prefs; private set
    lateinit var torch: TorchController; private set
    lateinit var pattern: PatternPlayer; private set
    lateinit var music: MusicEngine; private set
    lateinit var nowPlaying: NowPlayingRepository; private set
    lateinit var sessions: MediaSessionTracker; private set
    lateinit var maps: MapManager; private set

    fun init(app: Application) {
        prefs = Prefs(app)
        torch = TorchController(app)
        pattern = PatternPlayer(torch, prefs, scope)
        music = MusicEngine(torch, prefs)
        nowPlaying = NowPlayingRepository(prefs, music, scope)
        sessions = MediaSessionTracker(app)
        maps = MapManager(MapStore(app), music, scope)
        nowPlaying.onUpdate = { maps.onTrack(it) }
    }
}
