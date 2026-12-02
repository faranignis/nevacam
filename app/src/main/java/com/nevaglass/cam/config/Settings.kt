package com.nevaglass.cam.config

import android.app.ActivityManager
import android.content.Context
import com.nevaglass.cam.core.Aspect
import com.nevaglass.cam.core.Filter
import com.nevaglass.cam.core.NoiseMode
import com.nevaglass.cam.core.Stabilizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class CamMode(val label: String) {
    CINEMATIC("CINEMATIC"), VIDEO("VIDEO"), PHOTO("PHOTO"), PORTRAIT("PORTRAIT"), LIVE("LIVE");
    val isVideo get() = this == CINEMATIC || this == VIDEO
}

enum class UiTier(val label: String) { LITE("Lite"), PRO("Pro") }
enum class FlashMode(val label: String) { OFF("Mati"), AUTO("Auto"), ON("Nyala") }
enum class PhotoFormat { JPG, HEIF }
enum class VideoRes(val label: String) { HD("HD"), FHD("FHD"), UHD("4K") }
enum class BokehEngine(val label: String) { AI("AI"), LITE("Lite") }

@Serializable
data class Settings(
    val tier: UiTier = UiTier.LITE,
    val flash: FlashMode = FlashMode.OFF,
    val live: Boolean = false,
    val aspect: Aspect = Aspect.R4_3,
    val timer: Int = 0,
    val ev: Float = 0f,
    val filter: Filter = Filter.ASLI,
    val night: Boolean = false,
    val hdr: Boolean = false,
    val format: PhotoFormat = PhotoFormat.JPG,
    /** Resolusi foto "LEBARxTINGGI" (sensor); null = tertinggi yang tersedia. */
    val resolution: String? = null,
    val videoRes: VideoRes = VideoRes.FHD,
    /** Efek bokeh GL di Cinematic; matikan bila video hasilnya bermasalah di HP tertentu. */
    val videoBokeh: Boolean = true,
    val fps: Int = 30,
    val cineFps: Int = 24,
    val aperture: Float = 2.8f,
    val engine: BokehEngine = BokehEngine.LITE,
    val faceTrack: Boolean = true,
    /** Efek kedalaman (bokeh) di Portrait dan Cinematic. */
    val depth: Boolean = true,
    val grid: Boolean = true,
    /** Jepret cepat: tanpa jeda shutter bila HP mendukung, satu frame, diolah di latar belakang. */
    val fast: Boolean = true,
    val stabilizer: Stabilizer = Stabilizer.AUTO,
    val noise: NoiseMode = NoiseMode.AUTO,
    /** Warna dan tone mirip iPhone 13 pada foto. */
    val iphoneLook: Boolean = true,
    /** Tulis EXIF kamera iPhone 13 (hanya JPG). */
    val iphoneExif: Boolean = true,
    val lastUri: String? = null,
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("nevacam", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun load(context: Context): Settings =
        prefs.getString(KEY, null)?.let { runCatching { json.decodeFromString(Settings.serializer(), it) }.getOrNull() }
            ?: defaults(context)

    fun save(s: Settings) {
        prefs.edit().putString(KEY, json.encodeToString(Settings.serializer(), s)).apply()
    }

    /** Pertama kali dibuka: HP dengan RAM besar mendapat UI Pro + mesin AI, sisanya Lite. */
    private fun defaults(context: Context): Settings {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val strong = !am.isLowRamDevice && info.totalMem > 5_500_000_000L
        return if (strong) Settings(tier = UiTier.PRO, engine = BokehEngine.AI) else Settings()
    }

    /** Pemberitahuan resmi hanya ditampilkan sekali setelah pemasangan. */
    fun noticeSeen(): Boolean = prefs.getBoolean(NOTICE, false)
    fun markNoticeSeen() { prefs.edit().putBoolean(NOTICE, true).apply() }

    private companion object { const val KEY = "settings"; const val NOTICE = "notice_seen" }
}
