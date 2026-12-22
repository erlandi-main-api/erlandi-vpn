package erlandi.vpn

/**
 * Logika murni urutan list profil + pilihan paralel uji batch.
 * Diuji di JVM. Pilihan urutan/paralel persisten di Store.
 */
object ProfileSortLogic {

    data class Option(val key: String, val label: String, val sub: String)

    val options: List<Option> = listOf(
        Option("updated_desc", "Terakhir Diupdate (terbaru)", "Last update paling baru di atas"),
        Option("updated_asc", "Terakhir Diupdate (terlama)", "Last update paling lama di atas"),
        Option("ping_fast", "Ping Tercepat", "Latensi terkecil di atas"),
        Option("ping_big", "Ping Terbesar", "Latensi terbesar di atas"),
        Option("alive_first", "Hidup Dulu", "Profil hidup, lalu belum diuji, lalu mati"),
        Option("dead_first", "Mati Dulu", "Profil mati, lalu belum diuji, lalu hidup"),
        Option("untested_first", "Belum Diuji Dulu", "Profil belum diuji di atas"),
        Option("region", "Region A–Z", "Negara region abjad, tanpa region di bawah"),
        Option("name", "Nama A–Z", "Nama profil abjad")
    )

    const val DEFAULT_KEY = "updated_desc"

    fun sanitize(key: String?): String =
        if (options.any { it.key == key }) key!! else DEFAULT_KEY

    fun label(key: String?): String =
        options.firstOrNull { it.key == sanitize(key) }?.label ?: options[0].label

    /** Last update efektif: edit/uji terakhir; profil lama fallback waktu uji/buat. */
    fun effectiveUpdatedAt(p: Profile): Long =
        maxOf(p.updatedAt, p.lastTestedAt, p.createdAt)

    private fun latencyOrMax(p: Profile): Long =
        if (p.lastLatencyMs < 0) Long.MAX_VALUE else p.lastLatencyMs

    private fun statusRank(status: Int, order: List<Int>): Int {
        val i = order.indexOf(status)
        return if (i >= 0) i else order.size
    }

    fun sort(list: List<Profile>, key: String?): List<Profile> =
        when (sanitize(key)) {
            "updated_asc" -> list.sortedWith(
                compareBy<Profile> { effectiveUpdatedAt(it) }
                    .thenBy { it.name.lowercase() })
            "ping_fast" -> list.sortedWith(
                compareBy<Profile> { latencyOrMax(it) }
                    .thenByDescending { effectiveUpdatedAt(it) }
                    .thenBy { it.name.lowercase() })
            "ping_big" -> list.sortedWith(
                compareBy<Profile> { if (it.lastLatencyMs < 0) 1 else 0 }
                    .thenByDescending { it.lastLatencyMs }
                    .thenBy { it.name.lowercase() })
            "alive_first" -> list.sortedWith(
                compareBy<Profile> { statusRank(it.lastStatus, listOf(1, -1, 0)) }
                    .thenBy { latencyOrMax(it) }
                    .thenBy { it.name.lowercase() })
            "dead_first" -> list.sortedWith(
                compareBy<Profile> { statusRank(it.lastStatus, listOf(0, -1, 1)) }
                    .thenByDescending { effectiveUpdatedAt(it) }
                    .thenBy { it.name.lowercase() })
            "untested_first" -> list.sortedWith(
                compareBy<Profile> { statusRank(it.lastStatus, listOf(-1, 1, 0)) }
                    .thenByDescending { effectiveUpdatedAt(it) }
                    .thenBy { it.name.lowercase() })
            "region" -> list.sortedWith(
                compareBy<Profile> {
                    if (it.regionCountry.isBlank()) "￿" else it.regionCountry.lowercase()
                }.thenBy { it.regionCity.lowercase() }
                    .thenBy { latencyOrMax(it) }
                    .thenBy { it.name.lowercase() })
            "name" -> list.sortedBy { it.name.lowercase() }
            else -> list.sortedWith( // updated_desc
                compareByDescending<Profile> { effectiveUpdatedAt(it) }
                    .thenBy { it.name.lowercase() })
        }
}

/** Pilihan paralel uji batch: Master memilih 2 / 4 / 8 / 16, uji tetap di angka itu. */
object ParallelLogic {
    val options: List<Int> = listOf(2, 4, 8, 16)
    const val DEFAULT = 8

    fun sanitize(choice: Int): Int = if (choice in options) choice else DEFAULT

    fun label(choice: Int): String = "Paralel ${sanitize(choice)}×"

    fun initialStage(choice: Int, itemCount: Int): Int =
        if (itemCount <= 0) 0 else minOf(sanitize(choice), itemCount)

    fun stageText(choice: Int, activeStage: Int, running: Boolean): String =
        if (running) "Paralel aktif: $activeStage (pilihan ${sanitize(choice)}×)"
        else "Pilihan paralel: ${sanitize(choice)}×"
}
