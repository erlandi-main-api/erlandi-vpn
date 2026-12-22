package erlandi.vpn

/**
 * Logika murni v4.6: log efisien (ring buffer 50 baris), sensor IP,
 * dan katalog deskripsi switch untuk detail. Tanpa dependensi Android,
 * diuji di JVM.
 */
object LogLogic {
    /** Log koneksi hanya menyimpan 50 baris terakhir. */
    const val MAX_LOG_LINES = 50

    /** Hasil uji tersimpan dibatasi agar memori tidak tumbuh tanpa batas. */
    const val MAX_STORED_RESULTS = 500

    /**
     * Ring buffer baris log: menambah baris ke-51 otomatis menghapus
     * baris tertua. Memori tetap, render cukup 50 baris.
     */
    class RingBuffer(private val capacity: Int = MAX_LOG_LINES) {
        private val lines = ArrayDeque<String>()
        @Synchronized fun add(line: String) {
            lines.addLast(line)
            while (lines.size > capacity) lines.removeFirst()
        }
        @Synchronized fun snapshot(): List<String> = lines.toList()
        @Synchronized fun text(): String = lines.joinToString("\n")
        @Synchronized fun clear() { lines.clear() }
        @Synchronized fun size(): Int = lines.size
    }

    /** Potong daftar hasil uji ke batas simpan, yang terbaru dipertahankan. */
    fun <T> trimResults(results: List<T>, max: Int = MAX_STORED_RESULTS): List<T> =
        if (results.size <= max) results else results.takeLast(max)

    // ---------- Sensor IP (untuk pamer, aman) ----------

    private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
    private val IPV6 = Regex("""\b(?:[0-9a-fA-F]{0,4}:){2,7}[0-9a-fA-F]{0,4}\b""")

    fun isIpv4(s: String): Boolean {
        val parts = s.trim().split(".")
        return parts.size == 4 && parts.all {
            it.isNotEmpty() && it.all { ch -> ch.isDigit() } &&
                (it.toIntOrNull() ?: -1) in 0..255
        }
    }

    fun isIpv6(s: String): Boolean =
        s.contains(":") && s.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }

    /**
     * Sensor kuat satu IP (v4.6.1): IPv4 -> "***.***.***.***",
     * IPv6 -> "***:***:…:***". Tidak ada oktet/hextet asli yang terlihat.
     * Hostname tidak diubah.
     */
    fun censorIp(value: String): String {
        val s = value.trim()
        if (isIpv4(s)) return "***.***.***.***"
        if (isIpv6(s)) return "***:***:…:***"
        return value
    }

    /** Nama profil untuk tampilan: IP di dalam nama ikut tersensor. */
    fun displayName(name: String, censor: Boolean): String = censorText(name, censor)

    /**
     * Nilai edit aman sensor: field tampil tersensor, menyimpan tanpa
     * mengubah mengembalikan data asli, bukan teks sensor.
     */
    fun resolveEdited(original: String, shown: String, edited: String): String =
        if (edited == shown) original else edited

    /** Host untuk tampilan: IP tersensor bila aktif, hostname tetap. */
    fun displayHost(host: String, censor: Boolean): String =
        if (censor) censorIp(host) else host

    fun displayHostPort(host: String, port: Int, censor: Boolean): String =
        displayHost(host, censor) + ":" + port

    /** Sensor semua IP di dalam teks bebas (log, alasan gagal, label jalur). */
    fun censorText(text: String, censor: Boolean): String {
        if (!censor || text.isEmpty()) return text
        var out = IPV4.replace(text) { censorIp(it.value) }
        out = IPV6.replace(out) { m ->
            if (m.value.count { it == ':' } >= 2) censorIp(m.value) else m.value
        }
        return out
    }

    // ---------- Katalog switch: deskripsi di detail ----------

    data class SwitchSpec(val key: String, val title: String, val desc: String)

    /** Semua switch aplikasi; deskripsi lengkap hanya tampil di detail. */
    val switchCatalog: List<SwitchSpec> = listOf(
        SwitchSpec("censorIp", "Sensor Semua IP",
            "ON: semua IP tersensor di menu Uji, hasil uji, popup, profil, " +
                "dan log (mis. 103.***.***.21). Aman untuk pamer/screenshot. " +
                "Data asli dan koneksi tidak berubah."),
        SwitchSpec("autoBestPing", "Auto Gunakan Ping Terbaik",
            "ON: setelah uji batch selesai, profil hidup berlatensi terendah " +
                "otomatis dipakai dan di-connect. Bila tunnel jalan dengan profil " +
                "lebih lambat, langsung pindah ke yang tercepat."),
        SwitchSpec("autoSwitchSlow", "Auto Pindah Ketika IP Lambat",
            "ON: latensi profil aktif dipantau berkala. Bila di atas ambang " +
                "atau gagal 3 kali berturut, otomatis pindah ke profil hidup " +
                "tercepat lain (cooldown 2 menit anti bolak-balik). " +
                "Tidak pernah menghidupkan tunnel yang Master matikan manual."),
        SwitchSpec("killSwitch", "Kill switch",
            "Bila proxy putus, trafik diblokir di tunnel — tidak bocor " +
                "lewat koneksi langsung."),
        SwitchSpec("autoReconnect", "Auto-reconnect",
            "Tunnel menyambung ulang otomatis dengan jeda bertahap saat proxy putus."),
        SwitchSpec("startOnBoot", "Start on boot",
            "Tunnel mulai otomatis setelah HP restart. Butuh izin VPN sudah pernah diberikan."),
        SwitchSpec("bypassLan", "Bypass LAN / IP privat",
            "Default OFF: semua trafik masuk tunnel. ON hanya bila Master mau " +
                "trafik lokal (192.168.x, 10.x, 172.16.x) langsung."),
        SwitchSpec("rulesEnabled", "Aktifkan aturan direct/proxy",
            "OFF berarti aturan domain/IP diabaikan dan semua app jalan lewat SOCKS5."),
        SwitchSpec("udpEnabled", "UDP lewat SOCKS5",
            "UDP diteruskan via UDP ASSOCIATE. Butuh server SOCKS5 yang " +
                "mendukungnya; bila OFF, UDP selain DNS diblokir."),
        SwitchSpec("ipv6Block", "Blokir IPv6 (anti-bocor)",
            "IPv6 diblokir di tunnel agar tidak bocor di luar proxy. " +
                "OFF berarti IPv6 tidak di-route sama sekali.")
    )

    fun switchSpec(key: String): SwitchSpec? = switchCatalog.firstOrNull { it.key == key }

    /** Label status ringkas di baris utama switch (deskripsi di detail). */
    fun switchStatusLabel(on: Boolean): String = if (on) "ON" else "OFF"
}
