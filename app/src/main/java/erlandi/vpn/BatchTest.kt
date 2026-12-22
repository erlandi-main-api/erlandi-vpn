package erlandi.vpn

import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Hasil uji satu profil SOCKS5. Murni Kotlin, tanpa dependensi Android. */
data class TestResult(
    val profileId: String,
    val name: String,
    val host: String,
    val port: Int,
    val alive: Boolean,
    val latencyMs: Long = -1,
    val exitIp: String = "",
    val error: String = "",
    val regionCountry: String = "",
    val regionCountryCode: String = "",
    val regionCity: String = "",
    val regionIsp: String = "",
    // -1 belum/tidak diketahui, 0 UDP tidak didukung, 1 UDP didukung.
    val udpSupported: Int = -1
) {
    fun geo(): GeoInfo = GeoInfo(regionCountry, regionCountryCode, regionCity, regionIsp)
}

/** Logika murni uji batch: sortir, progress, ringkasan. Diuji di JVM. */
object BatchTestLogic {

    /** Hidup terurut latensi tercepat dulu, lalu mati terurut nama. */
    fun sortResults(results: List<TestResult>): List<TestResult> =
        results.sortedWith(
            compareByDescending<TestResult> { it.alive }
                .thenBy { if (it.latencyMs < 0) Long.MAX_VALUE else it.latencyMs }
                .thenBy { it.name.lowercase() }
        )

    /** Persen progress 0..100, aman untuk total 0 dan done > total. */
    fun progressPercent(done: Int, total: Int): Int {
        if (total <= 0) return 100
        return (done.coerceIn(0, total) * 100) / total
    }

    fun progressFraction(done: Int, total: Int): Float {
        if (total <= 0) return 1f
        return done.coerceIn(0, total).toFloat() / total.toFloat()
    }

    /** Profil hidup tercepat, null bila semua mati / belum ada hasil. */
    fun fastest(results: List<TestResult>): TestResult? =
        sortResults(results).firstOrNull { it.alive }

    data class Summary(val total: Int, val alive: Int, val dead: Int, val fastestMs: Long)

    fun summarize(results: List<TestResult>): Summary {
        val alive = results.filter { it.alive }
        return Summary(
            total = results.size,
            alive = alive.size,
            dead = results.size - alive.size,
            fastestMs = alive.map { it.latencyMs }.filter { it >= 0 }.minOrNull() ?: -1
        )
    }

    /** Negara region unik dari daftar profil, terurut, untuk filter region. */
    fun regionCountries(countries: List<String>): List<String> =
        countries.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }

    fun udpLabel(udpSupported: Int): String = when (udpSupported) {
        1 -> "UDP \u2713"
        0 -> "UDP \u2715"
        else -> "UDP ?"
    }

    data class ParallelStats(val maxConcurrent: Int, val completed: Int)

    /**
     * Jalankan task untuk semua item BENAR-BENAR paralel di fixed pool
     * sebesar concurrency. Tidak ada antrean serial: semua item langsung
     * disubmit, pool menjalankan concurrency task sekaligus.
     * onResult dipanggil dari thread worker begitu satu task selesai
     * (hasil masuk bertahap). Mengembalikan statistik konkurensi teramati.
     */
    fun <T, R> runParallel(
        items: List<T>,
        concurrency: Int,
        executor: ExecutorService? = null,
        task: (T) -> R,
        onResult: (R) -> Unit
    ): ParallelStats {
        if (items.isEmpty()) return ParallelStats(0, 0)
        val poolSize = concurrency.coerceIn(1, items.size)
        val pool = executor ?: Executors.newFixedThreadPool(poolSize)
        val running = AtomicInteger(0)
        val maxSeen = AtomicInteger(0)
        val completed = AtomicInteger(0)
        try {
            val futures = items.map { item ->
                pool.submit(Callable {
                    val now = running.incrementAndGet()
                    maxSeen.updateAndGet { prev -> maxOf(prev, now) }
                    try {
                        val r = task(item)
                        onResult(r)
                        completed.incrementAndGet()
                    } finally {
                        running.decrementAndGet()
                    }
                })
            }
            for (f in futures) {
                try { f.get() } catch (_: Exception) { /* task dibatalkan/gagal: lanjut */ }
            }
        } finally {
            if (executor == null) pool.shutdown()
        }
        return ParallelStats(maxSeen.get(), completed.get())
    }


    /** Label latensi ringkas untuk chip UI. */
    fun latencyLabel(latencyMs: Long): String = when {
        latencyMs < 0 -> "— ms"
        latencyMs < 1000 -> "$latencyMs ms"
        else -> String.format("%.1f dtk", latencyMs / 1000.0)
    }
}
