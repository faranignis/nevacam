package com.nevaglass.cam.core

enum class Stabilizer(val label: String) { AUTO("Auto"), EIS("EIS"), OIS("OIS"), OFF("Mati") }

/**
 * Nilai yang dikirim ke Camera2. [videoMode]: 0 mati, 1 EIS, 2 EIS pada preview dan rekaman.
 * null berarti HP tidak membuka pengaturan itu, jadi tidak disentuh.
 */
data class Stabilization(val videoMode: Int?, val ois: Boolean?, val active: String)

object Stabilizers {
    /** Pilihan yang benar-benar bisa dipakai di kamera ini. */
    fun choices(eisModes: IntArray, oisModes: IntArray): List<Stabilizer> {
        val eis = eisModes.any { it > 0 }
        val ois = 1 in oisModes
        if (!eis && !ois) return emptyList()
        return listOfNotNull(Stabilizer.AUTO, Stabilizer.EIS.takeIf { eis }, Stabilizer.OIS.takeIf { ois }, Stabilizer.OFF)
    }

    /**
     * Video: Auto memakai EIS bila ada, kalau tidak OIS. Keduanya tidak dinyalakan bersamaan,
     * sesuai anjuran dokumentasi Camera2. Foto: OIS selalu dipakai bila ada.
     */
    fun resolve(choice: Stabilizer, video: Boolean, eisModes: IntArray, oisModes: IntArray): Stabilization {
        val eis = eisModes.any { it > 0 }
        val ois = 1 in oisModes
        val useEis = video && eis && (choice == Stabilizer.AUTO || choice == Stabilizer.EIS)
        val useOis = ois && (!video || choice == Stabilizer.OIS || (choice == Stabilizer.AUTO && !eis))
        val mode = if (!eis) null else if (!useEis) 0 else if (2 in eisModes) 2 else 1
        val active = when {
            useEis -> "EIS"
            useOis -> "OIS"
            !eis && !ois -> "Tak didukung"
            else -> "Mati"
        }
        return Stabilization(mode, if (ois) useOis else null, active)
    }
}

enum class NoiseMode(val label: String) {
    OFF("Mati"), AUTO("Auto"), MAX("Maks");

    /** Jumlah jepretan yang digabung. Flash tidak digabung karena tiap jepretan menyalakannya lagi. */
    fun frames(iso: Int, flashFired: Boolean): Int = when {
        this == OFF || flashFired -> 1
        this == MAX -> 6
        iso >= 1600 -> 6
        iso >= 400 -> 4
        else -> 1
    }
}
