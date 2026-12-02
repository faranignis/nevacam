package com.nevaglass.cam.update

import com.nevaglass.cam.core.Versions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val REPO_URL = "https://github.com/faranignis/nevacam"
private const val LATEST = "https://api.github.com/repos/faranignis/nevacam/releases/latest"

sealed interface UpdateResult {
    data object UpToDate : UpdateResult
    data class Available(val version: String, val notes: String, val downloadUrl: String) : UpdateResult
    data class Failed(val reason: String) : UpdateResult
}

/** Membaca rilis terbaru di GitHub dan membandingkannya dengan versi yang terpasang. */
suspend fun checkForUpdate(currentVersion: String): UpdateResult = withContext(Dispatchers.IO) {
    try {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            when (c.responseCode) {
                200 -> {
                    val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    val tag = j.optString("tag_name")
                    if (!Versions.isNewer(tag, currentVersion)) return@withContext UpdateResult.UpToDate
                    val assets = j.optJSONArray("assets")
                    var apk: String? = null
                    if (assets != null) for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.optString("name").endsWith(".apk", true)) { apk = a.optString("browser_download_url"); break }
                    }
                    UpdateResult.Available(tag.removePrefix("v"), j.optString("body").trim(), apk ?: j.optString("html_url", "$REPO_URL/releases"))
                }
                404 -> UpdateResult.UpToDate
                else -> UpdateResult.Failed("Server GitHub membalas ${c.responseCode}")
            }
        } finally { c.disconnect() }
    } catch (e: Exception) {
        UpdateResult.Failed("Tidak bisa terhubung. Periksa koneksi internet.")
    }
}
