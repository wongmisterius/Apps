package com.linternabeat.app.torch

import com.linternabeat.app.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class LightMode(val label: String) {
    CONSTANT("Fija"), STROBE("Estrobo"), SOS("SOS"), MORSE("Morse")
}

/** Modos clásicos de linterna. */
class PatternPlayer(
    private val torch: TorchController,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
) {
    private val _active = MutableStateFlow<LightMode?>(null)
    val active: StateFlow<LightMode?> = _active.asStateFlow()

    val brightness = MutableStateFlow(prefs.torchBrightness)
    val strobeHz = MutableStateFlow(prefs.strobeHz)
    val morseText = MutableStateFlow(prefs.morseText)
    val morseUnitMs = MutableStateFlow(prefs.morseUnitMs)

    private var job: Job? = null

    fun setBrightness(v: Float) {
        brightness.value = v; prefs.torchBrightness = v
        if (_active.value == LightMode.CONSTANT) torch.set(true, torch.levelFor(v))
    }
    fun setStrobeHz(v: Float) { strobeHz.value = v; prefs.strobeHz = v }
    fun setMorseText(v: String) { morseText.value = v; prefs.morseText = v }
    fun setMorseUnit(v: Int) { morseUnitMs.value = v; prefs.morseUnitMs = v }

    @Synchronized
    fun start(mode: LightMode) {
        val prev = job
        _active.value = mode
        job = scope.launch {
            prev?.cancelAndJoin()
            try {
                when (mode) {
                    LightMode.CONSTANT -> {
                        torch.set(true, torch.levelFor(brightness.value))
                        while (isActive) delay(60_000)
                    }
                    LightMode.STROBE -> while (isActive) {
                        val period = (1000f / strobeHz.value.coerceIn(0.5f, 30f)).toLong()
                        val on = (period / 2).coerceAtLeast(15)
                        torch.set(true, torch.levelFor(brightness.value))
                        delay(on)
                        torch.set(false)
                        delay((period - on).coerceAtLeast(10))
                    }
                    LightMode.SOS -> playMorseLoop { "SOS" }
                    LightMode.MORSE -> playMorseLoop { morseText.value }
                }
            } finally {
                torch.set(false)
            }
        }
    }

    @Synchronized
    fun stop() {
        val j = job
        job = null
        _active.value = null
        scope.launch {
            j?.cancelAndJoin()
            torch.set(false)
        }
    }

    fun toggle(mode: LightMode) = if (_active.value != null) stop() else start(mode)

    private suspend fun playMorseLoop(text: () -> String) {
        while (true) {
            val unit = morseUnitMs.value.toLong()
            val words = text().uppercase().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) { delay(500); continue }
            for ((wi, word) in words.withIndex()) {
                for ((ci, ch) in word.withIndex()) {
                    val code = MORSE[ch] ?: continue
                    for ((si, sym) in code.withIndex()) {
                        torch.set(true, torch.levelFor(brightness.value))
                        delay(if (sym == '.') unit else unit * 3)
                        torch.set(false)
                        if (si < code.length - 1) delay(unit)
                    }
                    if (ci < word.length - 1) delay(unit * 3)
                }
                if (wi < words.size - 1) delay(unit * 7)
            }
            delay(unit * 10)
        }
    }

    companion object {
        val MORSE = mapOf(
            'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.",
            'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..",
            'M' to "--", 'N' to "-.", 'Ñ' to "--.--", 'O' to "---", 'P' to ".--.", 'Q' to "--.-",
            'R' to ".-.", 'S' to "...", 'T' to "-", 'U' to "..-", 'V' to "...-", 'W' to ".--",
            'X' to "-..-", 'Y' to "-.--", 'Z' to "--..",
            '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
            '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
            '.' to ".-.-.-", ',' to "--..--", '?' to "..--..", '!' to "-.-.--", '/' to "-..-.",
            '@' to ".--.-.", '-' to "-....-",
        )
    }
}
