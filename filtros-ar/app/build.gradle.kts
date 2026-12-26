import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.filtrosar"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.filtrosar"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        // Celulares reales. Para el emulador: ./gradlew assembleDebug -Pemulador
        ndk { abiFilters += if (project.hasProperty("emulador")) "x86_64" else "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Los modelos se mapean a memoria: no pueden ir comprimidos.
    androidResources { noCompress += listOf("tflite", "task") }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val camerax = "1.5.3"
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("com.google.mediapipe:tasks-vision:1.5.0")
    implementation("com.google.ai.edge.litert:litert:2.5.0")
    implementation("com.google.ai.edge.litert:litert-gpu:2.5.0")
    testImplementation("junit:junit:4.13.2")
}

// nombre -> (url, sha256)
val modelos = mapOf(
    "cat_face_localizer.tflite" to Pair(
        "https://huggingface.co/hugocornellier/cat-face-landmarks/resolve/8404a7a9a98ba7752a48f55dfba0f957381ee775/cat_face_localizer.tflite",
        "a9621320ba8ca39b706c82649737c3cb72ef10ba37200ee91e84346600bee0c7"
    ),
    "cat_face_landmarks_full.tflite" to Pair(
        "https://huggingface.co/hugocornellier/cat-face-landmarks/resolve/8404a7a9a98ba7752a48f55dfba0f957381ee775/cat_face_landmarks_full.tflite",
        "1a8b09c4b30a8211de89979244ab90e595935c27fdba1e64b433990f8a3a5b66"
    ),
    "dog_face_localizer.tflite" to Pair(
        "https://huggingface.co/hugocornellier/dog-face-landmarks/resolve/ffe69649279e0c226e7061f917550ca8608abbfe/dog_face_localizer.tflite",
        "bf13f179335cec6046f5f158e218d4f5ef577f04af2896dbe8afbddc1e814b9d"
    ),
    "dog_face_landmarks_full.tflite" to Pair(
        "https://huggingface.co/hugocornellier/dog-face-landmarks/resolve/ffe69649279e0c226e7061f917550ca8608abbfe/dog_face_landmarks_full.tflite",
        "4036cd3d332f75be99e267b414ab74e08d4c3a2d4e123d5df7db543b995dcaca"
    ),
    "face_landmarker.task" to Pair(
        "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task",
        "64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff"
    ),
    "efficientdet_lite0.tflite" to Pair(
        "https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/1/efficientdet_lite0.tflite",
        "0720bf247bd76e6594ea28fa9c6f7c5242be774818997dbbeffc4da460c723bb"
    )
)

val descargarModelos by tasks.registering {
    description = "Descarga los modelos de detección a assets y verifica su SHA-256."
    val destino = layout.projectDirectory.dir("src/main/assets").asFile
    val lista = modelos
    outputs.files(lista.keys.map { destino.resolve(it) })
    doLast {
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes())
            .joinToString("") { "%02x".format(it) }
        destino.mkdirs()
        lista.forEach { (nombre, origen) ->
            val archivo = destino.resolve(nombre)
            if (archivo.exists() && sha(archivo) == origen.second) return@forEach
            logger.lifecycle("Descargando $nombre")
            val tmp = destino.resolve("$nombre.part")
            URI(origen.first).toURL().openStream().use { e -> tmp.outputStream().use { e.copyTo(it) } }
            check(sha(tmp) == origen.second) { "SHA-256 inesperado en $nombre" }
            check(tmp.renameTo(archivo)) { "No se pudo guardar $nombre" }
        }
    }
}
tasks.named("preBuild") { dependsOn(descargarModelos) }
