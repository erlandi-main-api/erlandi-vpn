package erlandi.vpn

/** Total byte satu arah pasangan download/upload. */
data class UsageTotals(val down: Long = 0, val up: Long = 0) {
    val total: Long get() = down + up
    operator fun plus(o: UsageTotals) = UsageTotals(down + o.down, up + o.up)
}

data class ProfileUsage(
    val id: String,
    val name: String,
    val down: Long = 0,
    val up: Long = 0
) {
    val total: Long get() = down + up
}

/** Snapshot statistik persisten semua sesi. */
data class UsageSnapshot(
    val totalDown: Long = 0,
    val totalUp: Long = 0,
    val totalUptimeSec: Long = 0,
    val sessionCount: Int = 0,
    val peakDownBps: Long = 0,
    val peakUpBps: Long = 0,
    val days: Map<Long, UsageTotals> = emptyMap(),
    val profiles: List<ProfileUsage> = emptyList()
) {
    val total: Long get() = totalDown + totalUp
    fun totals() = UsageTotals(totalDown, totalUp)
}

object UsageLogic {
    fun fmtBytes(b: Long): String = when {
        b >= 1_000_000_000L -> String.format("%.2f GB", b / 1e9)
        b >= 1_000_000L -> String.format("%.2f MB", b / 1e6)
        b >= 1000L -> String.format("%.1f KB", b / 1e3)
        else -> "$b B"
    }

    fun fmtDuration(totalSec: Long): String {
        val s = totalSec.coerceAtLeast(0)
        val d = s / 86400; val h = (s % 86400) / 3600
        val m = (s % 3600) / 60; val sec = s % 60
        return when {
            d > 0 -> "${d}h ${h}j ${m}m"
            h > 0 -> "${h}j ${m}m"
            m > 0 -> "${m}m ${sec}d"
            else -> "${sec}d"
        }
    }

    /** Indeks hari lokal: epoch digeser offset zona waktu lalu dibagi hari. */
    fun dayIndex(epochMs: Long, offsetMs: Long): Long =
        Math.floorDiv(epochMs + offsetMs, 86_400_000L)

    /** Delta counter yang aman saat counter sesi di-reset internal. */
    fun delta(current: Long, lastAccounted: Long): Long =
        if (current >= lastAccounted) current - lastAccounted else current.coerceAtLeast(0)

    /** Jumlah n hari terakhir termasuk hari ini (indeks today). */
    fun aggregateDays(days: Map<Long, UsageTotals>, today: Long, n: Int): UsageTotals {
        var acc = UsageTotals()
        for (i in 0 until n.coerceAtLeast(1)) acc += days[today - i] ?: UsageTotals()
        return acc
    }

    /** Daftar (indeks hari, total) n hari terakhir, urut lama -> baru. */
    fun lastDays(days: Map<Long, UsageTotals>, today: Long, n: Int): List<Pair<Long, UsageTotals>> =
        (n - 1 downTo 0).map { off -> (today - off) to (days[today - off] ?: UsageTotals()) }

    fun avgBps(bytes: Long, durationSec: Long): Long =
        if (durationSec <= 0) 0 else bytes / durationSec

    fun sortedProfiles(profiles: List<ProfileUsage>): List<ProfileUsage> =
        profiles.sortedWith(compareByDescending<ProfileUsage> { it.total }
            .thenByDescending { it.down }.thenBy { it.name.lowercase() })

    /** Semua sesi = persisten + bagian sesi berjalan yang belum ter-flush. */
    fun allWithLive(persisted: UsageTotals, session: UsageTotals, flushedSession: UsageTotals): UsageTotals =
        persisted + UsageTotals(
            (session.down - flushedSession.down).coerceAtLeast(0),
            (session.up - flushedSession.up).coerceAtLeast(0))
}
