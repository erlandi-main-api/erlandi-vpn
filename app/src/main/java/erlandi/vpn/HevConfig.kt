package erlandi.vpn

/**
 * Konfigurasi mesin tun2socks hev-socks5-tunnel 2.21.0 (MIT, heiher).
 * Mesin native menerima file YAML + fd tun dari VpnService; semua paket
 * TCP/UDP/DNS diteruskan mesin (lwIP) ke SOCKS5, bukan stack buatan tangan.
 */
object HevConfig {
    const val ENGINE_NAME = "hev-socks5-tunnel"
    const val ENGINE_VERSION = "2.21.0"
    const val MTU = 8500
    const val TUN_IPV4 = "198.18.0.1"
    const val TUN_IPV6 = "fc00::1"
    const val MAPDNS_ADDRESS = "198.18.0.2"

    /** Quote YAML single-quoted: ' digandakan. */
    fun yamlQuote(v: String): String = "'" + v.replace("'", "''") + "'"

    /** Auth hanya dikirim bila username DAN password terisi (persis sockstun
     *  upstream; native menolak config bila hanya satu yang diset). */
    fun shouldSendAuth(user: String, pass: String): Boolean =
        user.isNotEmpty() && pass.isNotEmpty()

    /**
     * Format config PERSIS contoh Android resmi heiher/sockstun
     * TProxyService.startService(): misc task-stack-size, tunnel hanya
     * mtu+icmp (tanpa ipv4/ipv6, fd Android sudah beralamat dari
     * VpnService.Builder), socks5 port/address/domain-address-type/udp,
     * auth hanya bila keduanya terisi, mapdns remote DNS.
     */
    fun build(
        address: String,
        port: Int,
        user: String,
        pass: String,
        udpEnabled: Boolean = true,
        logFile: String? = null
    ): String {
        val sb = StringBuilder()
        sb.append("misc:\n")
        sb.append("  task-stack-size: 81920\n")
        sb.append("  log-level: warn\n")
        if (!logFile.isNullOrBlank()) sb.append("  log-file: ${yamlQuote(logFile)}\n")
        sb.append("tunnel:\n")
        sb.append("  mtu: $MTU\n")
        sb.append("  icmp: 'reply'\n")
        sb.append("socks5:\n")
        sb.append("  port: ${port.coerceIn(1, 65535)}\n")
        sb.append("  address: ${yamlQuote(address)}\n")
        sb.append("  domain-address-type: 'unspec'\n")
        sb.append("  udp: '${if (udpEnabled) "udp" else "tcp"}'\n")
        if (shouldSendAuth(user, pass)) {
            sb.append("  username: ${yamlQuote(user)}\n")
            sb.append("  password: ${yamlQuote(pass)}\n")
        }
        sb.append("mapdns:\n")
        sb.append("  address: $MAPDNS_ADDRESS\n")
        sb.append("  port: 53\n")
        sb.append("  network: 100.64.0.0\n")
        sb.append("  netmask: 255.192.0.0\n")
        sb.append("  cache-size: 10000\n")
        return sb.toString()
    }

    /** Config untuk log: password selalu disensor, IP disensor bila sensor ON. */
    fun censoredForLog(config: String, censorIp: Boolean): String =
        config.lines().joinToString(" | ") { line ->
            val t = line.trim()
            when {
                t.startsWith("password:") -> "password: '***'"
                t.startsWith("username:") -> "username: '***'"
                censorIp -> LogLogic.censorText(t, true)
                else -> t
            }
        }

    /** Stats native [txPackets, txBytes, rxPackets, rxBytes] -> (up, down). */
    fun statsUpDown(stats: LongArray?): Pair<Long, Long> {
        if (stats == null || stats.size < 4) return 0L to 0L
        return stats[1].coerceAtLeast(0) to stats[3].coerceAtLeast(0)
    }
}
