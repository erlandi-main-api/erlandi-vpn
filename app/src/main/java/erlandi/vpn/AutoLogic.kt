package erlandi.vpn

/**
 * Logika murni handler otomatis v3.4 (diuji di JVM):
 * - pilih ping terbaik (latensi terendah) dari hasil uji / profil hidup
 * - keputusan auto-pindah saat IP lambat: ambang ms, harus lambat/gagal
 *   beberapa kali berturut (anti-flapping), cooldown, hormati stop manual
 * - rencana hapus IP mati batch
 * - hitung Mbps speed test dari byte dan waktu
 */
object AutoLogic {

    /** Hasil hidup berlatensi terendah; null bila tidak ada yang hidup. */
    fun bestPing(results: List<TestResult>): TestResult? =
        results.filter { it.alive && it.latencyMs >= 0 }
            .minWithOrNull(compareBy<TestResult> { it.latencyMs }.thenBy { it.name.lowercase() })
            ?: results.firstOrNull { it.alive }

    /** Profil hidup berlatensi terendah dari data tersimpan. */
    fun bestPingProfile(profiles: List<Profile>, excludeId: String = ""): Profile? =
        profiles.filter { it.id != excludeId && it.lastStatus == 1 && it.host.isNotBlank() }
            .minWithOrNull(compareBy<Profile> {
                if (it.lastLatencyMs < 0) Long.MAX_VALUE else it.lastLatencyMs
            }.thenBy { it.name.lowercase() })

    data class DeleteDeadPlan(
        val removeIds: List<String>,
        val keepIds: List<String>,
        val newActiveId: String
    )

    /**
     * Rencana hapus IP mati batch: hanya lastStatus==0 yang dibuang,
     * hidup (1) dan belum diuji (-1) aman. Bila profil aktif ikut
     * terhapus, aktif dialihkan ke profil tersisa pertama (hidup
     * tercepat lebih dulu). Bila semua mati, daftar tidak dikosongkan
     * total oleh pemanggil (plan keep kosong -> pemanggil buat profil
     * utama baru).
     */
    fun planDeleteDead(profiles: List<Profile>, activeId: String): DeleteDeadPlan {
        val remove = profiles.filter { it.lastStatus == 0 }
        val keep = profiles.filter { it.lastStatus != 0 }
        val newActive = when {
            keep.any { it.id == activeId } -> activeId
            keep.isEmpty() -> ""
            else -> (bestPingProfile(keep) ?: keep.first()).id
        }
        return DeleteDeadPlan(remove.map { it.id }, keep.map { it.id }, newActive)
    }

    data class SwitchDecision(val shouldSwitch: Boolean, val reason: String)

    /**
     * Keputusan auto-pindah ketika IP lambat.
     * @param enabled switch auto-pindah ON
     * @param wantRunning tunnel memang ingin hidup
     * @param manualStop Master mematikan manual (FINAL, tidak boleh hidup lagi)
     * @param consecutiveSlow berapa kali berturut latensi > ambang / gagal
     * @param requiredStreak streak minimum sebelum pindah (anti-flapping)
     * @param nowMs waktu sekarang
     * @param lastSwitchAtMs perpindahan terakhir (cooldown)
     * @param cooldownMs jeda minimum antar perpindahan
     * @param hasCandidate ada profil hidup lain yang bisa dipakai
     */
    fun decideAutoSwitch(
        enabled: Boolean,
        wantRunning: Boolean,
        manualStop: Boolean,
        consecutiveSlow: Int,
        requiredStreak: Int = 3,
        nowMs: Long,
        lastSwitchAtMs: Long,
        cooldownMs: Long = 120_000,
        hasCandidate: Boolean
    ): SwitchDecision = when {
        !enabled -> SwitchDecision(false, "switch auto-pindah OFF")
        manualStop -> SwitchDecision(false, "stop manual final, tidak menghidupkan tunnel")
        !wantRunning -> SwitchDecision(false, "tunnel tidak ingin hidup")
        consecutiveSlow < requiredStreak ->
            SwitchDecision(false, "baru $consecutiveSlow/${requiredStreak} kali lambat berturut")
        nowMs - lastSwitchAtMs < cooldownMs ->
            SwitchDecision(false, "cooldown anti bolak-balik masih berjalan")
        !hasCandidate -> SwitchDecision(false, "tidak ada profil hidup lain")
        else -> SwitchDecision(true, "IP lambat $consecutiveSlow kali berturut, pindah ke ping terbaik")
    }

    /** Satu sampel latensi: -1 = gagal. Lambat bila gagal atau > ambang. */
    fun isSlowSample(latencyMs: Long, thresholdMs: Long): Boolean =
        latencyMs < 0 || latencyMs > thresholdMs

    /** Streak baru setelah satu sampel. */
    fun nextStreak(currentStreak: Int, latencyMs: Long, thresholdMs: Long): Int =
        if (isSlowSample(latencyMs, thresholdMs)) currentStreak + 1 else 0

    /** Mbps dari jumlah byte dan durasi. 0 bila durasi tidak valid. */
    fun mbps(bytes: Long, durationMs: Long): Double {
        if (bytes <= 0 || durationMs <= 0) return 0.0
        return (bytes * 8.0) / (durationMs / 1000.0) / 1_000_000.0
    }

    fun mbpsLabel(mbps: Double): String = when {
        mbps <= 0.0 -> "— Mbps"
        mbps < 10.0 -> String.format("%.2f Mbps", mbps)
        mbps < 100.0 -> String.format("%.1f Mbps", mbps)
        else -> String.format("%.0f Mbps", mbps)
    }
}
