package erlandi.vpn

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

data class Profile(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var host: String = "",
    var port: Int = 1080,
    var user: String = "",
    var pass: String = "",
    // Hasil uji batch terakhir: -1 belum diuji, 0 mati, 1 hidup.
    var lastStatus: Int = -1,
    var lastLatencyMs: Long = -1,
    var lastExitIp: String = "",
    var lastTestedAt: Long = 0,
    // Auto-region dari exit IP hasil uji terakhir.
    var regionCountry: String = "",
    var regionCountryCode: String = "",
    var regionCity: String = "",
    var regionIsp: String = "",
    // Dukungan UDP hasil uji: -1 belum/tidak diketahui, 0 tidak, 1 ya.
    var udpSupported: Int = -1,
    // Last update: dibuat/diedit/diuji. Profil lama 0 -> fallback lastTestedAt.
    var createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis()
) {
    fun touch(now: Long = System.currentTimeMillis()) {
        if (createdAt <= 0) createdAt = now
        updatedAt = now
    }
    fun geo(): GeoInfo = GeoInfo(regionCountry, regionCountryCode, regionCity, regionIsp)
    fun setGeo(g: GeoInfo) {
        regionCountry = g.country; regionCountryCode = g.countryCode
        regionCity = g.city; regionIsp = g.isp
    }
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("host", host); put("port", port)
        put("user", user); put("pass", pass)
        put("lastStatus", lastStatus); put("lastLatencyMs", lastLatencyMs)
        put("lastExitIp", lastExitIp); put("lastTestedAt", lastTestedAt)
        put("regionCountry", regionCountry); put("regionCountryCode", regionCountryCode)
        put("regionCity", regionCity); put("regionIsp", regionIsp)
        put("udpSupported", udpSupported)
        put("createdAt", createdAt); put("updatedAt", updatedAt)
    }
    fun toUri(): String {
        val auth = if (user.isNotEmpty())
            URLEncoder.encode(user, "UTF-8") + ":" + URLEncoder.encode(pass, "UTF-8") + "@" else ""
        val frag = if (name.isNotEmpty()) "#" + URLEncoder.encode(name, "UTF-8") else ""
        return "socks5://$auth$host:$port$frag"
    }
    companion object {
        fun fromJson(o: JSONObject) = Profile(
            o.optString("id", UUID.randomUUID().toString()),
            o.optString("name"), o.optString("host"),
            o.optInt("port", 1080), o.optString("user"), o.optString("pass"),
            o.optInt("lastStatus", -1), o.optLong("lastLatencyMs", -1),
            o.optString("lastExitIp"), o.optLong("lastTestedAt", 0),
            o.optString("regionCountry"), o.optString("regionCountryCode"),
            o.optString("regionCity"), o.optString("regionIsp"),
            o.optInt("udpSupported", -1),
            o.optLong("createdAt", 0), o.optLong("updatedAt", 0)
        )
        fun fromUri(uri: String): Profile? {
            val p = BatchImport.parseOne(uri).first ?: return null
            return Profile(
                name = p.name.ifEmpty { p.host + ":" + p.port },
                host = p.host, port = p.port, user = p.user, pass = p.pass
            )
        }
    }
}

object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("socks5full", Context.MODE_PRIVATE)
    // Cache parse profil: ticker/UI tidak parse JSON ratusan profil berulang
    // di main thread (akar freeze lama). Invalidasi setiap saveProfiles.
    @Volatile private var cachedProfiles: List<Profile>? = null
    @Volatile private var cachedGeo: MutableMap<String, GeoInfo>? = null

    fun profiles(c: Context): MutableList<Profile> {
        cachedProfiles?.let { return it.toMutableList() }
        val raw = prefs(c).getString("profiles", null)
        val list = mutableListOf<Profile>()
        if (raw != null) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    // satu profil rusak tidak membuang semua profil
                    val o = arr.optJSONObject(i) ?: continue
                    try { list.add(Profile.fromJson(o)) } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }
        if (list.isEmpty()) {
            // migrate legacy single config
            val old = c.getSharedPreferences("socks5", Context.MODE_PRIVATE)
            val h = old.getString("host", "") ?: ""
            list.add(Profile(name = if (h.isEmpty()) "Profil Utama" else h, host = h,
                port = old.getString("port", "1080")?.toIntOrNull() ?: 1080,
                user = old.getString("user", "") ?: "", pass = old.getString("pass", "") ?: ""))
            saveProfiles(c, list)
        }
        cachedProfiles = list.toList()
        return list
    }
    fun saveProfiles(c: Context, list: List<Profile>) {
        cachedProfiles = list.toList()
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        prefs(c).edit().putString("profiles", arr.toString()).apply()
    }
    fun activeId(c: Context): String = prefs(c).getString("activeId", "") ?: ""
    fun setActiveId(c: Context, id: String) = prefs(c).edit().putString("activeId", id).apply()
    fun activeProfile(c: Context): Profile? {
        val list = profiles(c)
        return list.firstOrNull { it.id == activeId(c) } ?: list.firstOrNull()
    }
    // Stop manual final (anti-loop): persisten, dihormati service/boot/tile.
    fun tunnelState(c: Context): TunnelState = TunnelState(
        wantRunning = getBool(c, "wantRunning", false),
        manualStop = getBool(c, "manualStop", false),
        generation = getInt(c, "tunnelGeneration", 0))
    fun saveTunnelState(c: Context, s: TunnelState) {
        prefs(c).edit().putBoolean("wantRunning", s.wantRunning)
            .putBoolean("manualStop", s.manualStop)
            .putInt("tunnelGeneration", s.generation).commit()
    }
    fun markManualStart(c: Context): TunnelState {
        val s = TunnelStateLogic.onManualStart(tunnelState(c)); saveTunnelState(c, s); return s
    }
    fun markManualStop(c: Context): TunnelState {
        val s = TunnelStateLogic.onManualStop(tunnelState(c)); saveTunnelState(c, s); return s
    }

    // Getter aman v4.6.3: nilai prefs rusak/beda tipe dari versi lama
    // tidak boleh crash saat aplikasi dibuka; kunci rusak dibuang,
    // nilai kembali ke default aman.
    fun getInt(c: Context, k: String, def: Int): Int = try {
        prefs(c).getInt(k, def)
    } catch (_: Exception) {
        try { prefs(c).edit().remove(k).apply() } catch (_: Exception) {}
        def
    }
    fun setInt(c: Context, k: String, v: Int) = prefs(c).edit().putInt(k, v).apply()
    fun getBool(c: Context, k: String, def: Boolean): Boolean = try {
        prefs(c).getBoolean(k, def)
    } catch (_: Exception) {
        try { prefs(c).edit().remove(k).apply() } catch (_: Exception) {}
        def
    }
    fun setBool(c: Context, k: String, v: Boolean) = prefs(c).edit().putBoolean(k, v).apply()
    fun getStr(c: Context, k: String, def: String = ""): String = try {
        prefs(c).getString(k, def) ?: def
    } catch (_: Exception) {
        try { prefs(c).edit().remove(k).apply() } catch (_: Exception) {}
        def
    }
    fun setStr(c: Context, k: String, v: String) = prefs(c).edit().putString(k, v).apply()
    fun getSet(c: Context, k: String): MutableSet<String> = try {
        (prefs(c).getStringSet(k, emptySet()) ?: emptySet()).toMutableSet()
    } catch (_: Exception) {
        try { prefs(c).edit().remove(k).apply() } catch (_: Exception) {}
        mutableSetOf()
    }

    // Jejak crash terakhir (v4.6.3): disimpan penangkap crash,
    // ditampilkan di tab Log agar Master bisa mengirim buktinya.
    fun saveCrashReport(c: Context, report: String) {
        try { prefs(c).edit().putString("lastCrash", report.take(4000)).commit() }
        catch (_: Exception) {}
    }
    fun crashReport(c: Context): String = getStr(c, "lastCrash")
    fun clearCrashReport(c: Context) {
        try { prefs(c).edit().remove("lastCrash").apply() } catch (_: Exception) {}
    }
    fun setSet(c: Context, k: String, v: Set<String>) = prefs(c).edit().putStringSet(k, v).apply()

    // Migrasi sekali v4.3: rute sederhana default semua app. Bypass LAN,
    // per-app, dan aturan direct dimatikan; Master bisa menyalakan lagi
    // sendiri di menu Routing setelah itu.
    fun ensureSimpleRouting(c: Context) {
        val p = prefs(c)
        if (!p.contains("simpleRoutingV43")) {
            p.edit().putBoolean("bypassLan", false)
                .putString("perAppMode", "all")
                .putBoolean("rulesEnabled", false)
                .putBoolean("simpleRoutingV43", true).apply()
        }
        normalizePerApp(c)
    }

    /**
     * Migrasi state lama v5.1.1: mode proxy/bypass dengan daftar kosong
     * dipaksa global dan disimpan, agar UI dan builder selalu sepakat.
     */
    fun normalizePerApp(c: Context): RoutingLogic.PerAppDecision {
        val stored = getStr(c, "perAppMode", "all")
        val selected = getSet(c, "perAppSet")
        val decision = RoutingLogic.perAppDecision(stored, selected, c.packageName)
        if (stored != decision.effectiveMode) setStr(c, "perAppMode", decision.effectiveMode)
        return decision
    }

    // routing rules: lines "direct domain:example.com" / "proxy ip:1.2.3.0/24" / "direct 8.8.8.8"
    fun rules(c: Context): List<String> =
        getStr(c, "rules").lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

    // Cache region persisten per exit IP. Kegagalan TIDAK di-cache:
    // uji berikutnya selalu mencoba provider lagi.
    private val geoLock = Any()
    fun geoCacheGet(c: Context, ip: String): GeoInfo? {
        if (ip.isBlank()) return null
        synchronized(geoLock) {
            cachedGeo?.get(ip)?.let { if (it.known) return it }
            return try {
                val root = JSONObject(getStr(c, "geoCache", "{}"))
                val o = root.optJSONObject(ip) ?: return null
                val g = GeoInfo(o.optString("country"), o.optString("countryCode"),
                    o.optString("city"), o.optString("isp"))
                if (g.known) {
                    if (cachedGeo == null) cachedGeo = mutableMapOf()
                    cachedGeo!![ip] = g
                    g
                } else null
            } catch (_: Exception) { null }
        }
    }
    fun geoCachePut(c: Context, ip: String, g: GeoInfo) {
        if (ip.isBlank() || !g.known) return
        synchronized(geoLock) {
            if (cachedGeo == null) cachedGeo = mutableMapOf()
            cachedGeo!![ip] = g
            try {
                val root = try { JSONObject(getStr(c, "geoCache", "{}")) }
                    catch (_: Exception) { JSONObject() }
                root.put(ip, JSONObject().apply {
                    put("country", g.country); put("countryCode", g.countryCode)
                    put("city", g.city); put("isp", g.isp)
                    put("ts", System.currentTimeMillis())
                })
                // cache region dibatasi: JSON tidak tumbuh tanpa batas
                if (root.length() > 300) {
                    val keys = root.keys()
                    var drop = root.length() - 300
                    while (drop > 0 && keys.hasNext()) { root.remove(keys.next()); drop-- }
                    cachedGeo?.clear()
                }
                setStr(c, "geoCache", root.toString())
            } catch (_: Exception) {}
        }
    }
    fun regionFor(c: Context, exitIp: String): GeoInfo = regionFor(c, exitIp) {}
    fun regionFor(c: Context, exitIp: String, log: (String) -> Unit): GeoInfo {
        geoCacheGet(c, exitIp)?.let { if (it.known) return it }
        val g = Geo.lookupLogged(exitIp, log = log)
        if (g.known) geoCachePut(c, exitIp, g)
        return g
    }
    // Urutan list profil + pilihan paralel uji: persisten.
    fun profileSortKey(c: Context): String =
        ProfileSortLogic.sanitize(getStr(c, "profileSortKey", ProfileSortLogic.DEFAULT_KEY))
    fun setProfileSortKey(c: Context, key: String) =
        setStr(c, "profileSortKey", ProfileSortLogic.sanitize(key))
    fun parallelChoice(c: Context): Int =
        ParallelLogic.sanitize(getInt(c, "parallelChoice", ParallelLogic.DEFAULT))
    fun setParallelChoice(c: Context, choice: Int) =
        setInt(c, "parallelChoice", ParallelLogic.sanitize(choice))

    // Tema + mode list profil persisten (v4.5).
    fun themeMode(c: Context): String =
        AppearanceLogic.sanitizeTheme(getStr(c, "themeMode", AppearanceLogic.THEME_SYSTEM))
    fun setThemeMode(c: Context, mode: String) =
        setStr(c, "themeMode", AppearanceLogic.sanitizeTheme(mode))
    fun listMode(c: Context): String =
        AppearanceLogic.sanitizeListMode(getStr(c, "listMode", AppearanceLogic.LIST_STANDARD))
    fun setListMode(c: Context, mode: String) =
        setStr(c, "listMode", AppearanceLogic.sanitizeListMode(mode))
    fun customBgName(c: Context): String = getStr(c, "customBgName")
    fun setCustomBgName(c: Context, name: String) = setStr(c, "customBgName", name)

    // Sensor semua IP di tampilan uji/log (v4.6), persisten.
    fun censorIp(c: Context): Boolean = getBool(c, "censorIp", false)
    fun setCensorIp(c: Context, v: Boolean) = setBool(c, "censorIp", v)

    // Durasi speedtest persisten (detik per arah).
    fun speedSeconds(c: Context): Int =
        SpeedLogic.sanitizeSeconds(getInt(c, "speedSeconds", SpeedLogic.DEFAULT_SECONDS))
    fun setSpeedSeconds(c: Context, seconds: Int) =
        setInt(c, "speedSeconds", SpeedLogic.sanitizeSeconds(seconds))

    // ---------- Statistik penggunaan persisten (v4.4) ----------
    // Total semua sesi + riwayat harian + per profil. Ditulis berkala
    // oleh service (flush delta), bukan tiap paket. Cache di memori agar
    // UI ticker tidak membaca disk tiap detik.
    private val usageLock = Any()
    @Volatile private var cachedUsage: UsageSnapshot? = null

    fun usage(c: Context): UsageSnapshot {
        cachedUsage?.let { return it }
        synchronized(usageLock) {
            cachedUsage?.let { return it }
            var snap = UsageSnapshot()
            try {
                val raw = getStr(c, "usageStats", "")
                if (raw.isNotBlank()) {
                    val o = JSONObject(raw)
                    val days = mutableMapOf<Long, UsageTotals>()
                    val dj = o.optJSONObject("days")
                    if (dj != null) {
                        val keys = dj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val a = dj.optJSONArray(k)
                            if (a != null && a.length() >= 2)
                                days[k.toLongOrNull() ?: continue] =
                                    UsageTotals(a.optLong(0), a.optLong(1))
                        }
                    }
                    val profs = mutableListOf<ProfileUsage>()
                    val pj = o.optJSONObject("profiles")
                    if (pj != null) {
                        val keys = pj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = pj.optJSONObject(k) ?: continue
                            profs.add(ProfileUsage(k, v.optString("name", k),
                                v.optLong("down"), v.optLong("up")))
                        }
                    }
                    snap = UsageSnapshot(
                        totalDown = o.optLong("totalDown"), totalUp = o.optLong("totalUp"),
                        totalUptimeSec = o.optLong("totalUptimeSec"),
                        sessionCount = o.optInt("sessionCount"),
                        peakDownBps = o.optLong("peakDownBps"),
                        peakUpBps = o.optLong("peakUpBps"),
                        days = days, profiles = profs)
                }
            } catch (_: Exception) { snap = UsageSnapshot() }
            cachedUsage = snap
            return snap
        }
    }

    private fun saveUsage(c: Context, snap: UsageSnapshot) {
        cachedUsage = snap
        try {
            val days = JSONObject()
            snap.days.forEach { (k, v) -> days.put(k.toString(), JSONArray().put(v.down).put(v.up)) }
            val profs = JSONObject()
            snap.profiles.forEach { p ->
                profs.put(p.id, JSONObject().apply {
                    put("name", p.name); put("down", p.down); put("up", p.up)
                })
            }
            val o = JSONObject().apply {
                put("totalDown", snap.totalDown); put("totalUp", snap.totalUp)
                put("totalUptimeSec", snap.totalUptimeSec)
                put("sessionCount", snap.sessionCount)
                put("peakDownBps", snap.peakDownBps); put("peakUpBps", snap.peakUpBps)
                put("days", days); put("profiles", profs)
            }
            setStr(c, "usageStats", o.toString())
        } catch (_: Exception) {}
    }

    /** Tambah delta byte nyata dari tunnel ke total/harian/per profil. */
    fun addUsage(c: Context, dDown: Long, dUp: Long, uptimeSecDelta: Long,
                 profileId: String, profileName: String,
                 peakDownBps: Long, peakUpBps: Long,
                 nowMs: Long = System.currentTimeMillis()) {
        if (dDown <= 0 && dUp <= 0 && uptimeSecDelta <= 0 &&
            peakDownBps <= 0 && peakUpBps <= 0) return
        synchronized(usageLock) {
            val cur = usage(c)
            val offset = java.util.TimeZone.getDefault().getOffset(nowMs).toLong()
            val today = UsageLogic.dayIndex(nowMs, offset)
            val days = cur.days.toMutableMap()
            if (dDown > 0 || dUp > 0) {
                days[today] = (days[today] ?: UsageTotals()) + UsageTotals(dDown, dUp)
                // simpan maks ~400 hari agar JSON tidak membengkak
                val cutoff = today - 400
                days.keys.filter { it < cutoff }.forEach { days.remove(it) }
            }
            val profs = cur.profiles.toMutableList()
            if ((dDown > 0 || dUp > 0) && profileId.isNotBlank()) {
                val i = profs.indexOfFirst { it.id == profileId }
                if (i >= 0) {
                    val p = profs[i]
                    profs[i] = p.copy(name = profileName.ifBlank { p.name },
                        down = p.down + dDown, up = p.up + dUp)
                } else {
                    profs.add(ProfileUsage(profileId,
                        profileName.ifBlank { profileId }, dDown, dUp))
                }
            }
            saveUsage(c, cur.copy(
                totalDown = cur.totalDown + dDown.coerceAtLeast(0),
                totalUp = cur.totalUp + dUp.coerceAtLeast(0),
                totalUptimeSec = cur.totalUptimeSec + uptimeSecDelta.coerceAtLeast(0),
                peakDownBps = maxOf(cur.peakDownBps, peakDownBps),
                peakUpBps = maxOf(cur.peakUpBps, peakUpBps),
                days = days, profiles = profs))
        }
    }

    fun beginUsageSession(c: Context) {
        synchronized(usageLock) {
            val cur = usage(c)
            saveUsage(c, cur.copy(sessionCount = cur.sessionCount + 1))
        }
    }

    fun resetUsage(c: Context) {
        synchronized(usageLock) {
            cachedUsage = UsageSnapshot()
            prefs(c).edit().remove("usageStats").apply()
        }
    }

    fun aliveProfiles(c: Context): List<Profile> =
        profiles(c).filter { it.lastStatus == 1 }
            .sortedBy { if (it.lastLatencyMs < 0) Long.MAX_VALUE else it.lastLatencyMs }
    fun exportAliveUris(c: Context): String =
        aliveProfiles(c).joinToString("\n") { it.toUri() }
    fun exportAliveJson(c: Context): String {
        val arr = JSONArray(); aliveProfiles(c).forEach { arr.put(it.toJson()) }
        return arr.toString(2)
    }

    fun exportJson(c: Context): String {
        val arr = JSONArray(); profiles(c).forEach { arr.put(it.toJson()) }
        return arr.toString(2)
    }
    data class BatchImportReport(
        val added: Int,
        val duplicates: List<String>,
        val failures: List<BatchFailure>
    )

    /**
     * Batch import: paste banyak baris sekaligus.
     * Format utama: sock5s://ip:port | ip:port | sock5s://ip:port@username:pw | ip:port@username:pw
     * Profil lama tidak ditimpa; duplikat host:port+username dilewati dan dihitung.
     */
    fun batchImport(c: Context, text: String): BatchImportReport {
        val parsed = BatchImport.parseBatch(text)
        val list = profiles(c)
        val existingKeys = list.map { it.host.lowercase() + ":" + it.port + "@" + it.user }.toSet()
        val plan = BatchImport.planImport(parsed.entries, existingKeys)
        val usedNames = list.map { it.name }.toMutableSet()
        for (e in plan.toAdd) {
            var name = e.name.ifEmpty { e.host + ":" + e.port }
            if (usedNames.contains(name)) {
                var n = 2
                while (usedNames.contains("$name #$n")) n++
                name = "$name #$n"
            }
            usedNames.add(name)
            list.add(Profile(name = name, host = e.host, port = e.port, user = e.user, pass = e.pass))
        }
        if (plan.toAdd.isNotEmpty()) saveProfiles(c, list)
        return BatchImportReport(
            added = plan.toAdd.size,
            duplicates = plan.duplicates.map { it.display() },
            failures = parsed.failures
        )
    }

    fun importText(c: Context, text: String): Int {
        val t = text.trim()
        if (t.startsWith("[") || t.startsWith("{")) {
            val added = mutableListOf<Profile>()
            try {
                val arr = if (t.startsWith("[")) JSONArray(t) else JSONArray().put(JSONObject(t))
                for (i in 0 until arr.length()) added.add(Profile.fromJson(arr.getJSONObject(i)))
            } catch (_: Exception) { return 0 }
            if (added.isEmpty()) return 0
            val list = profiles(c)
            val now = System.currentTimeMillis()
            added.forEach {
                it.id = UUID.randomUUID().toString()
                if (it.createdAt <= 0) it.createdAt = now
                it.updatedAt = now
                list.add(it)
            }
            saveProfiles(c, list)
            return added.size
        }
        return batchImport(c, text).added
    }
}
