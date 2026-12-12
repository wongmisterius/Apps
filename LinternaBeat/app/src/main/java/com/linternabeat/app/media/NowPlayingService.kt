package com.linternabeat.app.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.linternabeat.app.AppGraph

/**
 * Acceso a notificaciones = permiso para leer las MediaSession activas.
 * Prioriza Spotify; si no, cualquier reproductor que esté sonando.
 */
class NowPlayingService : NotificationListenerService() {

    private var msm: MediaSessionManager? = null
    private var controller: MediaController? = null
    private val handler = Handler(Looper.getMainLooper())

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onSessionDestroyed() = pick(activeSessions())
    }

    override fun onListenerConnected() {
        val m = getSystemService(MediaSessionManager::class.java)
        msm = m
        try {
            m.addOnActiveSessionsChangedListener(sessionsListener, component(this), handler)
            pick(activeSessions())
        } catch (_: SecurityException) {
        }
    }

    override fun onListenerDisconnected() {
        msm?.removeOnActiveSessionsChangedListener(sessionsListener)
        controller?.unregisterCallback(callback)
        controller = null
        AppGraph.nowPlaying.publish(null)
    }

    private fun activeSessions(): List<MediaController> =
        try { msm?.getActiveSessions(component(this)).orEmpty() } catch (_: SecurityException) { emptyList() }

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
        val c = controller
        if (c == null) {
            AppGraph.nowPlaying.publish(null)
            return
        }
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
            )
        )
    }

    private fun MediaController.isPlaying() = playbackState?.state == PlaybackState.STATE_PLAYING

    companion object {
        fun component(context: Context) = ComponentName(context, NowPlayingService::class.java)

        fun isEnabled(context: Context) =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }
}
