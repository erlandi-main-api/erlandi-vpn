package erlandi.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import hev.htproxy.TProxyService
import java.io.File
import java.io.InputStream
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * v5.0: mesin tunnel diganti tun2socks matang hev-socks5-tunnel 2.21.0
 * (MIT, heiher) sebagai native library. VpnService hanya membuat tun dan
 * menyerahkan fd + file konfigurasi YAML ke mesin; TCP/UDP/DNS semua app
 * diteruskan mesin (lwIP) ke SOCKS5. Stack TCP/UDP buatan tangan lama
 * dibuang sebagai jalur utama karena browser dan banyak app tidak jalan.
 */
class SocksVpnService : VpnService() {
    companion object {
        const val ACTION_START = "erlandi.vpn.START"
        const val ACTION_STOP = "erlandi.vpn.STOP"
        @Volatile var state: String = "Stopped"
        @Volatile var runningFlag: Boolean = false
        @Volatile var startedAt: Long = 0
        val bytesUp = AtomicLong(0)
        val bytesDown = AtomicLong(0)
        val sessionDown = AtomicLong(0)
        val sessionUp = AtomicLong(0)
        val flushedSessionDown = AtomicLong(0)
        val flushedSessionUp = AtomicLong(0)
        @Volatile var sessionStartedAt: Long = 0
        @Volatile var peakSessionDownBps: Long = 0
        @Volatile var peakSessionUpBps: Long = 0
        fun liveSessionTotals(): UsageTotals {
            val inst = instance
            if (inst == null) return UsageTotals(sessionDown.get(), sessionUp.get())
            synchronized(inst.usageLock) {
                return UsageTotals(
                    sessionDown.get() + UsageLogic.delta(bytesDown.get(), inst.lastAcctDown),
                    sessionUp.get() + UsageLogic.delta(bytesUp.get(), inst.lastAcctUp))
            }
        }
        fun onUsageReset() {
            sessionDown.set(0); sessionUp.set(0)
            flushedSessionDown.set(0); flushedSessionUp.set(0)
            peakSessionDownBps = 0; peakSessionUpBps = 0
            sessionStartedAt = System.currentTimeMillis()
            instance?.resetUsageBaseline()
        }
        @Volatile var connCount: Int = 0
        @Volatile var generation: Int = 0
        @Volatile var manualStopFlag: Boolean = false
        private val logs = LogLogic.RingBuffer(LogLogic.MAX_LOG_LINES)
        fun log(msg: String) { logs.add(msg) }
        fun logSnapshot(): String = logs.text()
        fun logCount(): Int = logs.size()
        fun clearLogs() { logs.clear() }
        @Volatile var instance: SocksVpnService? = null
        val protectCalls = AtomicLong(0)
        val protectOk = AtomicLong(0)
        fun protectSocket(s: Socket): Boolean {
            protectCalls.incrementAndGet()
            val ok = try { instance?.protect(s) ?: false } catch (_: Exception) { false }
            if (ok) protectOk.incrementAndGet()
            return ok
        }
        fun protectDatagram(s: DatagramSocket): Boolean {
            protectCalls.incrementAndGet()
            val ok = try { instance?.protect(s) ?: false } catch (_: Exception) { false }
            if (ok) protectOk.incrementAndGet()
            return ok
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    private data class Config(val host: String, val resolvedHost: String, val port: Int,
        val user: String, val pass: String,
        val killSwitch: Boolean = true, val autoReconnect: Boolean = true,
        val bypassLan: Boolean = false, val udpEnabled: Boolean = true)

    private val running = AtomicBoolean(false)
    private var tun: ParcelFileDescriptor? = null
    private var config: Config? = null
    private var scheduler: ScheduledExecutorService? = null
    @Volatile private var engineRunning = false
    @Volatile private var selfDisallowed = false
    @Volatile private var engineStartedAt = 0L
    @Volatile private var lastStatsLogAt = 0L
    @Volatile private var zeroStatsWarned = false
    @Volatile private var statsBaseUp = 0L
    @Volatile private var statsBaseDown = 0L
    private val usageLock = Any()
    private var lastAcctDown = 0L
    private var lastAcctUp = 0L
    private var lastFlushAt = 0L
    private var lastUptimeAcctAt = 0L
    @Volatile private var usageProfileId = ""
    @Volatile private var usageProfileName = ""
    fun resetUsageBaseline() {
        synchronized(usageLock) {
            lastAcctDown = bytesDown.get(); lastAcctUp = bytesUp.get()
            lastFlushAt = System.currentTimeMillis()
            lastUptimeAcctAt = System.currentTimeMillis()
        }
    }
    private fun resolveUsageProfile(host: String, port: Int) {
        try {
            val p = Store.profiles(this).firstOrNull { it.host == host && it.port == port }
                ?: Store.activeProfile(this)
            usageProfileId = p?.id ?: "$host:$port"
            usageProfileName = p?.name?.ifBlank { "$host:$port" } ?: "$host:$port"
        } catch (_: Exception) {
            usageProfileId = "$host:$port"; usageProfileName = "$host:$port"
        }
    }
    private fun beginUsageSession(host: String, port: Int) {
        synchronized(usageLock) {
            sessionDown.set(0); sessionUp.set(0)
            flushedSessionDown.set(0); flushedSessionUp.set(0)
            peakSessionDownBps = 0; peakSessionUpBps = 0
            sessionStartedAt = System.currentTimeMillis()
            lastAcctDown = bytesDown.get(); lastAcctUp = bytesUp.get()
            lastFlushAt = System.currentTimeMillis()
            lastUptimeAcctAt = System.currentTimeMillis()
        }
        resolveUsageProfile(host, port)
        try { Store.beginUsageSession(this) } catch (_: Exception) {}
    }
    private fun flushUsage(force: Boolean = false) {
        synchronized(usageLock) {
            val now = System.currentTimeMillis()
            if (!force && now - lastFlushAt < 5000) return
            val dDown = UsageLogic.delta(bytesDown.get(), lastAcctDown)
            val dUp = UsageLogic.delta(bytesUp.get(), lastAcctUp)
            val dtSec = ((now - lastFlushAt) / 1000).coerceAtLeast(0)
            if (dtSec >= 1) {
                peakSessionDownBps = maxOf(peakSessionDownBps, dDown / dtSec)
                peakSessionUpBps = maxOf(peakSessionUpBps, dUp / dtSec)
            }
            sessionDown.addAndGet(dDown); sessionUp.addAndGet(dUp)
            val uptimeDelta = if (running.get() && lastUptimeAcctAt > 0)
                ((now - lastUptimeAcctAt) / 1000).coerceAtLeast(0) else 0L
            lastAcctDown = bytesDown.get(); lastAcctUp = bytesUp.get()
            lastFlushAt = now; lastUptimeAcctAt = now
            flushedSessionDown.set(sessionDown.get())
            flushedSessionUp.set(sessionUp.get())
            try {
                Store.addUsage(this, dDown, dUp, uptimeDelta,
                    usageProfileId, usageProfileName,
                    peakSessionDownBps, peakSessionUpBps, now)
            } catch (_: Exception) {}
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val s = Store.markManualStop(this)
                generation = s.generation; manualStopFlag = true
                reconnecting = false
                log("Stop manual: final, auto-reconnect dibatalkan (gen=${s.generation})")
                Thread({ stopTunnel(); stopSelf() }, "vpn-stop").start()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val s = Store.markManualStart(this)
                generation = s.generation; manualStopFlag = false
                val prof = Store.activeProfile(this)
                val host = intent.getStringExtra("host") ?: prof?.host ?: ""
                val port = intent.getIntExtra("port", prof?.port ?: 1080)
                val user = intent.getStringExtra("user") ?: prof?.user ?: ""
                val pass = intent.getStringExtra("pass") ?: prof?.pass ?: ""
                val gen = s.generation
                val cur = config
                if (!running.get()) beginUsageSession(host, port)
                if (running.get() && cur != null && cur.host == host && cur.port == port) {
                    log("Start diabaikan: tunnel sudah jalan di ${dispHost(host)}:$port")
                } else {
                    startForegroundWithNotification()
                    Thread({
                        if (running.get()) {
                            log("Pindah profil tunnel: ${dispHost(cur?.host ?: "")}:${cur?.port} -> ${dispHost(host)}:$port")
                            flushUsage(force = true)
                            resolveUsageProfile(host, port)
                            stopTunnel()
                        }
                        startTunnel(host, port, user, pass, gen)
                    }, "vpn-start").start()
                }
                return START_STICKY
            }
            else -> {
                val s = Store.tunnelState(this)
                generation = s.generation; manualStopFlag = s.manualStop
                if (!TunnelStateLogic.shouldRestartSticky(s)) {
                    log("Restart sistem diabaikan: stop manual / tidak ingin hidup")
                    Thread({ stopTunnel(); stopSelf() }, "vpn-stop").start()
                    return START_NOT_STICKY
                }
                if (!running.get()) {
                    val prof = Store.activeProfile(this)
                    if (prof != null && prof.host.isNotBlank()) {
                        beginUsageSession(prof.host, prof.port)
                        startForegroundWithNotification()
                        val gen = s.generation
                        Thread({ startTunnel(prof.host, prof.port, prof.user, prof.pass, gen) },
                            "vpn-sticky-restart").start()
                    }
                }
                return START_STICKY
            }
        }
    }

    private fun dispHost(host: String): String =
        if (Store.censorIp(this)) LogLogic.censorText(host, true) else host

    private fun canRun(gen: Int): Boolean =
        TunnelStateLogic.canReconnect(Store.tunnelState(this), gen) && !manualStopFlag

    override fun onRevoke() {
        log("VPN revoked by system: stop final, tidak auto-hidup")
        val s = Store.markManualStop(this)
        generation = s.generation; manualStopFlag = true; reconnecting = false
        Thread({ stopTunnel() }, "vpn-revoke").start()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        stopTunnel()
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        val channelId = "socks5_tunnel"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Erlandi VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = Notification.Builder(this, channelId)
            .setContentTitle("Erlandi VPN")
            .setContentText("Semua app diteruskan lewat SOCKS5 (mesin tun2socks)")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
    }

    private fun startTunnel(host: String, port: Int, user: String, pass: String, gen: Int = generation) {
        if (!canRun(gen)) { log("Start dibatalkan: stop manual / generasi basi (gen=$gen)"); return }
        try {
            state = "Starting"
            // Resolve proxy host BEFORE VPN is up so DNS cannot loop into tunnel.
            val resolved = InetAddress.getByName(host).hostAddress ?: host
            Store.ensureSimpleRouting(this)
            config = Config(host, resolved, port, user, pass,
                killSwitch = Store.getBool(this, "killSwitch", true),
                autoReconnect = Store.getBool(this, "autoReconnect", true),
                bypassLan = Store.getBool(this, "bypassLan", false),
                udpEnabled = Store.getBool(this, "udpEnabled", true))
            val cfg = config!!
            log("[Mesin] ${HevConfig.ENGINE_NAME} ${HevConfig.ENGINE_VERSION} start SOCKS5 " +
                "${dispHost(host)}:$port auth=${user.isNotEmpty()} udp=${cfg.udpEnabled}")

            val decision = Store.normalizePerApp(this)
            val plan = RoutingLogic.plan(cfg.bypassLan, decision.effectiveMode,
                Store.getBool(this, "rulesEnabled", false), true,
                selectedAppCount = decision.allowedApps.size + decision.disallowedApps.size)
            val builder = Builder()
                .setSession("Erlandi VPN")
                .setMtu(HevConfig.MTU)
                .addAddress(HevConfig.TUN_IPV4, 32)
                .addDnsServer(HevConfig.MAPDNS_ADDRESS)
                .setBlocking(false)
            for ((addr, prefix) in plan.ipv4Routes) builder.addRoute(addr, prefix)
            // Builder: allowed XOR disallowed, tidak pernah dicampur.
            // Global (termasuk mode lama kosong yang dimigrasi): self WAJIB
            // disallowed; bila gagal tunnel TIDAK dinyatakan hidup.
            var allowedOk = 0; var disallowedOk = 0
            selfDisallowed = false
            for (pkg in decision.allowedApps) {
                try { builder.addAllowedApplication(pkg); allowedOk++ }
                catch (e: Exception) { log("[Mesin] addAllowedApplication($pkg) gagal: ${e.message}") }
            }
            for (pkg in decision.disallowedApps) {
                try {
                    builder.addDisallowedApplication(pkg); disallowedOk++
                    if (pkg == packageName) selfDisallowed = true
                } catch (e: Exception) {
                    if (pkg == packageName) selfDisallowed = false
                    log("[Mesin] addDisallowedApplication($pkg) GAGAL: ${e.message}")
                }
            }
            log("[Mesin] per-app modeTersimpan=${decision.storedMode} modeEfektif=${decision.effectiveMode} " +
                "allowed=$allowedOk/${decision.allowedApps.size} " +
                "disallowed=$disallowedOk/${decision.disallowedApps.size} " +
                "selfDisallowed=$selfDisallowed")
            if (decision.selfMustBeDisallowed && !selfDisallowed) {
                state = "Error: anti-loop gagal (addDisallowedApplication self)"
                throw IllegalStateException(
                    "addDisallowedApplication(self) gagal pada mode ${decision.effectiveMode}; " +
                    "tunnel tidak dihidupkan agar socket mesin tidak loop")
            }
            if (decision.effectiveMode == "proxy" && allowedOk == 0) {
                state = "Error: tidak ada aplikasi terpilih yang valid"
                throw IllegalStateException("mode proxy tanpa aplikasi allowed yang valid")
            }
            // Dual-stack: IPv6 masuk tun dan diteruskan mesin ke SOCKS5.
            try {
                builder.addAddress(HevConfig.TUN_IPV6, 128)
                builder.addRoute(InetAddress.getByName("::"), 0)
            } catch (e: Exception) { log("IPv6 route unavailable: ${e.message}") }

            val fd = builder.establish()
                ?: throw IllegalStateException("VpnService.establish() returned null (consent missing?)")
            if (!canRun(gen)) {
                try { fd.close() } catch (_: Exception) {}
                log("Start dibatalkan setelah establish: stop manual (gen=$gen)")
                return
            }
            tun = fd

            val confFile = File(filesDir, "hev-socks5-tunnel.yml")
            val logFile = File(filesDir, "hev-socks5-tunnel.log")
            try { if (logFile.length() > 256 * 1024) logFile.writeText("") } catch (_: Exception) {}
            val confText = HevConfig.build(resolved, port, user, pass, cfg.udpEnabled, logFile.absolutePath)
            confFile.writeText(confText)
            log("[Mesin] config: " + HevConfig.censoredForLog(confText, Store.censorIp(this)))
            log("[Mesin] anti-loop upstream: addDisallowedApplication(self)=$selfDisallowed " +
                "(native hev tidak punya callback protect; socket mesin keluar VPN karena app sendiri " +
                "di-disallow, persis sockstun), protect() probe terpanggil=${protectCalls.get()} ok=${protectOk.get()}, " +
                "authDikirim=${HevConfig.shouldSendAuth(user, pass)}, fdBlocking=false")

            val base = HevConfig.statsUpDown(
                try { TProxyService.TProxyGetStats() } catch (_: Throwable) { null })
            statsBaseUp = base.first; statsBaseDown = base.second

            val started = try {
                TProxyService.TProxyStartService(confFile.absolutePath, fd.fd)
            } catch (t: Throwable) {
                log("[Mesin] native start error: ${t.javaClass.simpleName}: ${t.message}")
                false
            }
            if (!started) throw IllegalStateException("mesin tun2socks gagal start")
            // Mesin jalan di thread native; pastikan benar-benar hidup.
            var alive = false
            for (i in 0 until 20) {
                if (try { TProxyService.TProxyIsRunning() } catch (_: Throwable) { false }) { alive = true; break }
                Thread.sleep(100)
            }
            if (!alive) throw IllegalStateException("mesin tun2socks tidak hidup setelah start")
            engineRunning = true; engineStartedAt = System.currentTimeMillis(); zeroStatsWarned = false; lastStatsLogAt = 0L

            flushUsage(force = true)
            running.set(true); runningFlag = true; startedAt = System.currentTimeMillis()
            bytesUp.set(0); bytesDown.set(0); connCount = 0
            synchronized(usageLock) {
                lastAcctDown = 0; lastAcctUp = 0
                lastFlushAt = System.currentTimeMillis()
                lastUptimeAcctAt = System.currentTimeMillis()
            }
            state = "Running ($host:$port)"
            log("[Mesin] tun2socks hidup. Semua app=${decision.allApps}, modeEfektif=${decision.effectiveMode}, " +
                "allowed=${decision.allowedApps.size}, disallowed=${decision.disallowedApps.size}, " +
                "selfDisallowed=$selfDisallowed, rute " +
                plan.ipv4Routes.joinToString(",") { it.first + "/" + it.second } +
                " + IPv6 ::/0, DNS ${HevConfig.MAPDNS_ADDRESS} (mapdns), MTU ${HevConfig.MTU}. " +
                "TCP/UDP/DNS diteruskan mesin ke SOCKS5.")
            scheduler?.shutdownNow()
            scheduler = Executors.newSingleThreadScheduledExecutor().also {
                it.scheduleWithFixedDelay({ tick() }, 700, 700, TimeUnit.MILLISECONDS)
            }
        } catch (e: Exception) {
            log("[Mesin] Start failed: ${e.javaClass.simpleName}: ${e.message}")
            readNativeLogTail()
            stopEngineQuietly()
            if (Store.getBool(this, "killSwitch", true) && canRun(gen)) {
                // Kill switch: tun tetap terpasang tanpa mesin, trafik tertahan
                // (tidak bocor keluar) sambil auto-reconnect mencoba lagi.
                try {
                    if (tun == null) {
                        val b = Builder().setSession("SOCKS5 KillSwitch").setMtu(1500)
                            .addAddress(HevConfig.TUN_IPV4, 32).addRoute("0.0.0.0", 0)
                            .addDnsServer(HevConfig.MAPDNS_ADDRESS).setBlocking(false)
                        try { b.addDisallowedApplication(packageName); selfDisallowed = true }
                        catch (e: Exception) { selfDisallowed = false; log("[Mesin] killswitch addDisallowedApplication(self) GAGAL: ${e.message}") }
                        tun = b.establish()
                    }
                    if (tun != null) {
                        running.set(true); runningFlag = true
                        state = "Kill switch aktif (proxy gagal: ${e.message})"
                        scheduler?.shutdownNow()
                        scheduler = Executors.newSingleThreadScheduledExecutor().also {
                            it.scheduleWithFixedDelay({ tick() }, 700, 700, TimeUnit.MILLISECONDS)
                        }
                        if (Store.getBool(this, "autoReconnect", true))
                            scheduleReconnect(host, port, user, pass, gen)
                        return
                    }
                } catch (_: Exception) {}
            }
            state = "Error: ${e.message}"
            stopTunnel()
            if (canRun(gen)) stopSelf()
        }
    }

    private fun readNativeLogTail() {
        try {
            val f = File(filesDir, "hev-socks5-tunnel.log")
            if (!f.exists()) return
            val lines = f.readLines().takeLast(5)
            for (l in lines) if (l.isNotBlank())
                log("[Mesin] " + if (Store.censorIp(this)) LogLogic.censorText(l, true) else l)
        } catch (_: Exception) {}
    }

    private fun stopEngineQuietly() {
        if (!engineRunning) return
        engineRunning = false
        try {
            val ok = TProxyService.TProxyStopService()
            log("[Mesin] tun2socks stop ok=$ok")
        } catch (t: Throwable) {
            log("[Mesin] native stop error: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    @Volatile private var reconnecting = false
    private fun scheduleReconnect(host: String, port: Int, user: String, pass: String, gen: Int = generation) {
        if (!canRun(gen)) return
        if (reconnecting) return; reconnecting = true
        Thread({
            var delay = 3000L
            while (running.get() && canRun(gen)) {
                var slept = 0L
                while (slept < delay && running.get() && canRun(gen)) {
                    Thread.sleep(minOf(250L, delay - slept)); slept += 250L
                }
                if (!running.get() || !canRun(gen)) break
                try {
                    val resolved = InetAddress.getByName(host).hostAddress ?: host
                    probeSocks5(resolved, port, user, pass)
                    if (!canRun(gen)) {
                        log("Auto-reconnect dibatalkan: stop manual saat probe (gen=$gen)")
                        break
                    }
                    log("Auto-reconnect: proxy hidup lagi, tunnel dipulihkan")
                    reconnecting = false
                    stopTunnel()
                    if (canRun(gen)) startTunnel(host, port, user, pass, gen)
                    return@Thread
                } catch (e: Exception) {
                    if (!canRun(gen)) break
                    log("Auto-reconnect gagal (${e.message}), coba lagi ${delay/1000}s")
                    delay = minOf(delay * 2, 30000)
                }
            }
            reconnecting = false
        }, "vpn-reconnect").start()
    }

    private var lastHealth = 0L
    @Volatile private var lastHealthTx = -1L
    @Volatile private var lastHealthRx = -1L
    @Volatile private var slowStreak = 0
    @Volatile private var lastAutoSwitchAt = 0L
    private val autoSwitching = AtomicBoolean(false)

    private fun tick() {
        try {
            if (engineRunning) {
                val (up, down) = HevConfig.statsUpDown(
                    try { TProxyService.TProxyGetStats() } catch (_: Throwable) { null })
                bytesUp.set((up - statsBaseUp).coerceAtLeast(0))
                bytesDown.set((down - statsBaseDown).coerceAtLeast(0))
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastStatsLogAt >= 10000) {
                    lastStatsLogAt = nowMs
                    log("[Mesin] stats tx=${bytesUp.get()}B rx=${bytesDown.get()}B " +
                        "protect=${protectOk.get()}/${protectCalls.get()} selfDisallowed=$selfDisallowed")
                    if (bytesUp.get() == 0L && bytesDown.get() == 0L && !zeroStatsWarned &&
                        nowMs - engineStartedAt > 10000) {
                        zeroStatsWarned = true
                        log("[Mesin] PERINGATAN stats nol 10dtk: trafik app belum masuk mesin " +
                            "(cek izin VPN/per-app mode)")
                        readNativeLogTail()
                    }
                }
                if (!try { TProxyService.TProxyIsRunning() } catch (_: Throwable) { false }) {
                    engineRunning = false
                    log("[Mesin] tun2socks berhenti sendiri")
                    readNativeLogTail()
                    val cfg = config
                    if (cfg != null && running.get() && canRun(generation)) {
                        state = "Kill switch aktif (mesin berhenti)"
                        if (cfg.autoReconnect) scheduleReconnect(cfg.host, cfg.port, cfg.user, cfg.pass, generation)
                    }
                }
            }
            healthTick()
            flushUsage()
        } catch (_: Exception) {}
    }

    private fun healthTick() {
        updateNotification()
        val cfg = config ?: return
        if (!engineRunning) return
        val autoSwitchOn = Store.getBool(this, "autoSwitchSlow", false)
        if ((!cfg.autoReconnect && !autoSwitchOn) || reconnecting) return
        val now = System.currentTimeMillis()
        if (now - lastHealth < 15000) return
        lastHealth = now
        val gen = generation
        Thread({
            val t0 = System.currentTimeMillis()
            var latency = -1L
            var failure: Exception? = null
            try {
                val resolved = InetAddress.getByName(cfg.host).hostAddress ?: cfg.host
                probeSocks5(resolved, cfg.port, cfg.user, cfg.pass)
                latency = System.currentTimeMillis() - t0
            } catch (e: Exception) { failure = e }
            if (!running.get() || !canRun(gen)) return@Thread
            if (failure != null) {
                val txNow = bytesUp.get(); val rxNow = bytesDown.get()
                val statsMoved = lastHealthTx >= 0 &&
                    (txNow > lastHealthTx || rxNow > lastHealthRx)
                lastHealthTx = txNow; lastHealthRx = rxNow
                log("Health check gagal: ${failure.message} " +
                    "(stats tx=${txNow}B rx=${rxNow}B bergerak=$statsMoved " +
                    "protect=${protectOk.get()}/${protectCalls.get()})")
                if (RoutingLogic.healthShouldReconnect(true, statsMoved) &&
                    cfg.killSwitch && cfg.autoReconnect) {
                    state = "Kill switch aktif (proxy putus)"
                    scheduleReconnect(cfg.host, cfg.port, cfg.user, cfg.pass, gen)
                }
            }
            if (failure == null) { lastHealthTx = bytesUp.get(); lastHealthRx = bytesDown.get() }
            if (autoSwitchOn) evaluateAutoSwitch(cfg, latency, gen)
        }, "vpn-health").start()
    }

    private fun evaluateAutoSwitch(cfg: Config, latencyMs: Long, gen: Int) {
        val threshold = Store.getInt(this, "slowThresholdMs", 350).toLong().coerceIn(100, 5000)
        slowStreak = AutoLogic.nextStreak(slowStreak, latencyMs, threshold)
        if (slowStreak > 0)
            log("[AutoPindah] sampel lambat $slowStreak/3: " +
                (if (latencyMs < 0) "gagal" else "$latencyMs ms") + " (ambang $threshold ms)")
        val stateNow = Store.tunnelState(this)
        val candidates = Store.profiles(this).filter {
            it.lastStatus == 1 && it.host.isNotBlank() &&
                !(it.host == cfg.host && it.port == cfg.port)
        }
        val decision = AutoLogic.decideAutoSwitch(
            enabled = true,
            wantRunning = stateNow.wantRunning,
            manualStop = stateNow.manualStop || manualStopFlag,
            consecutiveSlow = slowStreak,
            requiredStreak = 3,
            nowMs = System.currentTimeMillis(),
            lastSwitchAtMs = lastAutoSwitchAt,
            cooldownMs = 120_000,
            hasCandidate = candidates.isNotEmpty())
        if (!decision.shouldSwitch) return
        if (!autoSwitching.compareAndSet(false, true)) return
        try {
            log("[AutoPindah] ${decision.reason}; menguji ${candidates.size} kandidat hidup…")
            val ranked = candidates.sortedBy {
                if (it.lastLatencyMs < 0) Long.MAX_VALUE else it.lastLatencyMs
            }.take(8)
            var best: Profile? = null; var bestMs = Long.MAX_VALUE
            for (cand in ranked) {
                if (!canRun(gen) || manualStopFlag) {
                    log("[AutoPindah] dibatalkan: stop manual"); return
                }
                val t0 = System.currentTimeMillis()
                try {
                    val resolved = InetAddress.getByName(cand.host).hostAddress ?: cand.host
                    probeSocks5(resolved, cand.port, cand.user, cand.pass)
                    val ms = System.currentTimeMillis() - t0
                    if (ms < bestMs) { bestMs = ms; best = cand }
                } catch (e: Exception) {
                    log("[AutoPindah] kandidat ${cand.name} gagal: ${e.message}")
                }
            }
            val target = best
            if (target == null) {
                log("[AutoPindah] tidak ada kandidat yang hidup, tetap di ${dispHost(cfg.host)}:${cfg.port}")
                slowStreak = 0
                return
            }
            if (!canRun(gen) || manualStopFlag) {
                log("[AutoPindah] dibatalkan sebelum pindah: stop manual"); return
            }
            flushUsage(force = true)
            resolveUsageProfile(target.host, target.port)
            Store.setActiveId(this, target.id)
            lastAutoSwitchAt = System.currentTimeMillis()
            slowStreak = 0
            log("[AutoPindah] pindah ${dispHost(cfg.host)}:${cfg.port} -> ${target.name} " +
                "${dispHost(target.host)}:${target.port} ($bestMs ms)")
            stopTunnel()
            startForegroundWithNotification()
            startTunnel(target.host, target.port, target.user, target.pass, gen)
        } finally {
            autoSwitching.set(false)
        }
    }

    /** Probe SOCKS5: handshake + CONNECT 1.1.1.1:443. Bukan jalur trafik. */
    private fun probeSocks5(resolvedHost: String, port: Int, user: String, pass: String) {
        val socket = Socket()
        // Probe WAJIB di-protect sebelum connect dan tercatat ok/total.
        val protectedOk = protectSocket(socket)
        if (!protectedOk) log("[Mesin] probe protect GAGAL protect=${protectOk.get()}/${protectCalls.get()}")
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(resolvedHost, port), 10_000)
        socket.soTimeout = 10_000
        try {
            val out = socket.getOutputStream(); val input = socket.getInputStream()
            val useAuth = user.isNotEmpty()
            if (useAuth) out.write(byteArrayOf(5, 2, 0, 2)) else out.write(byteArrayOf(5, 1, 0))
            out.flush()
            val greet = readFully(input, 2)
            if (greet[0].toInt() != 5) throw IllegalStateException("SOCKS greeting bad version")
            when (greet[1].toInt() and 0xFF) {
                0 -> Unit
                2 -> {
                    val u = user.toByteArray(Charsets.UTF_8); val p = pass.toByteArray(Charsets.UTF_8)
                    require(u.size in 1..255 && p.size <= 255) { "SOCKS username/password too long" }
                    out.write(1); out.write(u.size); out.write(u); out.write(p.size); out.write(p); out.flush()
                    val auth = readFully(input, 2)
                    if (auth[1].toInt() != 0) throw IllegalStateException("SOCKS auth rejected")
                }
                else -> throw IllegalStateException("SOCKS method not accepted")
            }
            out.write(byteArrayOf(5, 1, 0, 1, 1, 1, 1, 1, (443 ushr 8).toByte(), 443.toByte()))
            out.flush()
            val head = readFully(input, 4)
            val rep = head[1].toInt() and 0xFF
            when (head[3].toInt() and 0xFF) {
                1 -> readFully(input, 4)
                3 -> { val l = readFully(input, 1)[0].toInt() and 0xFF; readFully(input, l) }
                4 -> readFully(input, 16)
                else -> throw IllegalStateException("SOCKS reply atyp buruk")
            }
            readFully(input, 2)
            if (rep != 0) throw IllegalStateException("SOCKS CONNECT ditolak rep=$rep")
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun readFully(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n); var off = 0
        while (off < n) {
            val r = input.read(buf, off, n - off)
            if (r < 0) throw IllegalStateException("SOCKS stream closed")
            off += r
        }
        return buf
    }

    private var lastNotif = 0L
    private fun updateNotification() {
        val now = System.currentTimeMillis()
        if (now - lastNotif < 2000) return
        lastNotif = now
        try {
            val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val stopPi = PendingIntent.getService(this, 1,
                Intent(this, SocksVpnService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(this, "socks5_tunnel")
                .setContentTitle("Erlandi VPN — $state")
                .setContentText("↑ ${fmtBytes(bytesUp.get())}  ↓ ${fmtBytes(bytesDown.get())}")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentIntent(pi).setOngoing(true)
                .addAction(Notification.Action.Builder(null, "Stop", stopPi).build())
                .build()
            getSystemService(NotificationManager::class.java).notify(1, n)
        } catch (_: Exception) {}
    }
    private fun fmtBytes(b: Long): String = when {
        b >= 1_000_000_000 -> String.format("%.2f GB", b / 1e9)
        b >= 1_000_000 -> String.format("%.2f MB", b / 1e6)
        b >= 1000 -> String.format("%.1f KB", b / 1e3)
        else -> "$b B"
    }

    private fun stopTunnel() {
        flushUsage(force = true)
        runningFlag = false
        reconnecting = false
        scheduler?.shutdownNow(); scheduler = null
        val wasRunning = running.getAndSet(false)
        // Mesin dihentikan dulu (join thread native), baru fd tun ditutup.
        stopEngineQuietly()
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        connCount = 0
        state = "Stopped"
        if (wasRunning) log("VPN stopped")
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
    }
}
