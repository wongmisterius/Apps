package com.linternabeat.app.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.linternabeat.app.AppGraph
import com.linternabeat.app.MainActivity
import com.linternabeat.app.R
import com.linternabeat.app.audio.AudioInput
import com.linternabeat.app.audio.MicInput
import com.linternabeat.app.audio.PlaybackCaptureInput
import com.linternabeat.app.audio.VisualizerInput

/** Mantiene el análisis de audio + destellos con la pantalla apagada. */
class MusicService : Service() {

    private var projection: MediaProjection? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val source = intent?.getStringExtra(EXTRA_SOURCE)
            ?.let { n -> AudioSourceType.entries.firstOrNull { it.name == n } }
            ?: run { stopSelf(); return START_NOT_STICKY }

        val fgsType = if (source == AudioSourceType.PLAYBACK && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(source), fgsType)
        } catch (e: Exception) {
            AppGraph.music.setError("No se pudo iniciar el servicio: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        AppGraph.pattern.stop()
        val input: AudioInput = try {
            when (source) {
                AudioSourceType.MIC -> MicInput(this)
                AudioSourceType.VISUALIZER -> VisualizerInput()
                AudioSourceType.PLAYBACK -> createPlaybackInput(intent)
            }
        } catch (e: Exception) {
            AppGraph.music.setError(e.message ?: "Error de audio")
            stopSelf()
            return START_NOT_STICKY
        }
        if (AppGraph.music.start(source, input) != null) stopSelf()
        return START_NOT_STICKY
    }

    private fun createPlaybackInput(intent: Intent): AudioInput {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("La captura interna requiere Android 10+")
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
            ?: error("Permiso de captura no concedido")
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = mpm.getMediaProjection(code, data) ?: error("Permiso de captura no concedido")
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, Handler(Looper.getMainLooper()))
        projection = p
        return PlaybackCaptureInput(p)
    }

    override fun onDestroy() {
        AppGraph.music.stop()
        projection?.stop()
        projection = null
        super.onDestroy()
    }

    private fun buildNotification(source: AudioSourceType): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Modo música", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MusicService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_flash)
            .setContentTitle("Modo música activo")
            .setContentText("Siguiendo el ritmo · ${source.label}")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Detener", stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "music"
        private const val NOTIF_ID = 42
        private const val ACTION_STOP = "stop"
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_RESULT_CODE = "code"
        private const val EXTRA_RESULT_DATA = "data"

        fun start(context: Context, source: AudioSourceType, resultCode: Int = 0, data: Intent? = null) {
            val i = Intent(context, MusicService::class.java)
                .putExtra(EXTRA_SOURCE, source.name)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
            if (data != null) i.putExtra(EXTRA_RESULT_DATA, data)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MusicService::class.java))
        }
    }
}
