package com.danilo.botonera

import org.json.JSONArray
import org.json.JSONObject

/** Un botón de la botonera: nombre, archivo MP3 (copiado al almacenamiento interno) y color. */
data class SoundButton(
    val id: String,
    val name: String,
    val fileName: String,
    val color: Int,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("fileName", fileName)
        .put("color", color)

    companion object {
        fun fromJson(o: JSONObject) = SoundButton(
            id = o.getString("id"),
            name = o.getString("name"),
            fileName = o.getString("fileName"),
            color = o.optInt("color", Palette.colors[0]),
        )

        fun listToJson(list: List<SoundButton>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        fun listFromJson(json: String?): MutableList<SoundButton> {
            if (json.isNullOrBlank()) return mutableListOf()
            val arr = JSONArray(json)
            return MutableList(arr.length()) { fromJson(arr.getJSONObject(it)) }
        }
    }
}

object Palette {
    val colors = intArrayOf(
        0xFF6A1B9A.toInt(), // violeta
        0xFFC62828.toInt(), // rojo
        0xFFEF6C00.toInt(), // naranja
        0xFF2E7D32.toInt(), // verde
        0xFF1565C0.toInt(), // azul
        0xFF00838F.toInt(), // turquesa
        0xFFAD1457.toInt(), // rosa
        0xFF4E342E.toInt(), // marrón
    )
}
