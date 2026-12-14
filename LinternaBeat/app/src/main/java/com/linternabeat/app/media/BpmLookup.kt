package com.linternabeat.app.media

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer

/**
 * Búsqueda del BPM de una canción.
 * 1. ReccoBeats: gratis, sin key (audio features tipo Spotify).
 * 2. GetSongBPM: opcional, requiere key + backlink.
 * Spotify retiró audio-features para apps nuevas en nov-2024.
 */
object BpmLookup {

    data class Result(val bpm: Float, val source: String)

    fun search(title: String, artist: String, getSongApiKey: String): Result? {
        val recco = runCatching { reccoBeats(title, artist) }
        recco.getOrNull()?.let { return Result(it, "ReccoBeats") }
        if (getSongApiKey.isNotBlank()) {
            getSongBpm(getSongApiKey, title, artist)?.let { return Result(it, "GetSongBPM") }
        }
        // Si ReccoBeats falló por red y no hay respaldo, propagar el error.
        recco.exceptionOrNull()?.let { throw it }
        return null
    }

    // ---------- ReccoBeats ----------

    private const val RECCO = "https://api.reccobeats.com/v1"

    private fun reccoBeats(title: String, artist: String): Float? {
        val t = cleanTitle(title)
        val wantTitle = norm(t)
        val wantArtist = norm(mainArtist(artist))
        var bestId: String? = null
        var bestScore = 0
        // La búsqueda es solo por título y devuelve máx. 200 resultados (4 páginas de 50).
        for (page in 0 until 4) {
            val json = JSONObject(get("$RECCO/track/search?size=50&page=$page&searchText=" + enc(t)))
            val arr = json.optJSONArray("content") ?: break
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title2 = norm(o.optString("trackTitle"))
                val artists = o.optJSONArray("artists")
                var artistOk = wantArtist.isEmpty()
                if (artists != null) for (k in 0 until artists.length()) {
                    val a = norm(artists.optJSONObject(k)?.optString("name").orEmpty())
                    if (a.isNotEmpty() && (a.contains(wantArtist) || wantArtist.contains(a))) artistOk = true
                }
                if (!artistOk) continue
                val score = when {
                    title2 == wantTitle -> 3
                    title2.startsWith(wantTitle) || wantTitle.startsWith(title2) -> 2
                    title2.contains(wantTitle) -> 1
                    else -> 0
                }
                if (score > bestScore) { bestScore = score; bestId = o.optString("id") }
            }
            if (bestScore == 3 || arr.length() < 50) break
        }
        val id = bestId?.takeIf { it.isNotBlank() } ?: return null
        val f = JSONObject(get("$RECCO/track/$id/audio-features"))
        val tempo = f.optDouble("tempo", 0.0).toFloat()
        return tempo.takeIf { it in 40f..250f }
    }

    // ---------- GetSongBPM ----------

    private const val GETSONG = "https://api.getsong.co/search/"

    private fun getSongBpm(apiKey: String, title: String, artist: String): Float? {
        val t = cleanTitle(title)
        return getSongQuery(apiKey, "song:$t artist:${mainArtist(artist)}", "both")
            ?: getSongQuery(apiKey, t, "song")
    }

    private fun getSongQuery(apiKey: String, lookup: String, type: String): Float? {
        val body = get("$GETSONG?api_key=${enc(apiKey)}&type=$type&lookup=${enc(lookup)}")
        val arr = JSONObject(body).optJSONArray("search") ?: return null
        for (i in 0 until arr.length()) {
            val tempo = arr.optJSONObject(i)?.optString("tempo")?.toFloatOrNull()
            if (tempo != null && tempo in 40f..250f) return tempo
        }
        return null
    }

    // ---------- util ----------

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("Accept", "application/json")
        try {
            val code = conn.responseCode
            if (code != 200) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun mainArtist(a: String) = a.split(",", "&", " feat", " ft.", " x ").first().trim()

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("[^a-z0-9]"), "")

    fun cleanTitle(s: String): String = s
        .replace(Regex("""\s*[(\[][^)\]]*\b(feat|ft\.|remaster|radio edit|original mix|extended mix|version)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+-\s+.*\b(remaster|original mix|radio edit|extended mix|version)\b.*$""", RegexOption.IGNORE_CASE), "")
        .trim()
}
