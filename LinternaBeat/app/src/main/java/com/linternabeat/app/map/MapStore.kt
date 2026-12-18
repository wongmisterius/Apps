package com.linternabeat.app.map

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class MapEntry(
    val meta: TrackMeta,
    val passes: List<MapPass>,
    val map: FlashMap?,
    /** Mapa personalizado (manual/editado); null si no hay. */
    val custom: List<CustomFlash>? = null,
)

data class MapSummary(
    val key: String, val title: String, val artist: String,
    val passes: Int, val score: Float, val reliable: Boolean, val bpm: Float,
    val fromFile: Boolean = false,
    val customCount: Int = 0,
)

/** Mapas en archivos JSON (filesDir/maps). Se guardan los intentos crudos y el mapa se recalcula. */
class MapStore(context: Context) {
    private val dir = File(context.filesDir, "maps").apply { mkdirs() }
    private val cache = HashMap<String, MapEntry?>()

    private fun file(key: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$h.json")
    }

    @Synchronized
    fun load(key: String): MapEntry? = cache.getOrPut(key) {
        val f = file(key)
        if (!f.exists()) null else runCatching { parse(JSONObject(f.readText())) }.getOrNull()
    }

    @Synchronized
    fun addPass(meta: TrackMeta, pass: MapPass): MapEntry {
        val old = load(meta.key)?.passes ?: emptyList()
        // Un análisis de archivo reemplaza al anterior; los intentos en vivo se acumulan.
        val file = if (pass.fromFile) pass else old.firstOrNull { it.fromFile }
        val live = (old.filter { !it.fromFile } + listOfNotNull(pass.takeIf { !it.fromFile }))
            .takeLast(if (file != null) MAX_PASSES - 1 else MAX_PASSES)
        val passes = listOfNotNull(file) + live
        val entry = MapEntry(meta, passes, MapBuilder.build(passes, meta.durationMs.toInt()), load(meta.key)?.custom)
        save(entry)
        return entry
    }

    /** Guarda (o borra con null) el mapa personalizado de la canción. */
    @Synchronized
    fun saveCustom(meta: TrackMeta, flashes: List<CustomFlash>?): MapEntry? {
        val old = load(meta.key)
        val list = flashes?.takeIf { it.isNotEmpty() }?.sortedBy { it.atMs }
        if (old == null && list == null) return null
        val entry = MapEntry(old?.meta ?: meta, old?.passes ?: emptyList(), old?.map, list)
        if (entry.passes.isEmpty() && list == null) { delete(meta.key); return null }
        save(entry)
        return entry
    }

    @Synchronized
    fun delete(key: String) {
        file(key).delete()
        cache[key] = null
    }

    @Synchronized
    fun summaries(): List<MapSummary> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { f -> runCatching { parse(JSONObject(f.readText())) }.getOrNull() }
        .onEach { cache[it.meta.key] = it }
        .map { e ->
            MapSummary(e.meta.key, e.meta.title, e.meta.artist, e.passes.size,
                e.map?.score ?: 0f, e.map?.reliable == true, e.map?.bpm ?: 0f, e.map?.fromFile == true,
                e.custom?.size ?: 0)
        }
        .sortedWith(compareByDescending<MapSummary> { it.reliable }.thenBy { it.title.lowercase() })

    private fun save(e: MapEntry) {
        cache[e.meta.key] = e
        val o = JSONObject()
            .put("v", 1)
            .put("key", e.meta.key).put("title", e.meta.title).put("artist", e.meta.artist)
            .put("durationMs", e.meta.durationMs)
            .put("passes", JSONArray().apply {
                e.passes.forEach { p ->
                    put(JSONObject()
                        .put("s", p.startMs).put("e", p.endMs).put("bpm", p.bpm.toDouble()).put("t", p.createdAt)
                        .put("f", p.fromFile)
                        .put("on", ints(p.onsetMs)).put("st", floats(p.strength))
                        .put("ep", ints(p.energyMs)).put("ev", floats(p.energy)))
                }
            })
        e.custom?.let { list ->
            o.put("custom", JSONArray().apply {
                list.forEach { put(JSONArray().put(it.atMs).put(it.durMs).put(Math.round(it.level * 100) / 100.0)) }
            })
        }
        val f = file(e.meta.key)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(f)
    }

    private fun parse(o: JSONObject): MapEntry {
        val meta = TrackMeta(o.getString("key"), o.optString("title"), o.optString("artist"), o.optLong("durationMs"))
        val arr = o.getJSONArray("passes")
        val passes = (0 until arr.length()).map { i ->
            val p = arr.getJSONObject(i)
            MapPass(
                p.getInt("s"), p.getInt("e"),
                toInts(p.getJSONArray("on")), toFloats(p.getJSONArray("st")),
                toInts(p.getJSONArray("ep")), toFloats(p.getJSONArray("ev")),
                p.optDouble("bpm", 0.0).toFloat(), p.optLong("t"),
                p.optBoolean("f", false),
            )
        }
        val custom = o.optJSONArray("custom")?.let { a ->
            (0 until a.length()).map { i ->
                val f = a.getJSONArray(i)
                CustomFlash(f.getInt(0), f.getInt(1), f.optDouble(2, 1.0).toFloat())
            }
        }
        return MapEntry(meta, passes, MapBuilder.build(passes, meta.durationMs.toInt()), custom)
    }

    private fun ints(a: IntArray) = JSONArray().apply { a.forEach { put(it) } }
    private fun floats(a: FloatArray) = JSONArray().apply { a.forEach { put(Math.round(it * 100) / 100.0) } }
    private fun toInts(a: JSONArray) = IntArray(a.length()) { a.getInt(it) }
    private fun toFloats(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }

    companion object {
        const val MAX_PASSES = 8
    }
}
