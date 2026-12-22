package erlandi.vpn

/** Logika murni v4.5: tema, mode list profil, pilihan terpilih, tinggi Beranda. */
object AppearanceLogic {
    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    const val THEME_CUSTOM = "custom"
    val themeOptions = listOf(
        THEME_SYSTEM to "Ikuti Sistem",
        THEME_LIGHT to "Putih",
        THEME_DARK to "Gelap",
        THEME_CUSTOM to "Custom Background"
    )
    fun sanitizeTheme(v: String?): String =
        if (themeOptions.any { it.first == v }) v!! else THEME_SYSTEM
    fun themeLabel(v: String?): String =
        themeOptions.firstOrNull { it.first == sanitizeTheme(v) }?.second ?: "Ikuti Sistem"
    /** true = palet terang. Custom memakai palet gelap + overlay agar teks terbaca di gambar apa pun. */
    fun useLightPalette(mode: String?, systemNight: Boolean): Boolean = when (sanitizeTheme(mode)) {
        THEME_LIGHT -> true
        THEME_DARK, THEME_CUSTOM -> false
        else -> !systemNight
    }

    const val LIST_STANDARD = "standard"
    const val LIST_COMPACT = "compact"
    const val LIST_DETAIL = "detail"
    const val LIST_GRID = "grid"
    val listOptions = listOf(
        LIST_STANDARD to "Standar",
        LIST_COMPACT to "Ringkas",
        LIST_DETAIL to "Detail",
        LIST_GRID to "Petak"
    )
    fun sanitizeListMode(v: String?): String =
        if (listOptions.any { it.first == v }) v!! else LIST_STANDARD
    fun listLabel(v: String?): String =
        listOptions.firstOrNull { it.first == sanitizeListMode(v) }?.second ?: "Standar"
    fun listColumns(v: String?): Int = if (sanitizeListMode(v) == LIST_GRID) 2 else 1

    /** Label pilihan: terpilih selalu bercentang agar posisi pilihan terbaca sekilas. */
    fun choiceLabel(label: String, selected: Boolean): String =
        if (selected) "✓ $label" else label

    /**
     * Estimasi tinggi isi Beranda v4.5 (dp, sebelum skala view 0,80x):
     * topbar 40 + hero(status 30 + power 104 + ketuk 16 + speed 52 + grafik 46)
     * + meta 58 + total penggunaan 72 + profil aktif 56 + aksi cepat 42
     * + jarak antar blok 8x8 + padding atas/bawah 16+92(nav) = 696 dp.
     * Pada skala 0,80x efektif ±557 dp, muat layar umum ±640-800 dp tanpa scroll.
     */
    fun homeContentDp(): Int = 40 + 248 + 58 + 72 + 56 + 42 + 64 + 108
    fun homeEffectiveDp(scale: Float = 0.80f): Int = (homeContentDp() * scale).toInt()
    fun homeFits(screenDp: Int, scale: Float = 0.80f): Boolean =
        homeEffectiveDp(scale) <= screenDp

    fun isAnimatedImage(nameOrMime: String): Boolean {
        val s = nameOrMime.lowercase()
        return s.contains("gif") || s.contains("webp")
    }
    fun bgExtension(nameOrMime: String): String {
        val s = nameOrMime.lowercase()
        return when {
            s.contains("gif") -> "gif"
            s.contains("png") -> "png"
            s.contains("webp") -> "webp"
            else -> "jpg"
        }
    }
    /**
     * Faktor downsample pangkat dua agar sisi terpanjang hasil decode
     * BENAR-BENAR <= maxSide (v4.6.3: rumus lama menyisakan sisi
     * sampai 2x maxSide, bitmap tetap besar dan rawan OOM).
     */
    fun sampleSize(w: Int, h: Int, maxSide: Int = CrashLogic.MAX_BG_SIDE): Int {
        if (w <= 0 || h <= 0) return 1
        val cap = maxSide.coerceAtLeast(1)
        var s = 1
        while (maxOf(w, h) / s > cap && s < 64) s *= 2
        return s
    }
}
