package com.linternabeat.app.torch

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/** Acceso thread-safe al flash. Evita llamadas redundantes (cada una es un binder call). */
class TorchController(context: Context) {
    private val cm = context.getSystemService(CameraManager::class.java)
    val cameraId: String? = findFlashCamera()
    val hasFlash get() = cameraId != null

    /** Niveles de intensidad (Android 13+). 1 = sin control de intensidad. */
    val maxLevel: Int = run {
        val id = cameraId
        if (id != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL)
            }.getOrNull() ?: 1
        } else 1
    }
    val supportsLevels get() = maxLevel > 1

    private val _isOn = MutableStateFlow(false)
    val isOn: StateFlow<Boolean> = _isOn.asStateFlow()
    private val _available = MutableStateFlow(true)
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private var lastOn = false
    private var lastLevel = -1

    init {
        cm.registerTorchCallback(object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(id: String, enabled: Boolean) {
                if (id == cameraId) { _isOn.value = enabled; _available.value = true }
            }
            override fun onTorchModeUnavailable(id: String) {
                if (id == cameraId) _available.value = false
            }
        }, Handler(Looper.getMainLooper()))
    }

    private fun findFlashCamera(): String? = runCatching {
        cm.cameraIdList.firstOrNull { id ->
            val c = cm.getCameraCharacteristics(id)
            c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    /** Convierte 0..1 a nivel de hardware. */
    fun levelFor(fraction: Float): Int =
        if (maxLevel <= 1) 1 else (fraction * maxLevel).roundToInt().coerceIn(1, maxLevel)

    @Synchronized
    fun set(on: Boolean, level: Int = maxLevel) {
        val id = cameraId ?: return
        try {
            if (on) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && maxLevel > 1) {
                    val l = level.coerceIn(1, maxLevel)
                    if (!lastOn || l != lastLevel) {
                        cm.turnOnTorchWithStrengthLevel(id, l)
                        lastLevel = l
                    }
                } else if (!lastOn) {
                    cm.setTorchMode(id, true)
                }
                lastOn = true
            } else {
                if (lastOn || _isOn.value) cm.setTorchMode(id, false)
                lastOn = false
                lastLevel = -1
            }
        } catch (e: Exception) {
            // Cámara en uso por otra app, etc.
            Log.w("Torch", "setTorch($on) falló: ${e.message}")
            lastOn = false
            lastLevel = -1
        }
    }
}
