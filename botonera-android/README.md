# Botonera de sonidos (Android)

App nativa Android (Kotlin, minSdk 26 / Android 8.0+) con una grilla de botones que reproducen un MP3.

- **Tocar** un botón: reproduce su sonido (si ya estaba sonando, reinicia desde el principio). Varios botones pueden sonar a la vez.
- **Nuevo botón** (botón flotante): nombre + elegir MP3 del teléfono + color.
- **Mantener presionado** un botón: editar (nombre, color, cambiar MP3) o eliminar.
- **■** en la barra superior: detiene todos los sonidos.

El MP3 elegido se copia al almacenamiento interno de la app, así sigue funcionando aunque se borre o mueva el original. No requiere permisos.

## Instalar

`dist/Botonera-debug.apk` → copiarlo al teléfono e instalarlo (habilitar "instalar apps de origen desconocido").

## Compilar

Abrir la carpeta `botonera-android` en Android Studio, o:

```bash
./gradlew assembleDebug   # requiere Android SDK (local.properties con sdk.dir o ANDROID_HOME)
```
