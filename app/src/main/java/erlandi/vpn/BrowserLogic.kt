package erlandi.vpn

import java.util.concurrent.ConcurrentHashMap

/** Keputusan jalur browser: QUIC, DNS, DoT, IPv6. Murni, bisa diuji JVM. */
object BrowserLogic {
    enum class UdpAction { DNS_FAKE, DNS_REMOTE, BLOCK_QUIC, FORWARD, REJECT_UNREACHABLE }
    enum class TcpAction { DNS_TCP, REJECT_DOT, FORWARD }
    enum class Ipv6Action { TCP_RST, ICMP6_UNREACH, DROP }

    fun udpAction(dstPort: Int, dnsMode: String, udpEnabled: Boolean): UdpAction = when {
        dstPort == 53 -> if (dnsMode == "remote") UdpAction.DNS_REMOTE else UdpAction.DNS_FAKE
        // QUIC/HTTP3: tolak cepat (ICMP unreachable) agar browser fallback
        // ke TCP HTTPS lewat SOCKS5, bukan menggantung menunggu UDP relay.
        dstPort == 443 -> UdpAction.BLOCK_QUIC
        udpEnabled -> UdpAction.FORWARD
        else -> UdpAction.REJECT_UNREACHABLE
    }

    fun tcpAction(dstPort: Int): TcpAction = when (dstPort) {
        53 -> TcpAction.DNS_TCP      // DNS lewat TCP dijawab fake-IP lokal
        853 -> TcpAction.REJECT_DOT  // Private DNS/DoT: RST cepat -> fallback DNS biasa
        else -> TcpAction.FORWARD
    }

    fun ipv6Action(nextHeader: Int, tcpFlags: Int): Ipv6Action = when {
        nextHeader == 6 && tcpFlags and 0x02 != 0 -> Ipv6Action.TCP_RST
        nextHeader == 6 || nextHeader == 17 -> Ipv6Action.ICMP6_UNREACH
        else -> Ipv6Action.DROP
    }
}

data class DnsAnswer(val bytes: ByteArray, val domain: String, val qtype: Int, val fakeIp: Int)

/** Fake-IP DNS: domain -> 198.18.x.x, koneksi TCP ke fake-IP diteruskan
 *  sebagai domain ke SOCKS5. */
class FakeDns {
    private val fakeByDomain = ConcurrentHashMap<String, Int>()
    private val domainByFake = ConcurrentHashMap<Int, String>()
    @Volatile private var nextFake = (198 shl 24) or (18 shl 16) or 1

    fun domainFor(fakeIp: Int): String? = domainByFake[fakeIp]

    @Synchronized
    fun fakeIpFor(domain: String): Int {
        fakeByDomain[domain]?.let { return it }
        val ip = nextFake
        nextFake += 1
        if ((nextFake ushr 16) > 0xC613) nextFake = (198 shl 24) or (18 shl 16) or 1
        fakeByDomain[domain] = ip
        domainByFake[ip] = domain
        return ip
    }

    fun response(q: ByteArray): DnsAnswer? {
        if (q.size < 12) return null
        var pos = 12
        val labels = mutableListOf<String>()
        while (pos < q.size) {
            val l = q[pos].toInt() and 0xFF
            if (l == 0) { pos++; break }
            if (l and 0xC0 != 0 || pos + 1 + l > q.size) return null
            labels.add(String(q, pos + 1, l, Charsets.US_ASCII))
            pos += 1 + l
        }
        if (pos + 4 > q.size) return null
        val qtype = ((q[pos].toInt() and 0xFF) shl 8) or (q[pos + 1].toInt() and 0xFF)
        val questionEnd = pos + 4
        val domain = labels.joinToString(".").lowercase()
        // Hanya A yang dijawab fake-IP. AAAA/HTTPS(65)/lainnya: NOERROR kosong
        // agar browser segera pakai IPv4 fake-IP, bukan menunggu.
        val answers = if (qtype == 1 && domain.isNotEmpty()) 1 else 0
        val fake = if (answers == 1) fakeIpFor(domain) else 0
        val out = ByteArray(questionEnd + if (answers == 1) 16 else 0)
        System.arraycopy(q, 0, out, 0, questionEnd)
        out[2] = 0x81.toByte(); out[3] = 0x80.toByte()
        fun w16(off: Int, v: Int) { out[off] = (v ushr 8).toByte(); out[off + 1] = v.toByte() }
        w16(4, 1); w16(6, answers); w16(8, 0); w16(10, 0)
        if (answers == 1) {
            var o = questionEnd
            out[o++] = 0xC0.toByte(); out[o++] = 0x0C
            w16(o, 1); o += 2
            w16(o, 1); o += 2
            out[o + 2] = 0; out[o + 3] = 60; o += 4 // TTL 60
            w16(o, 4); o += 2
            out[o] = (fake ushr 24).toByte(); out[o + 1] = (fake ushr 16).toByte()
            out[o + 2] = (fake ushr 8).toByte(); out[o + 3] = fake.toByte()
        }
        return DnsAnswer(out, domain, qtype, fake)
    }
}
