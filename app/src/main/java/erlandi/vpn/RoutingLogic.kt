package erlandi.vpn

/**
 * Rencana rute tunnel. Prinsip v4.3: normalnya tunnel jalan ke SEMUA app.
 * Default sederhana: satu route IPv4 0.0.0.0/0 + DNS 10.8.0.1 + route
 * IPv6 ::/0 yang ditolak cepat. Bypass LAN / per-app / aturan direct
 * hanya aktif bila Master menyalakannya sendiri (opt-in), default mati.
 */
object RoutingLogic {
    data class Plan(
        val ipv4Routes: List<Pair<String, Int>>,
        val ipv6DefaultRoute: Boolean,
        val dnsServer: String,
        val allApps: Boolean,
        val rulesActive: Boolean
    )

    /**
     * Mode efektif per-app. Akar bug v5.1 dari log perangkat: mode
     * tersimpan "proxy" dengan daftar aplikasi KOSONG membuat builder
     * masuk cabang allowed-application, lalu addDisallowedApplication(self)
     * ditolak Android (allowed dan disallowed tidak boleh dicampur),
     * sehingga socket mesin ke SOCKS5 loop masuk VPN sendiri.
     * Aturan: daftar kosong = global semua app, selalu.
     */
    fun effectivePerAppMode(storedMode: String, selectedCount: Int): String = when {
        storedMode == "proxy" && selectedCount > 0 -> "proxy"
        storedMode == "bypass" && selectedCount > 0 -> "bypass"
        else -> "all"
    }

    data class PerAppDecision(
        val storedMode: String,
        val effectiveMode: String,
        val allowedApps: Set<String>,
        val disallowedApps: Set<String>,
        val allApps: Boolean,
        val selfMustBeDisallowed: Boolean
    )

    /**
     * Keputusan builder: allowed XOR disallowed, tidak pernah dicampur.
     * Global/bypass: app sendiri WAJIB disallowed (anti-loop socket mesin).
     * Proxy terpilih: hanya app terpilih yang allowed; app sendiri tidak
     * masuk daftar sehingga trafiknya keluar VPN secara alami.
     */
    fun perAppDecision(storedMode: String, selected: Set<String>,
                       selfPackage: String): PerAppDecision {
        val others = selected - selfPackage
        val effective = effectivePerAppMode(storedMode, others.size)
        return when (effective) {
            "proxy" -> PerAppDecision(storedMode, effective, others, emptySet(),
                allApps = false, selfMustBeDisallowed = false)
            "bypass" -> PerAppDecision(storedMode, effective, emptySet(),
                others + selfPackage, allApps = false, selfMustBeDisallowed = true)
            else -> PerAppDecision(storedMode, "all", emptySet(), setOf(selfPackage),
                allApps = true, selfMustBeDisallowed = true)
        }
    }

    /** Health timeout tidak membunuh tunnel yang statistiknya bergerak. */
    fun healthShouldReconnect(probeFailed: Boolean, statsMoved: Boolean): Boolean =
        probeFailed && !statsMoved

    fun plan(bypassLan: Boolean, perAppMode: String, rulesEnabled: Boolean,
             ipv6Block: Boolean, selectedAppCount: Int = 1): Plan = Plan(
        ipv4Routes = if (bypassLan) publicRoutes() else listOf("0.0.0.0" to 0),
        ipv6DefaultRoute = ipv6Block,
        dnsServer = "10.8.0.1",
        allApps = effectivePerAppMode(perAppMode, selectedAppCount) == "all",
        rulesActive = rulesEnabled
    )

    fun defaultPlan(): Plan = plan(
        bypassLan = false, perAppMode = "all", rulesEnabled = false, ipv6Block = true)

    private fun ipToInt(a: Int, b: Int, c: Int, d: Int): Int =
        (a shl 24) or (b shl 16) or (c shl 8) or d

    private fun ipString(ip: Int): String =
        "${(ip ushr 24) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 8) and 0xFF}.${ip and 0xFF}"

    /** Hanya untuk opt-in bypass LAN: 0.0.0.0/0 minus rentang privat. */
    fun publicRoutes(): List<Pair<String, Int>> {
        var ranges = listOf(0L to 0xFFFFFFFFL)
        val privates = listOf(
            ipToInt(10,0,0,0).toLong() and 0xFFFFFFFFL to 8,
            ipToInt(172,16,0,0).toLong() and 0xFFFFFFFFL to 12,
            ipToInt(192,168,0,0).toLong() and 0xFFFFFFFFL to 16,
            ipToInt(127,0,0,0).toLong() and 0xFFFFFFFFL to 8,
            ipToInt(169,254,0,0).toLong() and 0xFFFFFFFFL to 16,
            ipToInt(224,0,0,0).toLong() and 0xFFFFFFFFL to 4,
            ipToInt(100,64,0,0).toLong() and 0xFFFFFFFFL to 10
        )
        for ((base, prefix) in privates) {
            val size = 1L shl (32 - prefix)
            val lo = base; val hi = base + size - 1
            val next = mutableListOf<Pair<Long, Long>>()
            for ((a, b) in ranges) {
                if (hi < a || lo > b) { next.add(a to b); continue }
                if (lo > a) next.add(a to lo - 1)
                if (hi < b) next.add(hi + 1 to b)
            }
            ranges = next
        }
        val out = mutableListOf<Pair<String, Int>>()
        for ((a0, b0) in ranges) {
            var a = a0
            while (a <= b0) {
                var maxSize = a and (-a)
                if (maxSize == 0L) maxSize = 1L shl 32
                while (a + maxSize - 1 > b0) maxSize = maxSize shr 1
                val prefix = 32 - (63 - java.lang.Long.numberOfLeadingZeros(maxSize))
                out.add(ipString(a.toInt()) to prefix.toInt())
                a += maxSize
            }
        }
        return out
    }
}
