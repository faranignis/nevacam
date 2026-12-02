package com.nevaglass.cam.core

/** Perbandingan nomor versi bergaya "v0.8.1" / "0.8.1" untuk pengecekan pembaruan. */
object Versions {
    fun parse(tag: String): List<Int>? {
        val parts = tag.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+').split('.')
        if (parts.isEmpty() || parts.size > 4) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    fun isNewer(remote: String, local: String): Boolean {
        val r = parse(remote) ?: return false
        val l = parse(local) ?: return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }
}
