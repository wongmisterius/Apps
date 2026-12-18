package com.linternabeat.app.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.linternabeat.app.AppGraph
import com.linternabeat.app.map.SongClock

/**
 * Solo existe para que el usuario conceda "acceso a notificaciones", que es lo que
 * habilita leer las MediaSession. El seguimiento real lo hace [MediaSessionTracker],
 * que funciona aunque el sistema no haya enlazado este servicio (p. ej. tras actualizar la app).
 */
class NowPlayingService : NotificationListenerService() {
    override fun onListenerConnected() {
        AppGraph.sessions.start()
    }

    override fun onListenerDisconnected() {
        // Pedir que el sistema vuelva a enlazarnos (MagicOS/EMUI a veces lo sueltan).
        runCatching { requestRebind(component(this)) }
    }

    companion object {
        fun component(context: Context) = ComponentName(context, NowPlayingService::class.java)

        fun isEnabled(context: Context) =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /** Fuerza al sistema a reconectar el listener. */
        fun rebind(context: Context) {
            if (isEnabled(context)) runCatching { requestRebind(component(context)) }
        }
    }
}

/** Sigue la sesión multimedia activa (prioriza Spotify) y publica la canción actual. */
class MediaSessionTracker(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val msm = context.getSystemService(MediaSessionManager::class.java)
    private var started = false
    private var controller: MediaController? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            // Si cambia el estado, otra app pudo empezar a sonar: re-evaluar.
            pick(activeSessions())
        }
        override fun onSessionDestroyed() = pick(activeSessions())
    }

    /** Idempotente. Se llama al abrir la app, al volver a ella y al conectar el listener. */
    fun start() = handler.post {
        if (!NowPlayingService.isEnabled(context)) {
            stopInternal()
            return@post
        }
        if (!started) {
            try {
                msm.addOnActiveSessionsChangedListener(sessionsListener, NowPlayingService.component(context), handler)
                started = true
            } catch (e: SecurityException) {
                Log.w("Sessions", "sin permiso todavía: ${e.message}")
                return@post
            }
        }
        pick(activeSessions())
    }

    /** Controles del reproductor (play/pausa/buscar) para el editor. */
    fun transport(): MediaController.TransportControls? = controller?.transportControls

    private fun stopInternal() {
        if (started) runCatching { msm.removeOnActiveSessionsChangedListener(sessionsListener) }
        started = false
        controller?.unregisterCallback(callback)
        controller = null
        AppGraph.nowPlaying.publish(null)
    }

    private fun activeSessions(): List<MediaController> =
        try { msm.getActiveSessions(NowPlayingService.component(context)) } catch (_: SecurityException) { emptyList() }

    private fun pick(list: List<MediaController>?) {
        val l = list.orEmpty()
        val chosen = l.firstOrNull { it.packageName == SPOTIFY_PACKAGE && it.isPlaying() }
            ?: l.firstOrNull { it.isPlaying() }
            ?: l.firstOrNull { it.packageName == SPOTIFY_PACKAGE }
            ?: l.firstOrNull()
        if (chosen?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = chosen
            chosen?.registerCallback(callback, handler)
        }
        publish()
    }

    private fun publish() {
        val c = controller ?: return AppGraph.nowPlaying.publish(null)
        val md = c.metadata
        AppGraph.nowPlaying.publish(
            NowPlaying(
                packageName = c.packageName,
                title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
                artist = (md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty(),
                album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
                durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
                isPlaying = c.isPlaying(),
                art = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART),
                clock = clockOf(c),
            )
        )
    }

    private fun clockOf(c: MediaController): SongClock? {
        val ps = c.playbackState ?: return null
        if (ps.position < 0 || ps.lastPositionUpdateTime <= 0) return null
        val playing = ps.state == PlaybackState.STATE_PLAYING
        val sinceMs = SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime
        val speed = if (playing && ps.playbackSpeed <= 0f) 1f else ps.playbackSpeed
        return SongClock(ps.position, System.nanoTime() - sinceMs * 1_000_000L, speed, playing)
    }

    private fun MediaController.isPlaying() = playbackState?.state == PlaybackState.STATE_PLAYING
}
