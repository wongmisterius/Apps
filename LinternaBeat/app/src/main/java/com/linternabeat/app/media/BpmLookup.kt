package com.linternabeat.app.media

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Busca el BPM de una canción en GetSongBPM (API gratuita con key, requiere enlace
 * de atribución a getsongbpm.com). Spotify retiró el endpoint audio-features para
 * apps nuevas en nov-2024, por eso no se usa su Web API.
 */
object BpmLookup {
    private const val BASE = "https://api.getsong.co/search/"

    fun search(apiKey: String, title: String, artist: String): Float? {
        val t = cleanTitle(title)
        val a = artist.split(",", "&", " feat").first().trim()
        return query(apiKey, "song:$t artist:$a", "both")
            ?: query(apiKey, t, "song")
    }

    private fun query(apiKey: String, lookup: String, type: String): Float? {
        val url = URL(
            BASE + "?api_key=" + enc(apiKey) + "&type=" + type + "&lookup=" + enc(lookup)
        )
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("Accept", "application/json")
        try {
            val code = conn.responseCode
            if (code != 200) throw IOException("HTTP $code")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONObject(body).optJSONArray("search") ?: return null
            for (i in 0 until arr.length()) {
                val tempo = arr.optJSONObject(i)?.optString("tempo")?.toFloatOrNull()
                if (tempo != null && tempo in 40f..250f) return tempo
            }
            return null
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun cleanTitle(s: String): String = s
        .replace(Regex("""\s*[(\[][^)\]]*\b(feat|ft\.|remaster|radio edit|original mix|extended mix|version)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+-\s+.*\b(remaster|original mix|radio edit|extended mix|version)\b.*$""", RegexOption.IGNORE_CASE), "")
        .trim()
}
