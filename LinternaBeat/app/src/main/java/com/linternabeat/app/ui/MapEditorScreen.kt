package com.linternabeat.app.ui

import android.graphics.Paint
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.Canvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linternabeat.app.AppGraph
import com.linternabeat.app.map.CustomFlash
import com.linternabeat.app.map.EditorSeed
import com.linternabeat.app.map.FlashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class DragMode { NONE, MOVE, RESIZE, PAN }

/**
 * Editor de mapa personalizado: línea de tiempo con los flashes de la canción actual.
 * - Tocar un flash: seleccionarlo. Arrastrarlo: moverlo. Arrastrar su borde derecho: duración.
 * - Mantener pulsado en vacío: insertar flash. Tocar la regla superior: ir a ese punto en Spotify.
 * - Modo "Grabar a mano": mantener el botón mientras suena = un flash (inicio + duración).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapEditorScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val maps = AppGraph.maps
    val torch = AppGraph.torch
    val engine = AppGraph.music
    val settings by engine.settings.collectAsStateWithLifecycle()
    val engineState by engine.state.collectAsStateWithLifecycle()
    val np by AppGraph.nowPlaying.nowPlaying.collectAsStateWithLifecycle()

    var seed by remember { mutableStateOf<EditorSeed?>(null) }
    var loaded by remember { mutableStateOf(false) }
    val flashes = remember { mutableStateListOf<CustomFlash>() }
    val undo = remember { ArrayDeque<List<CustomFlash>>() }
    var dirty by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(-1) }
    var confirmClose by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    val pxPerSec = remember { mutableFloatStateOf(120f) }
    val viewStart = remember { mutableDoubleStateOf(0.0) }
    var follow by remember { mutableStateOf(true) }
    var snap by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(true) }
    var recordMode by remember { mutableStateOf(false) }
    var posMs by remember { mutableDoubleStateOf(0.0) }
    var previewOn by remember { mutableStateOf(false) }
    var widthPx by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(Unit) {
        val s = withContext(Dispatchers.IO) { maps.editorSeed(settings.flashMs) }
        seed = s
        s?.let { flashes.addAll(it.flashes.sortedBy { f -> f.atMs }) }
        loaded = true
    }

    val sd = seed
    val sameTrack = sd != null && np?.key == sd.meta.key
    val clock = np?.clock?.takeIf { sameTrack }
    val playing = clock?.playing == true
    val durationMs = max(sd?.meta?.durationMs?.toInt() ?: 0, (flashes.maxOfOrNull { it.atMs + it.durMs } ?: 0) + 2000)
        .coerceAtLeast(10_000)

    fun pushUndo() {
        undo.addLast(flashes.toList())
        while (undo.size > 60) undo.removeFirst()
        dirty = true
    }

    fun setAll(list: List<CustomFlash>, keep: CustomFlash? = null) {
        val sorted = list.sortedBy { it.atMs }
        flashes.clear()
        flashes.addAll(sorted)
        selected = if (keep == null) -1 else sorted.indexOfFirst { it === keep }
    }

    fun snapMs(ms: Double): Int {
        val s = seed
        if (!snap || s == null || s.bpm <= 0f) return ms.roundToInt()
        val step = 60000.0 / s.bpm / 4
        return (s.beatOffsetMs + Math.round((ms - s.beatOffsetMs) / step) * step).roundToInt()
    }

    fun replaceSelected(transform: (CustomFlash) -> CustomFlash) {
        val i = selected
        if (i !in flashes.indices) return
        pushUndo()
        val n = transform(flashes[i])
        setAll(flashes.toMutableList().also { it[i] = n }, n)
    }

    // Reloj de reproducción + vista previa con la linterna.
    val previewEnabled = preview && !engineState.running
    LaunchedEffect(clock, previewEnabled) {
        while (true) {
            withFrameNanos { }
            val c = clock ?: continue
            val now = System.nanoTime()
            posMs = c.posAt(now)
            if (follow && c.playing) {
                val w = widthPx / pxPerSec.floatValue * 1000
                if (posMs < viewStart.doubleValue || posMs > viewStart.doubleValue + w * 0.8) {
                    viewStart.doubleValue = max(0.0, posMs - w * 0.25)
                }
            }
            if (previewEnabled && c.playing && !recordHeld) {
                val look = posMs + settings.latencyMs
                var active: CustomFlash? = null
                var lo = 0
                var hi = flashes.size
                while (lo < hi) { val mid = (lo + hi) ushr 1; if (flashes[mid].atMs <= look) lo = mid + 1 else hi = mid }
                for (k in lo - 1 downTo max(0, lo - 4)) {
                    val f = flashes[k]
                    if (look < f.atMs + f.durMs) { active = f; break }
                }
                if (active != null) torch.set(true, torch.levelFor(max(0.05f, settings.brightness * active.level)))
                else if (previewOn) torch.set(false)
                previewOn = active != null
            } else if (previewOn) {
                torch.set(false); previewOn = false
            }
        }
    }
    DisposableEffect(Unit) { onDispose { if (!engine.state.value.running) torch.set(false) } }

    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    BackHandler { if (dirty) confirmClose = true else onClose() }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        if (!loaded) {
            Text("Cargando…", Modifier.align(Alignment.Center))
            return@Box
        }
        if (sd == null) {
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Reproduce una canción en Spotify para mapearla.")
                TextButton(onClick = onClose) { Text("Cerrar") }
            }
            return@Box
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // --- Encabezado ---
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (dirty) confirmClose = true else onClose() }) { Icon(Icons.Filled.Close, "Cerrar") }
                Column(Modifier.weight(1f)) {
                    Text(sd.meta.title, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("${sd.meta.artist} · ${flashes.size} flashes" + if (dirty) " · sin guardar" else "",
                        style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                Button(onClick = {
                    maps.saveCustom(sd.meta, flashes.toList())
                    dirty = false
                    Toast.makeText(ctx, "Mapa personalizado guardado", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Filled.Save, null); Spacer(Modifier.width(6.dp)); Text("Guardar")
                }
            }
            if (!sd.wasCustom && sd.flashes.isNotEmpty()) {
                Text("Partiendo del mapa automático. Al guardar se crea un mapa personalizado que lo reemplaza.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!sameTrack) {
                Text("⚠ En Spotify suena otra canción. Reproduce \"${sd.meta.title}\" para ver la posición y probar.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            // --- Transporte ---
            val transport = AppGraph.sessions.transport()
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { transport?.seekTo(max(0L, posMs.toLong() - 5000)) }, enabled = sameTrack) {
                    Icon(Icons.Filled.FastRewind, "−5 s")
                }
                IconButton(onClick = { if (playing) transport?.pause() else transport?.play() }, enabled = sameTrack) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pausa")
                }
                IconButton(onClick = { transport?.seekTo(posMs.toLong() + 5000) }, enabled = sameTrack) {
                    Icon(Icons.Filled.FastForward, "+5 s")
                }
                Text(fmtTime(posMs.toInt()) + " / " + fmtTime(durationMs), Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge)
                Box(Modifier.size(26.dp).clip(RoundedCornerShape(13.dp))
                    .background(if (previewOn || recordHeld) Color.White else MaterialTheme.colorScheme.surfaceVariant))
            }

            // --- Línea de tiempo ---
            val density = LocalDensity.current
            val rulerPx = with(density) { 26.dp.toPx() }
            val edgePx = with(density) { 14.dp.toPx() }
            val textPaint = remember { Paint().apply { color = android.graphics.Color.LTGRAY; isAntiAlias = true } }
            textPaint.textSize = with(density) { 11.sp.toPx() }
            val neonArgb = Neon
            val magenta = Magenta
            Canvas(
                Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0E0E14))
                    .border(1.dp, Color(0xFF2A2A35), RoundedCornerShape(8.dp))
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { o ->
                                val px = pxPerSec.floatValue / 1000f
                                val ms = viewStart.doubleValue + o.x / px
                                if (o.y < rulerPx) {
                                    AppGraph.sessions.transport()?.seekTo(max(0.0, ms).toLong())
                                    return@detectTapGestures
                                }
                                val tol = edgePx / px
                                selected = flashes.indexOfLast { ms >= it.atMs - tol && ms <= it.atMs + it.durMs + tol }
                            },
                            onLongPress = { o ->
                                if (o.y < rulerPx) return@detectTapGestures
                                val px = pxPerSec.floatValue / 1000f
                                val at = snapMs(viewStart.doubleValue + o.x / px)
                                pushUndo()
                                val n = CustomFlash(max(0, at), settings.flashMs, 1f)
                                setAll(flashes + n, n)
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        var mode = DragMode.NONE
                        var origAt = 0
                        var origDur = 0
                        var acc = 0f
                        detectDragGestures(
                            onDragStart = { o ->
                                val px = pxPerSec.floatValue / 1000f
                                val ms = viewStart.doubleValue + o.x / px
                                val tol = edgePx / px
                                val sel = flashes.getOrNull(selected)
                                val hit = flashes.indexOfLast { ms >= it.atMs - tol && ms <= it.atMs + it.durMs + tol }
                                acc = 0f
                                mode = when {
                                    o.y < rulerPx -> DragMode.PAN
                                    sel != null && abs(o.x - ((sel.atMs + sel.durMs - viewStart.doubleValue) * px).toFloat()) < edgePx -> DragMode.RESIZE
                                    hit >= 0 -> { selected = hit; DragMode.MOVE }
                                    else -> DragMode.PAN
                                }
                                flashes.getOrNull(selected)?.let { origAt = it.atMs; origDur = it.durMs }
                                if (mode == DragMode.MOVE || mode == DragMode.RESIZE) { pushUndo(); follow = false }
                            },
                            onDrag = { change, d ->
                                change.consume()
                                val px = pxPerSec.floatValue / 1000f
                                acc += d.x
                                val i = selected
                                when (mode) {
                                    DragMode.PAN -> {
                                        follow = false
                                        viewStart.doubleValue = max(0.0, viewStart.doubleValue - d.x / px)
                                    }
                                    DragMode.MOVE -> if (i in flashes.indices) {
                                        flashes[i] = flashes[i].copy(atMs = max(0, snapMs(origAt + acc / px.toDouble())))
                                    }
                                    DragMode.RESIZE -> if (i in flashes.indices) {
                                        flashes[i] = flashes[i].copy(durMs = (origDur + acc / px).roundToInt().coerceIn(10, 10_000))
                                    }
                                    DragMode.NONE -> {}
                                }
                            },
                            onDragEnd = {
                                if (mode == DragMode.MOVE) flashes.getOrNull(selected)?.let { setAll(flashes.toList(), it) }
                                mode = DragMode.NONE
                            },
                        )
                    },
            ) {
                widthPx = size.width
                val px = pxPerSec.floatValue / 1000f
                val start = viewStart.doubleValue
                val endMs = start + size.width / px
                fun x(ms: Double) = ((ms - start) * px).toFloat()
                val top = rulerPx
                val h = size.height

                // Energía (fondo)
                if (sd.energy.isNotEmpty()) {
                    val b0 = max(0, (start / FlashMap.ENERGY_BIN_MS).toInt())
                    val b1 = min(sd.energy.size - 1, (endMs / FlashMap.ENERGY_BIN_MS).toInt() + 1)
                    for (b in b0..b1) {
                        val e = (sd.energy[b] / 2f).coerceIn(0f, 1f)
                        val bx = x(b * FlashMap.ENERGY_BIN_MS.toDouble())
                        drawRect(Color(0xFF1B2A3A), Offset(bx, h - e * (h - top) * 0.5f),
                            Size(FlashMap.ENERGY_BIN_MS * px, e * (h - top) * 0.5f))
                    }
                }
                // Rejilla de beats
                if (sd.bpm > 0f) {
                    val period = 60000.0 / sd.bpm
                    if (period * px > 6) {
                        var k = Math.floor((start - sd.beatOffsetMs) / period)
                        while (true) {
                            val ms = sd.beatOffsetMs + k * period
                            if (ms > endMs) break
                            val bar = Math.floorMod(k.toLong(), 4L) == 0L
                            drawLine(if (bar) Color(0xFF3A3A4A) else Color(0xFF22222C), Offset(x(ms), top), Offset(x(ms), h), 1f)
                            k += 1.0
                        }
                    }
                }
                // Regla
                drawRect(Color(0xFF15151C), Offset.Zero, Size(size.width, top))
                val stepS = when { px > 0.25f -> 1; px > 0.06f -> 5; else -> 15 }
                var sec = (start / 1000).toInt() / stepS * stepS
                while (sec * 1000.0 <= endMs) {
                    val sx = x(sec * 1000.0)
                    drawLine(Color.Gray, Offset(sx, top - 8f), Offset(sx, top), 1f)
                    drawContext.canvas.nativeCanvas.drawText(fmtTime(sec * 1000), sx + 3f, top - 10f, textPaint)
                    sec += stepS
                }
                // Flashes
                val laneTop = top + 18f
                val laneH = (h - top) * 0.45f
                for ((i, f) in flashes.withIndex()) {
                    if (f.atMs + f.durMs < start || f.atMs > endMs) continue
                    val fx = x(f.atMs.toDouble())
                    val fw = max(3f, f.durMs * px)
                    val hh = laneH * (0.35f + 0.65f * f.level)
                    val sel = i == selected
                    drawRect(if (sel) magenta else neonArgb.copy(alpha = 0.85f),
                        Offset(fx, laneTop + laneH - hh), Size(fw, hh))
                    if (sel) {
                        drawRect(Color.White, Offset(fx, laneTop + laneH - hh), Size(fw, hh), style = Stroke(2f))
                        drawRect(Color.White, Offset(fx + fw - 4f, laneTop + laneH - hh), Size(6f, hh))
                    }
                }
                // Cabezal
                if (clock != null) {
                    val px0 = x(posMs)
                    drawLine(Color(0xFFFFEA00), Offset(px0, 0f), Offset(px0, h), 3f)
                }
            }
            Text("Toca un flash para elegirlo · arrástralo para moverlo · arrastra su borde derecho para la duración · " +
                "mantén pulsado en vacío para insertar · toca la regla para saltar ahí en Spotify",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            // --- Herramientas ---
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = { pxPerSec.floatValue = (pxPerSec.floatValue / 1.5f).coerceAtLeast(10f) }) { Icon(Icons.Filled.ZoomOut, "Alejar") }
                IconButton(onClick = { pxPerSec.floatValue = (pxPerSec.floatValue * 1.5f).coerceAtMost(2000f) }) { Icon(Icons.Filled.ZoomIn, "Acercar") }
                IconButton(onClick = { undo.removeLastOrNull()?.let { setAll(it); dirty = true } }, enabled = undo.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.Undo, "Deshacer")
                }
                IconButton(onClick = {
                    pushUndo()
                    val at = snapMs(if (clock != null) posMs else viewStart.doubleValue + widthPx / pxPerSec.floatValue * 500)
                    val n = CustomFlash(max(0, at), settings.flashMs, 1f)
                    setAll(flashes + n, n)
                }) { Icon(Icons.Filled.Add, "Insertar en el cabezal") }
                FilterChip(follow, { follow = !follow }, label = { Text("Seguir") })
                FilterChip(snap, { snap = !snap }, label = { Text("Ajustar a ¼ beat") }, enabled = sd.bpm > 0f)
                FilterChip(preview, { preview = !preview }, label = { Text("Vista previa linterna") })
            }
            if (engineState.running && preview) {
                Text("El modo música está activo: la linterna sigue el mapa guardado, no estos cambios. Guarda para probarlos.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // --- Flash seleccionado ---
            val sel = flashes.getOrNull(selected)
            SectionCard(title = if (sel != null) "Flash ${selected + 1} de ${flashes.size}" else "Ningún flash seleccionado") {
                if (sel == null) {
                    Text("Toca un flash en la línea de tiempo para editarlo.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Inicio: ${fmtTimeMs(sel.atMs)}", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(-100, -10, 10, 100).forEach { d ->
                            OutlinedButton(onClick = { replaceSelected { it.copy(atMs = max(0, it.atMs + d)) } }) {
                                Text(if (d > 0) "+$d" else "$d", fontSize = 12.sp)
                            }
                        }
                    }
                    Text("Duración: ${sel.durMs} ms", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(-50, -10, 10, 50).forEach { d ->
                            OutlinedButton(onClick = { replaceSelected { it.copy(durMs = (it.durMs + d).coerceIn(10, 10_000)) } }) {
                                Text(if (d > 0) "+$d" else "$d", fontSize = 12.sp)
                            }
                        }
                    }
                    Text("Intensidad: ${(sel.level * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
                    var lvl by remember(sel) { mutableFloatStateOf(sel.level) }
                    Slider(lvl, { lvl = it }, valueRange = 0.05f..1f,
                        onValueChangeFinished = { replaceSelected { it.copy(level = lvl) } })
                    Row {
                        TextButton(onClick = {
                            val i = selected
                            if (i in flashes.indices) { pushUndo(); setAll(flashes.toMutableList().also { it.removeAt(i) }) }
                        }) { Icon(Icons.Filled.Delete, null); Spacer(Modifier.width(4.dp)); Text("Eliminar") }
                        TextButton(onClick = {
                            val step = if (sd.bpm > 0f) (60000f / sd.bpm).roundToInt() else sel.durMs * 2
                            pushUndo()
                            val n = sel.copy(atMs = sel.atMs + step)
                            setAll(flashes + n, n)
                        }) { Icon(Icons.Filled.ContentCopy, null); Spacer(Modifier.width(4.dp)); Text("Duplicar +1 beat") }
                    }
                }
            }

            // --- Grabar a mano ---
            SectionCard(title = "Grabar a mano") {
                Text("Dale play en Spotify y mantén presionado el botón mientras quieras luz: cada pulsación " +
                    "se guarda como un flash con su inicio y duración. Se suman a los existentes.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilterChip(recordMode, { recordMode = !recordMode }, label = { Text(if (recordMode) "Grabación activa" else "Activar grabación") })
                if (recordMode) {
                    Box(
                        Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(16.dp))
                            .background(if (recordHeld) Color.White else Magenta.copy(alpha = 0.85f))
                            .pointerInput(clock) {
                                detectTapGestures(onPress = {
                                    val c = clock
                                    if (c == null || !c.playing) {
                                        Toast.makeText(ctx, "Reproduce la canción en Spotify", Toast.LENGTH_SHORT).show()
                                        return@detectTapGestures
                                    }
                                    val startMs = c.posAt(System.nanoTime())
                                    recordHeld = true
                                    torch.set(true, torch.levelFor(settings.brightness))
                                    tryAwaitRelease()
                                    val endMs = c.posAt(System.nanoTime())
                                    torch.set(false)
                                    recordHeld = false
                                    pushUndo()
                                    val n = CustomFlash(max(0, startMs.roundToInt()), (endMs - startMs).roundToInt().coerceIn(30, 10_000), 1f)
                                    setAll(flashes + n, n)
                                })
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (recordHeld) "● LUZ" else "MANTÉN PARA DESTELLAR", fontWeight = FontWeight.Black,
                            fontSize = 20.sp, color = Color.Black)
                    }
                }
            }

            // --- Todo el mapa ---
            SectionCard(title = "Todo el mapa") {
                Text("Desplazar todos los flashes (si el mapa va adelantado o atrasado):", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(-50, -10, 10, 50).forEach { d ->
                        OutlinedButton(onClick = {
                            pushUndo()
                            val keep = flashes.getOrNull(selected)
                            val moved = flashes.map { it.copy(atMs = max(0, it.atMs + d)) }
                            setAll(moved, null)
                            if (keep != null) selected = moved.indexOfFirst { it.atMs == max(0, keep.atMs + d) }
                        }) { Text(if (d > 0) "+$d ms" else "$d ms", fontSize = 12.sp) }
                    }
                }
                Text("Duración de todos:", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(30, 50, 80, 120).forEach { d ->
                        OutlinedButton(onClick = { pushUndo(); setAll(flashes.map { it.copy(durMs = d) }) }) {
                            Text("$d ms", fontSize = 12.sp)
                        }
                    }
                }
                TextButton(onClick = { confirmClear = true }, enabled = flashes.isNotEmpty()) {
                    Text("Borrar todos los flashes", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmClose) AlertDialog(
        onDismissRequest = { confirmClose = false },
        title = { Text("¿Salir sin guardar?") },
        text = { Text("Los cambios del mapa se perderán.") },
        confirmButton = { TextButton(onClick = { confirmClose = false; onClose() }) { Text("Descartar") } },
        dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("Seguir editando") } },
    )
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("¿Borrar todos los flashes?") },
        text = { Text("Puedes deshacerlo con el botón deshacer.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; pushUndo(); setAll(emptyList()) }) { Text("Borrar") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar") } },
    )
}

private var recordHeld by mutableStateOf(false)

private fun fmtTime(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
private fun fmtTimeMs(ms: Int) = "%d:%02d.%03d".format(ms / 60000, ms / 1000 % 60, ms % 1000)
