package erlandi.vpn

/** Logika murni speedtest berbasis waktu v4 (diuji JVM). */
object SpeedLogic {
    const val DEFAULT_SECONDS = 10
    const val MIN_SECONDS = 1
    const val MAX_SECONDS = 120
    val presets = listOf(5, 10, 20, 30)
    /** Durasi manual detik: angka di luar rentang dijepit, bukan ditolak diam-diam. */
    fun sanitizeSeconds(value: Int): Int = value.coerceIn(MIN_SECONDS, MAX_SECONDS)
    fun parseSeconds(text: String): Int? =
        text.trim().toIntOrNull()?.let { sanitizeSeconds(it) }
    fun isPreset(seconds: Int): Boolean = seconds in presets
    fun planLabel(seconds: Int): String =
        "Download ${sanitizeSeconds(seconds)} dtk • Upload ${sanitizeSeconds(seconds)} dtk"
    data class Phase(val name: String, val seconds: Int)
    /** Jalur speedtest: tunnel nyala = eksplisit lewat SOCKS5 profil aktif
     *  (socket app di-protect dari VPN), tunnel mati = langsung. */
    fun useSocks(tunnelRunning: Boolean): Boolean = tunnelRunning
    fun pathLabel(viaTunnel: Boolean, host: String, port: Int): String =
        if (viaTunnel) "lewat SOCKS5 $host:$port" else "langsung (tunnel mati)"
    fun phases(seconds: Int): List<Phase> {
        val s = sanitizeSeconds(seconds)
        return listOf(Phase("download", s), Phase("upload", s))
    }
}

/** Endpoint speedtest + parser respons HTTP. Murni, diuji JVM. */
object SpeedEndpoints {
    data class Endpoint(val host: String, val downPath: String, val upPath: String?)
    // Cloudflare utama; request 25 MB diulang sampai durasi habis (request
    // 100 MB sekali jalan rawan ditolak/diputus di tengah lewat proxy).
    val download = listOf(
        Endpoint("speed.cloudflare.com", "/__down?bytes=25000000", "/__up"),
        Endpoint("ash-speed.hetzner.com", "/100MB.bin", null),
        Endpoint("proof.ovh.net", "/files/100Mb.dat", null)
    )
    val upload = listOf(
        Endpoint("speed.cloudflare.com", "/__down?bytes=0", "/__up"),
        Endpoint("httpbin.org", "/bytes/1024", "/post")
    )
    fun httpStatus(headers: String): Int =
        Regex("""^HTTP/\S+\s+(\d{3})""").find(headers.trimStart())
            ?.groupValues?.get(1)?.toIntOrNull() ?: -1
    fun isChunked(headers: String): Boolean =
        headers.lineSequence().any {
            it.startsWith("transfer-encoding:", true) && it.contains("chunked", true)
        }
    fun contentLength(headers: String): Long =
        headers.lineSequence().firstOrNull { it.startsWith("content-length:", true) }
            ?.substringAfter(':')?.trim()?.toLongOrNull() ?: -1L
    /** Ukuran chunk dari baris chunked-encoding, -1 bila tidak valid. */
    fun chunkSize(line: String): Long =
        line.trim().substringBefore(';').toLongOrNull(16) ?: -1L
}
