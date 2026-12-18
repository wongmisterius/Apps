# Linterna Beat (Android)

Linterna completa + modo música que sincroniza el flash (y la pantalla) con el ritmo,
afinada para techno / electrónica 4x4. Kotlin + Jetpack Compose, minSdk 26, target 35.

## Funciones

**Linterna**
- Fija, Estrobo (1–25 Hz), SOS, Morse (texto libre, velocidad ajustable).
- Intensidad regulable (Android 13+ con hardware compatible).
- Luz de pantalla a brillo máximo con 8 colores.
- Botón en ajustes rápidos (Quick Settings tile).

**Modo música**
- Fuentes de audio:
  - *Micrófono* (`UNPROCESSED` si existe, sin AGC).
  - *Audio interno*: `Visualizer` sobre la mezcla global (lo que suena en Spotify), sin micrófono.
  - *Captura*: `AudioPlaybackCapture` (Android 10+), PCM digital.
- Detección de golpes: spectral flux logarítmico enfocado en la banda del bombo (35–150 Hz) con umbral adaptativo.
- BPM: autocorrelación de la envolvente de onsets (8 s, 100 Hz) con prior centrado en 128 BPM, interpolación parabólica y mediana móvil.
- Fase: comb sobre los últimos 4 s + PLL → el flash **predice** el beat (sin el retraso de reaccionar).
- Modos: *Reactivo* (cada golpe), *Al ritmo* (½, 1, 2 o 4 destellos por beat), *Auto/Drop* (dobla en partes intensas, estrobo 1/16 durante 8 beats al volver el bombo tras un breakdown, reactivo en breakdowns).
- Tap tempo con ajuste ±0.5 BPM; compensación de latencia (−100 a 300 ms, útil con Bluetooth).
- Intensidad del flash según la fuerza del golpe; pantalla que parpadea con colores.
- Servicio en primer plano: sigue funcionando con la pantalla apagada.

**Mapas de flashes (por canción)**
- Con el modo música activo, cada escucha de una canción se graba como un *intento*: golpes detectados + energía, ubicados en la posición de la canción que reporta el reproductor.
- Los intentos se alinean entre sí (corrige diferencias de latencia), y un golpe se confirma si aparece en ≥2 intentos. Se ajusta una rejilla de BPM por regresión.
- Confiabilidad = cobertura (≥85% de la canción con ≥2 intentos) + coincidencia entre intentos (≥75%). Normalmente bastan 2–3 escuchas completas sin adelantar.
- Con un mapa confiable los destellos salen del mapa + posición de reproducción (sin detección, sin retraso, anticipa drops) y se deja de grabar.
- Lista de mapas guardados con opción de borrar/rehacer. Archivos JSON en el almacenamiento interno de la app.

**Mapear desde archivo**
- Botón "Mapear desde archivo": decodifica MP3/WAV/FLAC/AAC con `MediaCodec` y analiza la canción completa en segundos. El mapa queda confiable al instante.
- La primera escucha en Spotify mide el desfase entre archivo y lo que suena (inicio distinto, latencia de parlante) y lo corrige; avisa si parece otra versión (edit/extended).

**Mapa personalizado y editor**
- *Grabar a mano*: con la canción sonando, mantén pulsado el botón mientras quieras luz; cada pulsación es un flash con inicio y duración.
- Editor con línea de tiempo: mover flashes arrastrando, cambiar duración arrastrando el borde, insertar (mantener pulsado), eliminar, intensidad por flash, ajuste a ¼ de beat, deshacer, desplazar todo el mapa, zoom, seguir el cabezal, saltar en Spotify tocando la regla, vista previa con la linterna.
- Se puede partir de un mapa automático para perfeccionarlo. El mapa personalizado tiene prioridad sobre el automático.

**Spotify**
- Lee la canción, artista, carátula y estado (play/pausa) vía `MediaSession` (requiere *acceso a notificaciones*). Prioriza Spotify sobre otros reproductores.
- Pausa los destellos cuando Spotify se pausa.
- BPM de la canción:
  - Spotify **retiró** `audio-features` (BPM) para apps nuevas en nov‑2024, así que no se usa su Web API.
  - [ReccoBeats](https://reccobeats.com) (gratis, sin key): busca la canción por título/artista y obtiene su tempo. Se usa como referencia (evita errores de doble/mitad de tempo).
  - Respaldo opcional: API key de [GetSongBPM](https://getsongbpm.com/api) si ReccoBeats no la encuentra.
  - Botón "Guardar BPM para esta canción": cachea el BPM detectado o tapeado; la próxima vez que suene se usa directo.

## Créditos

Datos de BPM proporcionados por [ReccoBeats](https://reccobeats.com) y [GetSongBPM](https://getsongbpm.com).

## Compilar

Requiere JDK 17+ y Android SDK (platform 35).

```bash
cd LinternaBeat
echo "sdk.dir=/ruta/a/Android/sdk" > local.properties   # o abrir en Android Studio
./gradlew assembleRelease     # app/build/outputs/apk/release/app-release.apk (~1.1 MB)
./gradlew testDebugUnitTest   # tests del detector con techno sintético (122/128/132/140/174 BPM)
```

El release se firma con la clave debug para instalarlo directo; cambiar `signingConfig` antes de publicar.

## Uso recomendado con Spotify

1. Música → *Activar detección de Spotify* → habilitar Linterna Beat en acceso a notificaciones.
2. Fuente *Audio interno* (si el fabricante lo bloquea, *Micrófono*).
3. Modo *Auto / Drop*, detectar *Bombo*.
4. Si el flash llega tarde (parlante Bluetooth), subir *Compensación de latencia*.

## Estructura

```
app/src/main/java/com/linternabeat/app/
  audio/BeatDetector.kt     onsets + BPM + fase (JVM puro, testeado)
  audio/AudioInputs.kt      Mic / Visualizer / PlaybackCapture + FFT por ventana
  music/MusicEngine.kt      bucle de destellos (rejilla predictiva, drops, tap tempo, reproducción de mapas)
  map/                      grabación de intentos, consolidación (MapBuilder), almacenamiento
  music/MusicService.kt     servicio foreground
  media/NowPlayingService   MediaSession (Spotify)
  media/BpmLookup.kt        ReccoBeats + GetSongBPM
  torch/                    control del flash, patrones, tile
  ui/                       Compose
```

## Limitaciones

- El flash de un teléfono tarda ~20–60 ms en reaccionar; por eso el modo *Al ritmo* adelanta el destello.
- Por encima de ~15 Hz algunos flashes no alcanzan a apagarse del todo.
- *Audio interno* (`Visualizer` sesión 0) está bloqueado en algunos ROMs; *Captura* depende de que la app de origen lo permita.
