package com.linternabeat.app

import android.app.Application
import com.linternabeat.app.data.Prefs
import com.linternabeat.app.media.NowPlayingRepository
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

    fun init(app: Application) {
        prefs = Prefs(app)
        torch = TorchController(app)
        pattern = PatternPlayer(torch, prefs, scope)
        music = MusicEngine(torch, prefs)
        nowPlaying = NowPlayingRepository(prefs, music, scope)
    }
}
