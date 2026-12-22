package erlandi.vpn

import java.net.URLDecoder

/** Satu entri SOCKS5 hasil parse batch import. Murni Kotlin, tanpa dependensi Android. */
data class ParsedSocks(
    val host: String,
    val port: Int,
    val user: String = "",
    val pass: String = "",
    val name: String = ""
) {
    fun dedupeKey(): String = host.lowercase() + ":" + port + "@" + user
    fun display(): String = host + ":" + port + if (user.isNotEmpty()) "@" + user else ""
}

data class BatchFailure(val raw: String, val reason: String)

data class BatchParseResult(
    val entries: List<ParsedSocks>,
    val failures: List<BatchFailure>
)

data class BatchPlan(
    val toAdd: List<ParsedSocks>,
    val duplicates: List<ParsedSocks>
)

/**
 * Parser batch import SOCKS5.
 *
 * Empat format utama (persis perintah Master, prioritas mutlak):
 *   1. sock5s://ip:port
 *   2. ip:port
 *   3. sock5s://ip:port@username:pw
 *   4. ip:port@username:pw
 * Paste sekaligus banyak baris, tiap baris satu entri.
 *
 * Varian tambahan (tidak mengganggu empat format di atas):
 *   socks5://ip:port, socks5://username:pw@ip:port, ip:port:username:pw,
 *   pemisah enter/koma/titik/spasi/| antar entri, hostname selain IP, fragmen #nama.
 */
object BatchImport {

    private val SCHEMES = listOf("sock5s://", "socks5://", "socks://", "sock5://")

    /**
     * Pecah teks paste menjadi entri mentah.
     * Pemisah antar entri: enter, koma, titik, spasi, atau | (titik koma juga diterima).
     * Titik TIDAK di-split naif karena IP/hostname mengandung titik; token yang
     * mengandung titik pemisah diekstrak dengan validasi rekursif (expandDotJoined).
     */
    fun splitEntries(text: String): List<String> =
        text.split(Regex("[\\s,;|]+"))
            .map { it.trim().trim('"', '\'').trim('.') }
            .filter { it.isNotEmpty() }
            .flatMap { expandDotJoined(it) }

    /**
     * Ekstrak entri yang digabung pemisah titik, mis:
     *   1.2.3.4:1080.5.6.7.8:1080
     *   sock5s://1.2.3.4:1080@username:pw.sock5s://5.6.7.8:1080@username:pw
     * Titik pemisah adalah titik di mana sisi kiri adalah entri valid utuh
     * dan sisi kanan terurai menjadi entri-entri valid. Titik di dalam
     * IP/hostname/password tidak memenuhi syarat itu, jadi tidak merusak entri.
     */
    private fun expandDotJoined(token: String): List<String> {
        if (parseOne(token).first != null) return listOf(token)
        for (i in token.indices) {
            if (token[i] != '.') continue
            val left = token.substring(0, i)
            val right = token.substring(i + 1).trim('.')
            if (left.isEmpty() || right.isEmpty()) continue
            if (parseOne(left).first == null) continue
            val rightParts = expandDotJoined(right)
            if (rightParts.all { parseOne(it).first != null }) {
                return listOf(left) + rightParts
            }
        }
        return listOf(token)
    }

    fun parseBatch(text: String): BatchParseResult {
        val entries = mutableListOf<ParsedSocks>()
        val failures = mutableListOf<BatchFailure>()
        for (raw in splitEntries(text)) {
            val r = parseOne(raw)
            if (r.first != null) entries.add(r.first!!) else failures.add(BatchFailure(raw, r.second))
        }
        return BatchParseResult(entries, failures)
    }

    /** Rencanakan import: lewati duplikat host:port+username (terhadap profil lama & sesama batch). */
    fun planImport(entries: List<ParsedSocks>, existingKeys: Set<String>): BatchPlan {
        val seen = existingKeys.toMutableSet()
        val toAdd = mutableListOf<ParsedSocks>()
        val duplicates = mutableListOf<ParsedSocks>()
        for (e in entries) {
            if (seen.contains(e.dedupeKey())) duplicates.add(e)
            else { seen.add(e.dedupeKey()); toAdd.add(e) }
        }
        return BatchPlan(toAdd, duplicates)
    }

    /** Parse satu entri. Return (hasil, "") bila sukses, (null, alasan) bila gagal. */
    fun parseOne(rawInput: String): Pair<ParsedSocks?, String> {
        var s = rawInput.trim()
        if (s.isEmpty()) return null to "baris kosong"
        if (s.any { it.isWhitespace() }) return null to "mengandung spasi"

        // skema opsional
        val lower = s.lowercase()
        for (scheme in SCHEMES) {
            if (lower.startsWith(scheme)) { s = s.substring(scheme.length); break }
        }
        if (s.contains("://")) return null to "skema tidak dikenali"

        // fragmen #nama opsional
        var name = ""
        if (s.contains("#")) {
            name = decode(s.substringAfter("#"))
            s = s.substringBefore("#")
        }
        // path sisa (mis. socks5://ip:port/) diabaikan bila kosong
        if (s.endsWith("/")) s = s.dropLast(1)
        if (s.isEmpty()) return null to "host kosong"

        var host: String
        var port: Int
        var user = ""
        var pass = ""

        if (s.contains("@")) {
            val left = s.substringBeforeLast("@")
            val right = s.substringAfterLast("@")
            if (left.isEmpty() || right.isEmpty()) return null to "format @ tidak lengkap"
            val leftHp = parseHostPort(left)
            val rightHp = parseHostPort(right)
            when {
                // Format Master: ip:port@username:pw
                // Diprioritaskan bila sisi kiri jelas host:port (IP atau hostname bertitik).
                leftHp != null && isClearlyHost(leftHp.first) -> {
                    host = leftHp.first; port = leftHp.second
                    val auth = parseAuth(right) ?: return null to "username kosong"
                    user = auth.first; pass = auth.second
                }
                // Varian standar: username:pw@ip:port
                rightHp != null -> {
                    host = rightHp.first; port = rightHp.second
                    val auth = parseAuth(left) ?: return null to "username kosong"
                    user = auth.first; pass = auth.second
                }
                leftHp != null -> {
                    host = leftHp.first; port = leftHp.second
                    val auth = parseAuth(right) ?: return null to "username kosong"
                    user = auth.first; pass = auth.second
                }
                else -> return null to "host:port tidak ditemukan (port harus angka 1-65535)"
            }
        } else {
            val hp = parseHostPort(s)
            if (hp != null) {
                host = hp.first; port = hp.second
            } else {
                // Varian ip:port:username:pw
                val parts = splitColonRespectingBracket(s)
                if (parts.size >= 4) {
                    val p = parts[1].toIntOrNull()
                    if (p == null) return null to "port bukan angka"
                    host = stripBracket(parts[0]); port = p
                    user = decode(parts[2]); pass = decode(parts.subList(3, parts.size).joinToString(":"))
                    if (user.isEmpty()) return null to "username kosong"
                } else {
                    return null to "format tidak dikenali, pakai ip:port"
                }
            }
        }

        // Password yang berakhir pola ".host:port" berarti token ini sebenarnya
        // beberapa entri digabung pemisah titik; tolak sebagai entri tunggal
        // agar expandDotJoined memecahnya. Contoh: ip:port@u:pw.5.6.7.8:1080
        if (pass.matches(Regex(""".*\.(?:\d{1,3}(?:\.\d{1,3}){3}|[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)+):\d{1,5}"""))) {
            return null to "terdeteksi entri berikutnya setelah pemisah titik"
        }
        if (host.isEmpty()) return null to "host kosong"
        if (!isValidHost(host)) return null to "host tidak valid: $host"
        if (port !in 1..65535) return null to "port di luar 1-65535: $port"
        return ParsedSocks(host, port, user, pass, name) to ""
    }

    /** "host:port" -> (host, port) bila port angka; null bila bukan pola host:port. */
    private fun parseHostPort(s: String): Pair<String, Int>? {
        val parts = splitColonRespectingBracket(s)
        if (parts.size != 2) return null
        val port = parts[1].toIntOrNull() ?: return null
        val host = stripBracket(parts[0])
        if (host.isEmpty()) return null
        return host to port
    }

    /** "username:pw" atau "username" -> (user, pass); null bila username kosong. */
    private fun parseAuth(s: String): Pair<String, String>? {
        val user = decode(s.substringBefore(":"))
        if (user.isEmpty()) return null
        val pass = if (s.contains(":")) decode(s.substringAfter(":")) else ""
        return user to pass
    }

    private fun splitColonRespectingBracket(s: String): List<String> {
        if (s.startsWith("[")) {
            val close = s.indexOf(']')
            if (close > 0) {
                val host = s.substring(0, close + 1)
                val rest = s.substring(close + 1)
                if (rest.startsWith(":")) return listOf(host) + rest.substring(1).split(":")
                return listOf(host)
            }
        }
        return s.split(":")
    }

    private fun stripBracket(h: String): String =
        if (h.startsWith("[") && h.endsWith("]")) h.substring(1, h.length - 1) else h

    /** Host jelas: IPv4, IPv6, atau hostname mengandung titik. */
    private fun isClearlyHost(h: String): Boolean =
        h.contains(".") || h.contains(":")

    private fun isValidHost(h: String): Boolean {
        if (h.contains(":")) {
            // IPv6 (sudah tanpa kurung siku): hex, titik dua, titik
            return h.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
        }
        if (h.length > 253) return false
        // IPv4 atau hostname: label alfanumerik/strip dipisah titik
        return h.split(".").all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                label.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
                !label.startsWith("-") && !label.endsWith("-")
        }
    }

    private fun decode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (_: Exception) { s }
}
