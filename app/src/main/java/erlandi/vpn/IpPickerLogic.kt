package erlandi.vpn

/**
 * Logika murni pemilih IP dari Beranda (v4.6.4): IP/profil hidup
 * terurut ping/latensi tercepat, pilihan region menyaring daftar,
 * urutan tetap ping tercepat. Diuji di JVM.
 */
object IpPickerLogic {

    const val ALL_REGIONS = ""
    const val PAGE_SIZE = 60

    data class RegionOption(val key: String, val label: String, val count: Int)

    /** Kunci region stabil: kode negara, fallback nama negara. */
    fun regionKey(p: Profile): String =
        p.regionCountryCode.trim().uppercase().ifBlank { p.regionCountry.trim() }

    private fun latencyOrMax(p: Profile): Long =
        if (p.lastLatencyMs < 0) Long.MAX_VALUE else p.lastLatencyMs

    /** Hanya profil hidup ber-host, ping tercepat di atas. */
    fun aliveByPing(profiles: List<Profile>): List<Profile> =
        profiles.filter { it.lastStatus == 1 && it.host.isNotBlank() }
            .sortedWith(compareBy<Profile> { latencyOrMax(it) }
                .thenBy { it.name.lowercase() }
                .thenBy { it.host.lowercase() }
                .thenBy { it.port })

    /** Pilihan region dari profil hidup saja, abjad negara. */
    fun regionOptions(profiles: List<Profile>): List<RegionOption> {
        val alive = aliveByPing(profiles)
        val grouped = alive.filter { regionKey(it).isNotBlank() }
            .groupBy { regionKey(it) }
        return grouped.entries.map { (key, list) ->
            val sample = list.first()
            val country = sample.regionCountry.ifBlank { key }
            val flag = Geo.flagEmoji(sample.regionCountryCode)
            RegionOption(key, if (flag.isNotBlank()) "$flag $country" else country, list.size)
        }.sortedBy { it.label.lowercase() }
    }

    fun filterRegion(list: List<Profile>, regionKey: String): List<Profile> =
        if (regionKey.isBlank()) list
        else list.filter { regionKey(it).equals(regionKey, ignoreCase = true) }

    fun search(list: List<Profile>, query: String): List<Profile> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return list
        return list.filter {
            it.name.lowercase().contains(q) || it.host.lowercase().contains(q) ||
                it.regionCountry.lowercase().contains(q) ||
                it.regionCountryCode.lowercase().contains(q) ||
                it.regionCity.lowercase().contains(q)
        }
    }

    /** Daftar final pemilih: hidup, filter region, cari, tetap ping tercepat. */
    fun pickerList(profiles: List<Profile>, regionKey: String, query: String): List<Profile> =
        search(filterRegion(aliveByPing(profiles), regionKey), query)

    fun page(list: List<Profile>, limit: Int): List<Profile> =
        list.take(limit.coerceAtLeast(0))

    fun remaining(total: Int, shown: Int): Int = (total - shown).coerceAtLeast(0)
}
