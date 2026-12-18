package com.linternabeat.app.map

/** Flash de un mapa personalizado (manual o editado). */
data class CustomFlash(val atMs: Int, val durMs: Int, val level: Float = 1f)

/** Mapa personalizado preparado para reproducir (ordenado). */
class CustomMap(flashes: List<CustomFlash>) {
    val list: List<CustomFlash> = flashes.sortedBy { it.atMs }
    val at = IntArray(list.size) { list[it].atMs }
    val dur = IntArray(list.size) { list[it].durMs }
    val level = FloatArray(list.size) { list[it].level }
    val size get() = at.size

    fun lowerBound(posMs: Double): Int {
        var lo = 0
        var hi = at.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (at[mid] < posMs) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
