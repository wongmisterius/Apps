@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.linternabeat.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linternabeat.app.AppGraph
import com.linternabeat.app.audio.BeatDetector
import com.linternabeat.app.map.FileAnalysis
import com.linternabeat.app.map.MapSummary
import com.linternabeat.app.map.MapUiState
import com.linternabeat.app.media.BpmLookupState
import com.linternabeat.app.media.NowPlaying
import com.linternabeat.app.media.NowPlayingService
import com.linternabeat.app.music.AudioSourceType
import com.linternabeat.app.music.MusicService
import com.linternabeat.app.music.MusicSettings
import com.linternabeat.app.music.MusicState
import com.linternabeat.app.music.SyncMode
import kotlin.math.roundToInt

@Composable
fun MusicScreen(modifier: Modifier, onOpenEditor: () -> Unit = {}) {
    val ctx = LocalContext.current
    val engine = AppGraph.music
    val st by engine.state.collectAsStateWithLifecycle()
    val s by engine.settings.collectAsStateWithLifecycle()
    val flash by engine.flash.collectAsStateWithLifecycle()
    val np by AppGraph.nowPlaying.nowPlaying.collectAsStateWithLifecycle()
    val lookup by AppGraph.nowPlaying.lookup.collectAsStateWithLifecycle()
    val mapUi by AppGraph.maps.current.collectAsStateWithLifecycle()
    val library by AppGraph.maps.library.collectAsStateWithLifecycle()
    val fileState by AppGraph.maps.fileAnalysis.collectAsStateWithLifecycle()

    var listenerEnabled by remember { mutableStateOf(NowPlayingService.isEnabled(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        listenerEnabled = NowPlayingService.isEnabled(ctx)
        // Reconectar la detección cada vez que se vuelve a la app.
        AppGraph.sessions.start()
        NowPlayingService.rebind(ctx)
    }

    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) {
            MusicService.start(ctx, AudioSourceType.PLAYBACK, r.resultCode, r.data)
        } else {
            Toast.makeText(ctx, "Captura cancelada", Toast.LENGTH_SHORT).show()
        }
    }
    val launchSource = {
        if (s.source == AudioSourceType.PLAYBACK) {
            val mpm = ctx.getSystemService(MediaProjectionManager::class.java)
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        } else {
            MusicService.start(ctx, s.source)
        }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true) launchSource()
        else Toast.makeText(ctx, "Se necesita permiso de audio para seguir el ritmo", Toast.LENGTH_LONG).show()
    }
    val onStartStop = {
        if (st.running) {
            MusicService.stop(ctx)
        } else {
            val perms = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            val missing = perms.filter {
                ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) launchSource() else permLauncher.launch(missing.toTypedArray())
        }
    }

    // Pantalla encendida mientras corre.
    val view = LocalView.current
    DisposableEffect(st.running) {
        view.keepScreenOn = st.running
        onDispose { view.keepScreenOn = false }
    }

    val beatColor = remember(st.beats) { Color.hsv(((st.beats * 47) % 360).toFloat(), 0.9f, 1f) }
    val bg = if (s.screenFlash && flash) beatColor.copy(alpha = 0.55f) else MaterialTheme.colorScheme.background

    Box(modifier.fillMaxSize().background(bg)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Modo música", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)

            NowPlayingCard(np, lookup, listenerEnabled, st,
                onEnable = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                onRetry = { AppGraph.nowPlaying.refreshLookup() },
                onSave = { AppGraph.nowPlaying.saveBpmForCurrent(it) },
            )

            MapCard(np, mapUi, st, s, library, fileState, onOpenEditor)

            BpmPanel(st, s, flash, beatColor)

            Button(
                onClick = onStartStop,
                modifier = Modifier.fillMaxWidth().height(60.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (st.running) Magenta else Neon,
                ),
            ) {
                Icon(if (st.running) Icons.Filled.Stop else Icons.Filled.PlayArrow, null)
                Spacer(Modifier.width(8.dp))
                Text(if (st.running) "DETENER" else "SEGUIR EL RITMO", fontWeight = FontWeight.Black, fontSize = 18.sp)
            }
            st.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            TapTempoCard(st)
            SourceCard(s, st.running)
            ModeCard(s)
            TuningCard(s)
            ApiKeyCard()
        }
    }
}

@Composable
private fun NowPlayingCard(
    np: NowPlaying?,
    lookup: BpmLookupState,
    listenerEnabled: Boolean,
    st: MusicState,
    onEnable: () -> Unit,
    onRetry: () -> Unit,
    onSave: (Float) -> Unit,
) {
    SectionCard(title = "Sonando ahora") {
        if (!listenerEnabled) {
            Text("Para detectar Spotify (canción, artista, pausa) activa el acceso a notificaciones de Linterna Beat.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(onClick = onEnable) { Text("Activar detección de Spotify") }
            return@SectionCard
        }
        if (np == null) {
            Text("Nada sonando. Abre Spotify y dale play.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("¿Spotify suena y no aparece? Desactiva y vuelve a activar el acceso a notificaciones.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row {
                TextButton(onClick = { AppGraph.sessions.start() }) { Text("Buscar de nuevo") }
                TextButton(onClick = onEnable) { Text("Ajustes") }
            }
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val art = np.art
            if (art != null) {
                Image(art.asImageBitmap(), null, Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)))
            } else {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(np.title.ifBlank { "—" }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(np.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    (if (np.isSpotify) "Spotify" else np.packageName) + if (np.isPlaying) " · reproduciendo" else " · en pausa",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (np.isSpotify) Color(0xFF1DB954) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (lookup) {
                    is BpmLookupState.Found -> "BPM de la canción: ${fmtBpm(lookup.bpm)} (${lookup.source})"
                    BpmLookupState.Loading -> "Buscando BPM…"
                    BpmLookupState.NotFound -> "BPM no encontrado en la base; se detecta del audio"
                    is BpmLookupState.Error -> "Error buscando BPM: ${lookup.message}"
                    BpmLookupState.Idle -> ""
                },
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
            )
            if (lookup is BpmLookupState.Error || lookup is BpmLookupState.NotFound) {
                TextButton(onClick = onRetry) { Text("Reintentar") }
            }
        }
        val current = if (st.manualBpm > 0f) st.manualBpm else st.bpm
        if (current > 0f && (st.manualBpm > 0f || st.confidence > 0.5f)) {
            TextButton(onClick = { onSave(current) }) { Text("Guardar ${fmtBpm(current)} BPM para esta canción") }
        }
    }
}

@Composable
private fun BpmPanel(st: MusicState, s: MusicSettings, flash: Boolean, beatColor: Color) {
    val pulse by animateFloatAsState(if (flash) 1.15f else 1f, tween(if (flash) 30 else 180), label = "pulse")
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(96.dp).scale(pulse).clip(CircleShape)
                    .background(if (flash) beatColor else MaterialTheme.colorScheme.surfaceVariant),
            )
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                val bpm = if (st.manualBpm > 0f) st.manualBpm else st.bpm
                Text(
                    if (bpm > 0f && st.running) fmtBpm(bpm) else "---",
                    fontSize = 52.sp, fontWeight = FontWeight.Black, color = Neon,
                )
                Text(
                    when {
                        st.manualBpm > 0f -> "BPM manual (tap)"
                        st.usingMap || st.usingCustom -> "BPM del mapa guardado"
                        !st.running -> "BPM detectado"
                        st.confidence < 0.25f -> "Escuchando… (modo reactivo)"
                        else -> "BPM detectado · confianza ${(st.confidence * 100).roundToInt()}%"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (st.songBpm > 0f) {
                    Text("Canción: ${fmtBpm(st.songBpm)} BPM", style = MaterialTheme.typography.bodySmall, color = Magenta)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Energía de graves", style = MaterialTheme.typography.labelSmall)
        LinearProgressIndicator(
            progress = { (st.energy / 2f).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = if (st.drop) Magenta else Neon,
        )
        if (st.running) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = {}, label = { Text("${st.beats} destellos") })
                if (st.usingMap) AssistChip(onClick = {}, label = { Text("Desde mapa") })
                if (st.usingCustom) AssistChip(onClick = {}, label = { Text("★ Mapa personalizado") })
                if (st.recording) AssistChip(onClick = {}, label = { Text("● Grabando intento") })
                if (st.drop) AssistChip(onClick = {}, label = { Text("DROP · estrobo") })
                if (st.breakdown && s.mode == SyncMode.AUTO) AssistChip(onClick = {}, label = { Text("Breakdown") })
                if (st.paused) AssistChip(onClick = {}, label = { Text("Reproductor en pausa") })
            }
        }
    }
}

@Composable
private fun TapTempoCard(st: MusicState) {
    val engine = AppGraph.music
    SectionCard(title = "Tap tempo") {
        Text("Toca al ritmo del bombo (3+ toques) para fijar el BPM. La fase se sigue ajustando con el audio.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { engine.tap() }, modifier = Modifier.weight(1f).height(52.dp)) {
                Text("TAP", fontWeight = FontWeight.Black)
            }
            OutlinedButton(onClick = { engine.nudgeManual(-0.5f) }) { Text("−") }
            OutlinedButton(onClick = { engine.nudgeManual(0.5f) }) { Text("+") }
        }
        if (st.manualBpm > 0f) {
            TextButton(onClick = { engine.clearManual() }) { Text("Volver a detección automática") }
        }
    }
}

@Composable
private fun SourceCard(s: MusicSettings, running: Boolean) {
    val engine = AppGraph.music
    val sources = AudioSourceType.entries.filter {
        it != AudioSourceType.PLAYBACK || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    }
    SectionCard(title = "Fuente de audio") {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            sources.forEachIndexed { i, src ->
                SegmentedButton(
                    selected = s.source == src,
                    onClick = { engine.update { it.copy(source = src) } },
                    shape = SegmentedButtonDefaults.itemShape(i, sources.size),
                    enabled = !running,
                ) { Text(src.label, maxLines = 1) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when (s.source) {
                AudioSourceType.MIC -> "Escucha por el micrófono. Ideal con parlantes o en una fiesta."
                AudioSourceType.VISUALIZER -> "Lee lo que suena en el teléfono (Spotify) sin micrófono. Algunos fabricantes lo bloquean."
                AudioSourceType.PLAYBACK -> "Captura digital del audio del sistema (Android 10+). Si Spotify no lo permite, no habrá señal: usa Audio interno."
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (running) Text("Detén para cambiar la fuente.", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ModeCard(s: MusicSettings) {
    val engine = AppGraph.music
    SectionCard(title = "Modo de destello") {
        val modes = SyncMode.entries
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            modes.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = s.mode == m,
                    onClick = { engine.update { it.copy(mode = m) } },
                    shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                ) { Text(m.label, maxLines = 1) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when (s.mode) {
                SyncMode.REACTIVE -> "Destella en cada golpe detectado."
                SyncMode.BEAT -> "Predice los beats con el BPM y fase: destellos exactos, sin retraso."
                SyncMode.AUTO -> "Al ritmo; dobla en partes intensas, estrobo 1/16 en los drops y reactivo en breakdowns."
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (s.mode == SyncMode.BEAT) {
            Spacer(Modifier.height(8.dp))
            Text("Destellos por beat", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.5f to "½", 1f to "1", 2f to "2", 4f to "4 (estrobo)").forEach { (v, l) ->
                    FilterChip(selected = s.subdivision == v,
                        onClick = { engine.update { it.copy(subdivision = v) } }, label = { Text(l) })
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Detectar", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = s.focus == BeatDetector.Focus.KICK,
                onClick = { engine.update { it.copy(focus = BeatDetector.Focus.KICK) } },
                label = { Text("Bombo (techno)") })
            FilterChip(selected = s.focus == BeatDetector.Focus.FULL,
                onClick = { engine.update { it.copy(focus = BeatDetector.Focus.FULL) } },
                label = { Text("Todo el espectro") })
        }
    }
}

@Composable
private fun TuningCard(s: MusicSettings) {
    val engine = AppGraph.music
    SectionCard(title = "Ajuste fino") {
        LabeledSlider("Sensibilidad", "${(s.sensitivity * 100).roundToInt()}%", s.sensitivity,
            { v -> engine.update { it.copy(sensitivity = v) } })
        LabeledSlider("Duración del destello", "${s.flashMs} ms", s.flashMs.toFloat(),
            { v -> engine.update { it.copy(flashMs = v.roundToInt()) } }, 15f..200f)
        if (AppGraph.torch.supportsLevels) {
            LabeledSlider("Intensidad", "${(s.brightness * 100).roundToInt()}%", s.brightness,
                { v -> engine.update { it.copy(brightness = v) } }, 0.05f..1f)
        }
        LabeledSlider("Compensación de latencia", "${s.latencyMs} ms", s.latencyMs.toFloat(),
            { v -> engine.update { it.copy(latencyMs = v.roundToInt()) } }, -100f..300f)
        Text("Sube la latencia si el flash llega tarde (Bluetooth: 150–250 ms).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwitchRow("Pantalla parpadea con el beat", s.screenFlash, { v -> engine.update { it.copy(screenFlash = v) } })
        SwitchRow("Intensidad según el golpe", s.dynamicBrightness, { v -> engine.update { it.copy(dynamicBrightness = v) } },
            hint = if (AppGraph.torch.supportsLevels) null else "Requiere Android 13+ con flash regulable")
        SwitchRow("Pausar cuando el reproductor se pausa", s.pauseWithPlayer, { v -> engine.update { it.copy(pauseWithPlayer = v) } })
        SwitchRow("Usar BPM de la canción como referencia", s.useSongBpm, { v -> engine.update { it.copy(useSongBpm = v) } },
            hint = "Evita errores de doble/mitad de tempo")
    }
}

@Composable
private fun ApiKeyCard() {
    val ctx = LocalContext.current
    var key by remember { mutableStateOf(AppGraph.prefs.apiKey) }
    SectionCard(title = "GetSongBPM (respaldo opcional)") {
        Text("El BPM de la canción se busca en ReccoBeats (sin key). Si no la encuentra y tienes una key de GetSongBPM, se usa como respaldo. Si nada la encuentra, se detecta del audio.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            key, { key = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("API key de GetSongBPM") },
        )
        Row {
            TextButton(onClick = {
                AppGraph.prefs.apiKey = key
                AppGraph.nowPlaying.refreshLookup()
                Toast.makeText(ctx, "Guardada", Toast.LENGTH_SHORT).show()
            }) { Text("Guardar") }
            TextButton(onClick = {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://getsongbpm.com/api")))
            }) { Text("Obtener key · getsongbpm.com") }
        }
    }
}

@Composable
private fun MapCard(
    np: NowPlaying?, ui: MapUiState, st: MusicState, s: MusicSettings,
    library: List<MapSummary>, fileState: FileAnalysis, onOpenEditor: () -> Unit,
) {
    val ctx = LocalContext.current
    val engine = AppGraph.music
    val maps = AppGraph.maps
    var showLibrary by remember { mutableStateOf(false) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) maps.analyzeFile(ctx, uri)
    }
    SectionCard(title = "Mapa de flashes") {
        when {
            np == null -> Text("Reproduce una canción para mapearla.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            ui.reliable -> {
                Text(
                    "✓ Mapa confiable · ${fmtBpm(ui.bpm)} BPM · ${ui.hits} golpes · " +
                        if (ui.fromFile) "desde archivo" else "${ui.passes} intentos",
                    fontWeight = FontWeight.Bold, color = Neon,
                )
                if (ui.needsAlignment) Text(
                    "Escúchala una vez con el modo música para ajustar el desfase entre el archivo y Spotify.",
                    style = MaterialTheme.typography.bodySmall, color = Magenta,
                )
                if (ui.fileMismatch) Text(
                    "⚠ Lo que suena en Spotify no coincide con el archivo. ¿Es otra versión (edit/extended)?",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                )
                Text(
                    if (st.usingMap) "Destellando desde el mapa: no se detecta en tiempo real."
                    else "Se usará al reproducir esta canción con el modo música activo.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ui.passes == 0 -> Text(
                "Sin mapa todavía. Con el modo música activo cada escucha se graba como un intento; " +
                    "al combinar 2–3 escuchas completas se obtiene un mapa confiable.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> {
                Text("Mapeando · intento ${ui.passes} · confiabilidad ${(ui.score * 100).roundToInt()}%",
                    fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { ui.score },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = Magenta,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (ui.passes < 2) "Falta al menos otra escucha para comparar intentos."
                    else "Cobertura ${(ui.coverage * 100).roundToInt()}% · coincidencia ${(ui.agreement * 100).roundToInt()}%. " +
                        "Escucha la canción completa sin adelantar.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (np != null && st.recording) {
            Text("● Grabando intento…", color = Magenta, style = MaterialTheme.typography.labelMedium)
        }
        if (ui.customCount > 0) {
            Spacer(Modifier.height(6.dp))
            Text("★ Mapa personalizado: ${ui.customCount} flashes (se usa en lugar del automático)",
                fontWeight = FontWeight.Bold, color = Magenta)
            if (st.usingCustom) Text("Destellando desde el mapa personalizado.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { maps.deleteCustom() }) { Text("Borrar mapa personalizado") }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onOpenEditor, enabled = np != null, modifier = Modifier.fillMaxWidth()) {
            Text(
                when {
                    ui.customCount > 0 -> "Editar mapa personalizado"
                    ui.passes > 0 -> "Editar / perfeccionar mapa"
                    else -> "Mapear a mano / editor"
                }
            )
        }
        Spacer(Modifier.height(8.dp))
        val running = fileState is FileAnalysis.Running
        FilledTonalButton(
            onClick = { pickFile.launch(arrayOf("audio/*")) },
            enabled = np != null && !running,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Filled.AudioFile, null)
            Spacer(Modifier.width(8.dp))
            Text("Mapear desde archivo")
        }
        Text(
            if (np == null) "Reproduce la canción en Spotify y luego elige su archivo (MP3, WAV, FLAC…)."
            else "Elige el archivo de \"${np.title}\" (misma versión que en Spotify). El mapa queda listo al instante.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (fileState) {
            is FileAnalysis.Running -> {
                Spacer(Modifier.height(6.dp))
                Text("Analizando archivo… ${(fileState.progress * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(
                    progress = { fileState.progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
            }
            is FileAnalysis.Done -> Text(fileState.message, style = MaterialTheme.typography.bodySmall,
                color = if (fileState.warning) MaterialTheme.colorScheme.error else Neon)
            is FileAnalysis.Failed -> Text(fileState.message, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error)
            FileAnalysis.Idle -> {}
        }
        if (ui.passes > 0) {
            TextButton(onClick = { maps.deleteCurrent() }) { Text("Borrar mapa de esta canción") }
        }
        SwitchRow("Usar mapas guardados", s.useMaps, { v -> engine.update { it.copy(useMaps = v) } })
        SwitchRow("Grabar intentos automáticamente", s.recordMaps, { v -> engine.update { it.copy(recordMaps = v) } },
            hint = "Deja de grabar cuando el mapa es confiable")
        TextButton(onClick = { showLibrary = !showLibrary; if (showLibrary) maps.refreshLibrary() }) {
            Text(if (showLibrary) "Ocultar mapas guardados" else "Mapas guardados (${library.size})")
        }
        if (showLibrary) {
            if (library.isEmpty()) Text("Ninguno todavía.", style = MaterialTheme.typography.bodySmall)
            library.forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.title.ifBlank { "—" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${m.artist} · " + (if (m.reliable) "✓ ${fmtBpm(m.bpm)} BPM" else "${(m.score * 100).roundToInt()}%") +
                                (if (m.fromFile) " · archivo" else " · ${m.passes} intentos") +
                                (if (m.customCount > 0) " · ★ ${m.customCount}" else ""),
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (m.reliable) Neon else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { maps.delete(m.key) }) { Icon(Icons.Filled.Delete, "Borrar") }
                }
            }
        }
    }
}

private fun fmtBpm(v: Float) = if (v >= 100f) "%.0f".format(v) else "%.1f".format(v)
