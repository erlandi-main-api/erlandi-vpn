package erlandi.vpn

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

/** Region hasil lookup exit IP. Kosong = belum diketahui, tidak pernah dikarang. */
data class GeoInfo(
    val country: String = "",
    val countryCode: String = "",
    val city: String = "",
    val isp: String = ""
) {
    val known: Boolean get() = country.isNotBlank() || countryCode.isNotBlank()
    fun label(): String {
        if (!known) return "Region belum diketahui"
        val flag = Geo.flagEmoji(countryCode)
        val place = when {
            country.isNotBlank() && city.isNotBlank() &&
                !city.equals(country, ignoreCase = true) -> "$country • $city"
            country.isNotBlank() -> country
            else -> city
        }
        return if (flag.isNotBlank()) "$flag $place" else place
    }
    fun chipLabel(): String {
        if (!known) return "Region ?"
        val flag = Geo.flagEmoji(countryCode)
        val code = countryCode.uppercase().ifBlank { country }
        return if (flag.isNotBlank()) "$flag $code" else code
    }
}

/**
 * Auto-region dari exit IP.
 * Akar gagal v3.1-v3.4: lookup lama http://ip-api.com — cleartext HTTP
 * diblokir Android targetSdk 34, request selalu gagal, region tidak pernah
 * terdeteksi. v4: HTTPS, beberapa provider fallback berurutan, kegagalan
 * tidak di-cache permanen (Store), log [Region] per provider.
 */
object Geo {
    fun flagEmoji(countryCode: String): String {
        val cc = countryCode.trim().uppercase()
        if (cc.length != 2 || !cc.all { it in 'A'..'Z' }) return ""
        val sb = StringBuilder()
        for (ch in cc) sb.appendCodePoint(0x1F1E6 + (ch - 'A'))
        return sb.toString()
    }
    private fun unescapeJson(s: String): String {
        val out = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> { out.append('\n'); i += 2 }
                    't' -> { out.append('\t'); i += 2 }
                    'r' -> { out.append('\r'); i += 2 }
                    'u' -> {
                        val hex = s.substring(i + 2, minOf(i + 6, s.length))
                        val code = hex.toIntOrNull(16)
                        if (code != null && hex.length == 4) { out.append(code.toChar()); i += 6 }
                        else { out.append(n); i += 2 }
                    }
                    else -> { out.append(n); i += 2 }
                }
            } else { out.append(c); i++ }
        }
        return out.toString().trim()
    }
    private fun jsonField(json: String, key: String): String {
        val m = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            .find(json) ?: return ""
        return unescapeJson(m.groupValues[1])
    }
    private fun jsonBool(json: String, key: String): Boolean? {
        val m = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*(true|false)").find(json) ?: return null
        return m.groupValues[1] == "true"
    }
    fun parseIpWhoIs(json: String): GeoInfo {
        if (jsonBool(json, "success") == false) return GeoInfo()
        return GeoInfo(jsonField(json, "country"),
            jsonField(json, "country_code").uppercase(), jsonField(json, "city"),
            jsonField(json, "isp").ifBlank { jsonField(json, "org") })
    }
    fun parseIpApiCo(json: String): GeoInfo {
        if (jsonBool(json, "error") == true) return GeoInfo()
        return GeoInfo(jsonField(json, "country_name"),
            jsonField(json, "country_code").uppercase(), jsonField(json, "city"),
            jsonField(json, "org"))
    }
    fun parseFreeIpApi(json: String): GeoInfo = GeoInfo(
        jsonField(json, "countryName"), jsonField(json, "countryCode").uppercase(),
        jsonField(json, "cityName"),
        jsonField(json, "isp").ifBlank { jsonField(json, "organization") })
    fun parseIpInfo(json: String): GeoInfo {
        if (jsonBool(json, "bogon") == true) return GeoInfo()
        val code = jsonField(json, "country").uppercase()
        return GeoInfo(code, code, jsonField(json, "city"), jsonField(json, "org"))
    }
    fun parseIpApi(json: String): GeoInfo {
        if (jsonField(json, "status") != "success") return GeoInfo()
        return GeoInfo(jsonField(json, "country"),
            jsonField(json, "countryCode").uppercase(), jsonField(json, "city"),
            jsonField(json, "isp").ifBlank { jsonField(json, "org") })
    }
    fun isIpLiteral(s: String): Boolean {
        val v = s.trim(); val parts = v.split(".")
        if (parts.size == 4) return parts.all { p ->
            p.isNotEmpty() && p.all { it.isDigit() } && (p.toIntOrNull() ?: -1) in 0..255 }
        return v.contains(':') && v.all {
            it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
    }
    data class Provider(val name: String, val url: (String) -> String,
                        val parse: (String) -> GeoInfo)
    val providers: List<Provider> = listOf(
        Provider("ipwho.is", { ip -> "https://ipwho.is/" + URLEncoder.encode(ip, "UTF-8") }, ::parseIpWhoIs),
        Provider("ipapi.co", { ip -> "https://ipapi.co/" + URLEncoder.encode(ip, "UTF-8") + "/json/" }, ::parseIpApiCo),
        Provider("freeipapi", { ip -> "https://free.freeipapi.com/api/json/" + URLEncoder.encode(ip, "UTF-8") }, ::parseFreeIpApi),
        Provider("ipinfo.io", { ip -> "https://ipinfo.io/" + URLEncoder.encode(ip, "UTF-8") + "/json" }, ::parseIpInfo)
    )
    fun lookup(exitIp: String, timeoutMs: Int = 3500): GeoInfo =
        lookupLogged(exitIp, timeoutMs) {}
    fun lookupLogged(exitIp: String, timeoutMs: Int = 3500, log: (String) -> Unit): GeoInfo {
        val ip = exitIp.trim()
        if (!isIpLiteral(ip)) { log("[Region] exit IP tidak valid: '${exitIp.take(40)}'"); return GeoInfo() }
        for (provider in providers) {
            try {
                val conn = URL(provider.url(ip)).openConnection() as HttpsURLConnection
                conn.connectTimeout = timeoutMs; conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Socks5Tunnel/4.0")
                conn.setRequestProperty("Accept", "application/json")
                try {
                    val code = conn.responseCode
                    if (code != HttpURLConnection.HTTP_OK) {
                        log("[Region] ${provider.name} HTTP $code untuk $ip"); continue
                    }
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val geo = provider.parse(body)
                    if (geo.known) {
                        log("[Region] $ip -> ${geo.label()}" +
                            (if (geo.isp.isNotBlank()) " • ${geo.isp}" else "") +
                            " via ${provider.name}")
                        return geo
                    }
                    log("[Region] ${provider.name} tidak memberi region untuk $ip")
                } finally { conn.disconnect() }
            } catch (e: Exception) {
                log("[Region] ${provider.name} gagal untuk $ip: " +
                    (e.message ?: e.javaClass.simpleName).take(90))
            }
        }
        log("[Region] semua provider gagal untuk $ip")
        return GeoInfo()
    }
}
