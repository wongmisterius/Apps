# Filtros AR

App Android con filtros de cámara en vivo para personas, gatos y perros.

| Filtro | Efecto |
|---|---|
| Normal | Cámara sin cambios |
| Meep | Cabeza ancha, ojos enormes y juntos, hocico casi borrado, orejas angostas y cuello gigante |

La foto se guarda en `Imágenes/FiltrosAR`. Las imágenes se procesan en el teléfono y no se envían a ningún lado. El permiso de internet que aparece en el APK lo agrega MediaPipe para sus estadísticas de uso.

## Compilar

Requiere Android 10+ (arm64). Abrir `filtros-ar/` en Android Studio, o:

```bash
./gradlew assembleDebug              # celular
./gradlew assembleDebug -Pemulador   # emulador x86_64
./gradlew testDebugUnitTest
```

La primera compilación descarga los modelos (unos 65 MB) a `app/src/main/assets` y verifica su SHA-256.

## Cómo funciona

```
CameraX 720p → FrameAnalyzer ─┬─ HumanTracker (MediaPipe, 478 puntos)
                              └─ PetTracker (EfficientDet → localizador → 48/46 puntos)
             → FaceGeometry (cara normalizada, igual para las tres especies)
             → MeepWarp → WarpMesh → FilterRenderer (OpenGL)
```

- Se dibuja el mismo cuadro que se analizó, por eso el filtro no se despega de la cara.
- Los puntos faciales de mascotas usan GPU solo si coincide con la CPU y es más rápida.

**Agregar un filtro:** crear un `Warp` en `filters/` y sumarlo al enum `ArFilter`.

## Licencias de los modelos

| Modelo | Licencia |
|---|---|
| Face Landmarker y EfficientDet-Lite0 (Google) | Apache 2.0 |
| [cat-face-landmarks](https://huggingface.co/hugocornellier/cat-face-landmarks) y [dog-face-landmarks](https://huggingface.co/hugocornellier/dog-face-landmarks) | **CC BY-NC 4.0: solo uso no comercial** |

Para publicar la app con fines comerciales hay que reemplazar los modelos de gato y perro.
