package erlandi.vpn

/**
 * Logika murni v4.6.3: ketahanan crash — batas background, batas render,
 * format jejak crash, dan fallback aman. Tanpa dependensi Android,
 * diuji di JVM.
 */
object CrashLogic {
    /** Background statis maksimum yang diterima (byte). */
    const val MAX_BG_BYTES = 20L * 1024 * 1024
    /** Background bergerak (gif/webp) maksimum: frame-nya banyak, harus ketat. */
    const val MAX_ANIMATED_BG_BYTES = 8L * 1024 * 1024
    /** Sisi terpanjang background statis setelah downsample. */
    const val MAX_BG_SIDE = 1024
    /** Sisi terpanjang background bergerak setelah target-size. */
    const val MAX_ANIMATED_SIDE = 720
    /** Kartu list yang dirender sekaligus; sisanya bertahap. */
    const val RENDER_INITIAL = 60
    const val RENDER_STEP = 60
    /** Baris maksimum per daftar di popup hasil uji. */
    const val POPUP_MAX_ROWS = 60
    /** Baris stack maksimum di jejak crash. */
    const val MAX_STACK_LINES = 12

    fun bgAcceptable(bytes: Long, animated: Boolean): Boolean {
        if (bytes <= 0) return false
        return bytes <= if (animated) MAX_ANIMATED_BG_BYTES else MAX_BG_BYTES
    }

    /**
     * Ukuran target decode: sisi terpanjang diturunkan ke maxSide,
     * rasio dipertahankan, tidak pernah memperbesar. Dimensi rusak
     * (<=0) menghasilkan maxSide x maxSide agar decode tetap terbatas.
     */
    fun targetSize(w: Int, h: Int, maxSide: Int): Pair<Int, Int> {
        val cap = maxSide.coerceAtLeast(1)
        if (w <= 0 || h <= 0) return cap to cap
        val longest = maxOf(w, h)
        if (longest <= cap) return w to h
        val scale = cap.toFloat() / longest.toFloat()
        return maxOf(1, (w * scale).toInt()) to maxOf(1, (h * scale).toInt())
    }

    /** Batas render aman: tidak negatif, tidak melebihi total. */
    fun safeRenderLimit(requested: Int, total: Int): Int =
        requested.coerceIn(0, total.coerceAtLeast(0))

    /** Tema fallback bila background custom gagal dimuat: jangan crash loop. */
    fun fallbackTheme(current: String?): String =
        if (current == AppearanceLogic.THEME_CUSTOM) AppearanceLogic.THEME_SYSTEM
        else AppearanceLogic.sanitizeTheme(current)

    /**
     * Jejak crash terakhir untuk ditampilkan/dikirim Master:
     * waktu, layar, aksi terakhir, error, stack ringkas.
     * Dibatasi agar tidak membengkakkan penyimpanan.
     */
    fun formatReport(timeMs: Long, screen: String, action: String,
                     errorClass: String, message: String?,
                     stack: List<String>): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
            java.util.Locale("id", "ID"))
        val sb = StringBuilder()
        sb.append("Waktu: ").append(fmt.format(java.util.Date(timeMs))).append('\n')
        sb.append("Layar: ").append(screen.ifBlank { "-" }.take(80)).append('\n')
        sb.append("Aksi terakhir: ").append(action.ifBlank { "-" }.take(120)).append('\n')
        sb.append("Error: ").append(errorClass.take(160))
        if (!message.isNullOrBlank()) sb.append(": ").append(message.take(300))
        sb.append('\n')
        stack.take(MAX_STACK_LINES).forEach { line ->
            sb.append("  at ").append(line.take(240)).append('\n')
        }
        return sb.toString().trim().take(4000)
    }
}
