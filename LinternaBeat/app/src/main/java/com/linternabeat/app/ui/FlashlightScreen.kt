package com.linternabeat.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linternabeat.app.AppGraph
import com.linternabeat.app.music.MusicService
import com.linternabeat.app.torch.LightMode
import kotlin.math.roundToInt

private val screenColors = listOf(
    Color.White, Color(0xFFFFE0B2), Color(0xFFFF1744), Color(0xFF00E676),
    Color(0xFF2979FF), Color(0xFFFF2D95), Color(0xFF00E5FF), Color(0xFFFFEA00),
)

@Composable
fun FlashlightScreen(modifier: Modifier, onScreenLight: (Color) -> Unit) {
    val ctx = LocalContext.current
    val torch = AppGraph.torch
    val player = AppGraph.pattern
    val active by player.active.collectAsStateWithLifecycle()
    val torchOn by torch.isOn.collectAsStateWithLifecycle()
    val available by torch.available.collectAsStateWithLifecycle()
    val brightness by player.brightness.collectAsStateWithLifecycle()
    val hz by player.strobeHz.collectAsStateWithLifecycle()
    val morse by player.morseText.collectAsStateWithLifecycle()
    val unit by player.morseUnitMs.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf(LightMode.CONSTANT) }

    fun startSelected(mode: LightMode) {
        MusicService.stop(ctx)
        player.start(mode)
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Linterna", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)

        if (!torch.hasFlash) {
            SectionCard { Text("Este dispositivo no tiene flash. Usa la luz de pantalla.") }
        } else if (!available) {
            SectionCard { Text("El flash está ocupado por otra app (cámara).") }
        }

        val glow by animateColorAsState(
            if (torchOn || active != null) Neon else MaterialTheme.colorScheme.surfaceVariant, label = "glow"
        )
        Box(
            Modifier.size(190.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(6.dp, glow, CircleShape)
                .clickable { if (active != null) player.stop() else startSelected(selected) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.PowerSettingsNew, "Encender", Modifier.size(84.dp), tint = glow)
        }
        Text(
            if (active != null) "Encendida · ${active!!.label}" else "Apagada",
            color = if (active != null) Neon else MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            LightMode.entries.forEach { m ->
                FilterChip(
                    selected = selected == m,
                    onClick = {
                        selected = m
                        if (active != null) startSelected(m)
                    },
                    label = { Text(m.label) },
                )
            }
        }

        SectionCard(title = "Ajustes") {
            if (torch.supportsLevels) {
                LabeledSlider("Intensidad", "${(brightness * 100).roundToInt()}%", brightness,
                    { player.setBrightness(it) }, 0.05f..1f)
            } else {
                Text("Intensidad regulable: requiere Android 13+ y hardware compatible.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (selected) {
                LightMode.STROBE -> LabeledSlider("Frecuencia", "${"%.1f".format(hz)} Hz", hz,
                    { player.setStrobeHz(it) }, 1f..25f)
                LightMode.MORSE -> {
                    OutlinedTextField(morse, { player.setMorseText(it) }, Modifier.fillMaxWidth(),
                        label = { Text("Mensaje") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    LabeledSlider("Velocidad (unidad)", "$unit ms", unit.toFloat(),
                        { player.setMorseUnit(it.roundToInt()) }, 60f..400f)
                }
                LightMode.SOS -> Text("··· ——— ··· repetido", style = MaterialTheme.typography.bodySmall)
                LightMode.CONSTANT -> {}
            }
        }

        SectionCard(title = "Luz de pantalla") {
            Text("Toca un color. Toca la pantalla para salir.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            ColorRow { onScreenLight(it) }
        }
        Text("Tip: agrega el botón \"Linterna\" a los ajustes rápidos.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ColorRow(onPick: (Color) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        screenColors.forEach { c ->
            Box(Modifier.size(34.dp).clip(CircleShape).background(c)
                .border(1.dp, Color.Gray, CircleShape).clickable { onPick(c) })
        }
    }
}

@Composable
fun ScreenLight(color: Color, onColor: (Color) -> Unit, onClose: () -> Unit) {
    val activity = LocalContext.current as? Activity
    DisposableEffect(Unit) {
        val w = activity?.window
        val old = w?.attributes?.screenBrightness
        w?.attributes = w?.attributes?.apply { screenBrightness = 1f }
        w?.decorView?.keepScreenOn = true
        onDispose {
            w?.attributes = w?.attributes?.apply { screenBrightness = old ?: -1f }
            w?.decorView?.keepScreenOn = false
        }
    }
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(color).clickable(onClick = onClose)) {
        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(24.dp)
            .clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).padding(10.dp)) {
            ColorRow(onColor)
        }
    }
}
