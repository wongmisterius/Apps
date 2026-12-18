package com.linternabeat.app.data

import android.content.Context
import com.linternabeat.app.music.AudioSourceType
import com.linternabeat.app.music.MusicSettings
import com.linternabeat.app.music.SyncMode

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("linterna_beat", Context.MODE_PRIVATE)
    private val cache = context.getSharedPreferences("bpm_cache", Context.MODE_PRIVATE)

    fun loadMusic(): MusicSettings {
        val d = MusicSettings()
        return MusicSettings(
            source = enumOr(sp.getString("m_source", null), d.source),
            mode = enumOr(sp.getString("m_mode", null), d.mode),
            subdivision = sp.getFloat("m_subdiv", d.subdivision),
            flashMs = sp.getInt("m_flash", d.flashMs),
            sensitivity = sp.getFloat("m_sens", d.sensitivity),
            focus = enumOr(sp.getString("m_focus", null), d.focus),
            brightness = sp.getFloat("m_bright", d.brightness),
            latencyMs = sp.getInt("m_latency", d.latencyMs),
            screenFlash = sp.getBoolean("m_screen", d.screenFlash),
            pauseWithPlayer = sp.getBoolean("m_pause", d.pauseWithPlayer),
            useSongBpm = sp.getBoolean("m_songbpm", d.useSongBpm),
            dynamicBrightness = sp.getBoolean("m_dyn", d.dynamicBrightness),
            useMaps = sp.getBoolean("m_usemaps", d.useMaps),
            recordMaps = sp.getBoolean("m_recmaps", d.recordMaps),
        )
    }

    fun saveMusic(s: MusicSettings) {
        sp.edit()
            .putString("m_source", s.source.name)
            .putString("m_mode", s.mode.name)
            .putFloat("m_subdiv", s.subdivision)
            .putInt("m_flash", s.flashMs)
            .putFloat("m_sens", s.sensitivity)
            .putString("m_focus", s.focus.name)
            .putFloat("m_bright", s.brightness)
            .putInt("m_latency", s.latencyMs)
            .putBoolean("m_screen", s.screenFlash)
            .putBoolean("m_pause", s.pauseWithPlayer)
            .putBoolean("m_songbpm", s.useSongBpm)
            .putBoolean("m_dyn", s.dynamicBrightness)
            .putBoolean("m_usemaps", s.useMaps)
            .putBoolean("m_recmaps", s.recordMaps)
            .apply()
    }

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = sp.edit().putString("api_key", v.trim()).apply()

    var torchBrightness: Float
        get() = sp.getFloat("t_bright", 1f)
        set(v) = sp.edit().putFloat("t_bright", v).apply()

    var strobeHz: Float
        get() = sp.getFloat("t_hz", 8f)
        set(v) = sp.edit().putFloat("t_hz", v).apply()

    var morseText: String
        get() = sp.getString("t_morse", "SOS") ?: "SOS"
        set(v) = sp.edit().putString("t_morse", v).apply()

    var morseUnitMs: Int
        get() = sp.getInt("t_unit", 180)
        set(v) = sp.edit().putInt("t_unit", v).apply()

    fun cachedBpm(key: String): Float? = cache.getFloat(key, 0f).takeIf { it > 0f }
    fun cacheBpm(key: String, bpm: Float) = cache.edit().putFloat(key, bpm).apply()

    private inline fun <reified E : Enum<E>> enumOr(name: String?, def: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: def

}
