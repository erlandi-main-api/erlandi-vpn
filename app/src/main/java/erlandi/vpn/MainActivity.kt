package erlandi.vpn

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Context
import android.content.res.Configuration
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.*
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

class MainActivity : Activity() {
    // v3.3: view diperjauh (zoom out) — skala global 0,80x.
    // densityDpi diturunkan sehingga SEMUA dp/sp mengecil proporsional:
    // elemen tampak lebih kecil, lebih banyak muat, terlihat luas.
    // Jarak antar bagian yang berhubungan TIDAK diubah (tetap rapat).
    override fun attachBaseContext(newBase: Context) {
        val cfg = Configuration(newBase.resources.configuration)
        val origDpi = cfg.densityDpi
        if (origDpi > 0) cfg.densityDpi = (origDpi * UI_SCALE).toInt().coerceAtLeast(120)
        super.attachBaseContext(newBase.createConfigurationContext(cfg))
    }
    companion object { const val UI_SCALE = 0.80f }

    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var navBar: LinearLayout
    private val navItems = mutableListOf<LinearLayout>()
    private val handler = Handler(Looper.getMainLooper())
    private var tab = 0
    private var prevTab = 0
    private var subTab = 0 // Lainnya: 0 statistik, 1 log, 2 pengaturan

    // dashboard refs
    private var connectBtn: ConnectButtonView? = null
    private var dashStatus: TextView? = null
    private var dashSub: TextView? = null
    private var dashChip: TextView? = null
    private var speedUpTv: TextView? = null
    private var speedDownTv: TextView? = null
    private var metaLatency: TextView? = null
    private var metaExit: TextView? = null
    private var metaUptime: TextView? = null
    private var metaConn: TextView? = null
    private var graph: SmoothGraphView? = null
    private var statText: TextView? = null
    private var usageSessionTv: TextView? = null
    private var usageSessionDetail: TextView? = null
    private var usageAllTv: TextView? = null
    private var usageAllDetail: TextView? = null
    private var statSessionTv: TextView? = null
    private var statAllTv: TextView? = null
    private var statPeriodTv: TextView? = null
    private var logText: TextView? = null
    private var toastView: TextView? = null

    private var lastUp = 0L; private var lastDown = 0L; private var lastTick = 0L
    private var speedUp = 0f; private var speedDown = 0f
    private var shownUp = 0f; private var shownDown = 0f
    private var tickCount = 0

    // profil state
    private var profileQuery = ""
    private var profileFilter = 0 // 0 semua, 1 hidup, 2 mati, 3 belum diuji
    private var profileSortKey = ProfileSortLogic.DEFAULT_KEY // persisten di Store
    private var profileRegionFilter = "" // "" = semua region
    private var profileRenderLimit = CrashLogic.RENDER_INITIAL
    private var batchRenderLimit = CrashLogic.RENDER_INITIAL
    private var profileListBox: LinearLayout? = null
    private var profileCountTv: TextView? = null

    // uji batch state
    private val batchResults = mutableListOf<TestResult>()
    private var batchDone = 0
    private var batchTotal = 0
    private var batchRunning = false
    private val batchCancelled = AtomicBoolean(false)
    private var batchExecutor: java.util.concurrent.ExecutorService? = null
    private var batchListBox: LinearLayout? = null
    private var batchProgress: ModernProgress? = null
    private var batchCountTv: TextView? = null
    private var batchSummaryBox: LinearLayout? = null
    private var batchActionBox: LinearLayout? = null
    private var batchStage = 2 // worker paralel aktif saat uji berjalan
    private var parallelChoice = ParallelLogic.DEFAULT // persisten di Store
    private var batchStageTv: TextView? = null
    private var lastBatchRenderAt = 0L
    private var batchRenderPending = false
    private var batchPersistPending = 0
    private val batchSession = AtomicInteger(0)
    private var batchEnrichExecutor: java.util.concurrent.ExecutorService? = null
    private var batchStartAt = 0L
    private var batchFirstCoreAt = 0L
    private val batchEnrichPending = AtomicInteger(0)

    // handler otomatis v3.4 + speed test state
    private var speedRunning = false
    private var speedGauge: SpeedGaugeView? = null
    private var speedStatusTv: TextView? = null
    private var speedResultTv: TextView? = null
    private var speedHistoryTv: TextView? = null
    private var speedActionBox: LinearLayout? = null
    private var speedDurationTv: TextView? = null

    private var lastLogShown = ""
    // Jejak crash v4.6.3: layar + aksi terakhir untuk laporan crash.
    @Volatile private var lastScreen = "Beranda"
    @Volatile private var lastAction = "membuka aplikasi"
    private var animatedBg: AnimatedImageDrawable? = null
    private var rootReady = false
    private val ticker = object : Runnable {
        override fun run() {
            try {
                val now = System.currentTimeMillis()
                val up = SocksVpnService.bytesUp.get(); val down = SocksVpnService.bytesDown.get()
                if (lastTick > 0 && now > lastTick) {
                    val dt = (now - lastTick) / 1000f
                    speedUp = ((up - lastUp) / dt).coerceAtLeast(0f)
                    speedDown = ((down - lastDown) / dt).coerceAtLeast(0f)
                    tickCount++
                    if (tab == 0) graph?.push(speedUp, speedDown)
                }
                lastUp = up; lastDown = down; lastTick = now
                if (tab == 0) updateDashboard()
                if (statText != null) statText?.text = statsLine()
                if (tab == 4 && subTab == 0) updateStatsTexts()
                if (logText != null) {
                    val snap = logDisplay()
                    if (snap != lastLogShown) { lastLogShown = snap; logText?.text = snap }
                }
            } catch (_: Throwable) { /* ticker tidak boleh crash UI */ }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashHandler()
        try { Store.ensureSimpleRouting(this) } catch (_: Throwable) {}
        try { applyThemePalette() } catch (_: Throwable) {
            // palet/tema rusak: kembali default aman, jangan crash loop
            try { Store.setThemeMode(this, AppearanceLogic.THEME_SYSTEM) } catch (_: Throwable) {}
            try { applyThemePalette() } catch (_: Throwable) {}
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = Theme.BG_TOP
        window.navigationBarColor = Theme.BG_BOT
        try {
            buildRoot()
        } catch (e: Throwable) {
            // Background/data rusak tidak boleh membuat aplikasi crash
            // berulang tiap dibuka: matikan custom background, bangun ulang polos.
            recordCrash("membangun layar utama", e)
            disableCustomBackground()
            try { applyThemePalette() } catch (_: Throwable) {}
            buildRoot()
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7) }
            catch (_: Throwable) {}
        }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(ticker); handler.post(ticker)
        try { animatedBg?.start() } catch (_: Throwable) {}
    }
    override fun onPause() {
        handler.removeCallbacks(ticker)
        try { animatedBg?.stop() } catch (_: Throwable) {}
        super.onPause()
    }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { animatedBg?.stop() } catch (_: Throwable) {}
        animatedBg = null
        super.onDestroy()
    }

    /** Penangkap crash: simpan jejak terakhir, lalu serahkan ke handler bawaan. */
    private fun installCrashHandler() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try { recordCrash("crash di thread " + thread.name, e) } catch (_: Throwable) {}
            if (prev != null) prev.uncaughtException(thread, e)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(2)
            }
        }
    }

    private fun recordCrash(action: String, e: Throwable) {
        val report = CrashLogic.formatReport(
            System.currentTimeMillis(), lastScreen, action,
            e.javaClass.name, e.message,
            e.stackTrace.map { it.toString() })
        Store.saveCrashReport(this, report)
        try { SocksVpnService.log("[Crash] $action: " + (e.message ?: e.javaClass.simpleName)) }
        catch (_: Throwable) {}
    }

    private fun markAction(action: String) { lastAction = action }

    /** Semua klik dibungkus aman: error dicatat + ditampilkan, tidak crash diam-diam. */
    private fun safeClick(action: String, block: () -> Unit) {
        markAction(action)
        if (isFinishing || isDestroyed) return
        try { block() } catch (e: Throwable) {
            recordCrash(action, e)
            toast("Gagal: $action — " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun disableCustomBackground() {
        try { customBgFile()?.delete() } catch (_: Throwable) {}
        try {
            Store.setCustomBgName(this, "")
            Store.setThemeMode(this,
                CrashLogic.fallbackTheme(Store.themeMode(this)))
        } catch (_: Throwable) {}
        animatedBg = null
    }

    // ---------- fondasi UI ----------

    private fun systemNight(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun applyThemePalette() {
        val mode = Store.themeMode(this)
        Theme.applyPalette(
            AppearanceLogic.useLightPalette(mode, systemNight()),
            customBg = mode == AppearanceLogic.THEME_CUSTOM && customBgFile() != null)
    }

    private fun customBgFile(): File? {
        val name = Store.customBgName(this)
        if (name.isBlank()) return null
        val f = File(filesDir, name)
        return if (f.exists() && f.length() > 0) f else null
    }

    /**
     * Background aplikasi aman memori (v4.6.3): gambar statis di-decode
     * downsample sisi maks 1024, gif/webp di-target-size maks 720 dan
     * file dibatasi ukurannya. Kegagalan apa pun (termasuk OOM)
     * mematikan custom background permanen agar tidak crash loop
     * tiap aplikasi dibuka, lalu fallback latar polos tema.
     */
    private fun backgroundView(): View {
        val mode = Store.themeMode(this)
        val file = if (mode == AppearanceLogic.THEME_CUSTOM) customBgFile() else null
        if (file == null) return AuroraView(this)
        val animated = AppearanceLogic.isAnimatedImage(file.name)
        if (!CrashLogic.bgAcceptable(file.length(), animated)) {
            SocksVpnService.log("[Tema] background terlalu besar, dimatikan: " +
                file.length() + " byte")
            disableCustomBackground()
            return AuroraView(this)
        }
        val frame = FrameLayout(this)
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        try {
            if (animated && Build.VERSION.SDK_INT >= 28) {
                val src = ImageDecoder.createSource(file)
                val drawable = ImageDecoder.decodeDrawable(src,
                    object : ImageDecoder.OnHeaderDecodedListener {
                        override fun onHeaderDecoded(decoder: ImageDecoder,
                                                     info: ImageDecoder.ImageInfo,
                                                     source: ImageDecoder.Source) {
                            val (tw, th) = CrashLogic.targetSize(
                                info.size.width, info.size.height,
                                CrashLogic.MAX_ANIMATED_SIDE)
                            decoder.setTargetSize(tw, th)
                        }
                    })
                img.setImageDrawable(drawable)
                animatedBg = drawable as? AnimatedImageDrawable
                animatedBg?.start()
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    throw IllegalStateException("gambar background rusak")
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = AppearanceLogic.sampleSize(bounds.outWidth, bounds.outHeight)
                    inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
                    ?: throw IllegalStateException("gambar background gagal di-decode")
                img.setImageDrawable(BitmapDrawable(resources, bmp))
            }
        } catch (e: Throwable) {
            // Termasuk OutOfMemoryError: matikan custom, jangan ulangi crash-nya.
            recordCrash("memuat background custom", e)
            disableCustomBackground()
            return AuroraView(this)
        }
        frame.addView(img)
        frame.addView(View(this).apply {
            setBackgroundColor(Color.argb(150, 8, 10, 14))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })
        return frame
    }

    private fun pickCustomBackground() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_MIME_TYPES,
                arrayOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/*"))
        }
        try { startActivityForResult(intent, 77) }
        catch (e: Throwable) { toast("Tidak ada aplikasi pemilih gambar") }
    }

    private fun saveCustomBackground(uri: Uri) {
        Thread({
            var dst: File? = null
            try {
                val mime = contentResolver.getType(uri) ?: ""
                val ext = AppearanceLogic.bgExtension(mime + " " + uri.toString())
                val animated = AppearanceLogic.isAnimatedImage(ext)
                val name = "custom_bg.$ext"
                val outFile = File(filesDir, name)
                dst = outFile
                // Salin dengan batas byte: file raksasa ditolak, bukan memenuhi memori/disk.
                val limit = if (animated) CrashLogic.MAX_ANIMATED_BG_BYTES
                            else CrashLogic.MAX_BG_BYTES
                var copied = 0L
                contentResolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            copied += n
                            if (copied > limit) throw IllegalStateException(
                                "gambar terlalu besar, maks " + (limit / 1024 / 1024) + " MB")
                            out.write(buf, 0, n)
                        }
                    }
                } ?: throw IllegalStateException("file tidak terbaca")
                if (!CrashLogic.bgAcceptable(copied, animated)) {
                    throw IllegalStateException("gambar kosong atau terlalu besar")
                }
                if (animated) {
                    // Validasi dimensi gif/webp tanpa decode penuh.
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(outFile.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                        throw IllegalStateException("gif/webp rusak")
                    }
                    Store.setCustomBgName(this, name)
                } else {
                    // Statis selalu di-downsample + simpan ulang ringan (maks 1024).
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(outFile.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                        throw IllegalStateException("gambar rusak")
                    }
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = AppearanceLogic.sampleSize(
                            bounds.outWidth, bounds.outHeight)
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    }
                    val bmp = BitmapFactory.decodeFile(outFile.absolutePath, opts)
                        ?: throw IllegalStateException("gambar gagal di-decode")
                    val small = File(filesDir, "custom_bg.jpg")
                    try {
                        small.outputStream().use { out ->
                            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
                        }
                    } finally { bmp.recycle() }
                    if (small.name != outFile.name) outFile.delete()
                    Store.setCustomBgName(this, small.name)
                }
                Store.setThemeMode(this, AppearanceLogic.THEME_CUSTOM)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        toast("Background custom dipasang"); recreate()
                    }
                }
            } catch (e: Throwable) {
                try { dst?.delete() } catch (_: Throwable) {}
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        toast("Gagal pasang background: " + (e.message ?: e.javaClass.simpleName))
                    }
                }
            }
        }).start()
    }

    private fun buildRoot() {
        root = FrameLayout(this)
        root.addView(backgroundView(), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        content = FrameLayout(this)
        root.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(Theme.CARD, 20f, this@MainActivity, Theme.STROKE, 1f)
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            elevation = dp(18f).toFloat()
        }
        val navLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        navLp.gravity = Gravity.BOTTOM
        navLp.setMargins(dp(16f), 0, dp(16f), dp(14f))
        root.addView(navBar, navLp)
        val tabs = listOf(
            Icon.HOME to "Beranda", Icon.SERVER to "Profil", Icon.BOLT to "Uji",
            Icon.ROUTE to "Routing", Icon.GRID to "Lainnya")
        navItems.clear()
        tabs.forEachIndexed { i, (icon, label) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(5f), 0, dp(5f))
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { safeClick("tab $label") { if (tab != i) selectTab(i) } }
                pressFeedback(0.92f)
            }
            item.addView(IconView(this, icon, Theme.MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(dp(18f), dp(18f))
            })
            item.addView(TextView(this).apply {
                text = label; textSize = 10f; gravity = Gravity.CENTER
                setTextColor(Theme.MUTED); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
            navItems.add(item)
            navBar.addView(item)
        }
        setContentView(root)
        rootReady = true
        selectTab(0, animate = false)
    }

    private fun selectTab(i: Int, animate: Boolean = true) {
        val safe = i.coerceIn(0, 4)
        prevTab = tab; tab = safe
        lastScreen = listOf("Beranda", "Profil", "Uji", "Routing", "Lainnya")[safe]
        markAction("membuka tab $lastScreen")
        navItems.forEachIndexed { idx, item ->
            val selected = idx == safe
            item.background = if (selected) rounded(Theme.ACCENT, 14f, this) else null
            (item.getChildAt(0) as IconView).iconTint = if (selected) Color.WHITE else Theme.MUTED
            (item.getChildAt(1) as TextView).apply {
                setTextColor(if (selected) Color.WHITE else Theme.MUTED)
                typeface = Typeface.create("sans-serif-medium",
                    if (selected) Typeface.BOLD else Typeface.NORMAL)
            }
            if (selected && animate) {
                item.scaleX = 0.9f; item.scaleY = 0.9f
                item.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
            }
        }
        showPage(animate)
    }

    private fun showPage(animate: Boolean = true) {
        connectBtn = null; dashStatus = null; dashSub = null; dashChip = null
        speedUpTv = null; speedDownTv = null; metaLatency = null; metaExit = null
        metaUptime = null; metaConn = null; graph = null; statText = null; logText = null
        usageSessionTv = null; usageSessionDetail = null
        usageAllTv = null; usageAllDetail = null
        statSessionTv = null; statAllTv = null; statPeriodTv = null
        profileListBox = null; profileCountTv = null
        batchListBox = null; batchProgress = null; batchCountTv = null
        batchSummaryBox = null; batchActionBox = null; batchStageTv = null
        speedGauge = null; speedStatusTv = null; speedResultTv = null
        speedHistoryTv = null; speedActionBox = null; speedDurationTv = null
        content.removeAllViews()
        val page: View = try { when (tab) {
            0 -> pageDashboard(); 1 -> pageProfiles(); 2 -> pageBatchTest()
            3 -> pageRouting(); else -> pageMore()
        } } catch (e: Throwable) {
            recordCrash("membuat halaman $lastScreen", e)
            scrollPage { add(tv("Halaman gagal dimuat. Buka tab lain lalu kembali.", 14f, Theme.MUTED), 20f) }
        }
        content.addView(page, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (animate) {
            val dir = if (tab >= prevTab) 1 else -1
            page.alpha = 0f; page.translationX = dp(14f) * dir.toFloat()
            page.animate().alpha(1f).translationX(0f).setDuration(240).start()
        }
        updateDashboard()
    }

    private fun scrollPage(build: LinearLayout.() -> Unit): ScrollView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(18f), dp(18f), dp(104f))
        }
        col.build()
        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(col)
        }
    }

    private fun tv(t: String, size: Float = 13.5f, color: Int = Theme.TEXT,
                   bold: Boolean = false, spacing: Float = 0f): TextView = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif",
            if (bold) Typeface.BOLD else Typeface.NORMAL)
        if (spacing != 0f) letterSpacing = spacing
        setLineSpacing(0f, 1.12f)
    }

    private fun mono(t: String, size: Float = 12f, color: Int = Theme.MUTED): TextView =
        tv(t, size, color).apply { typeface = Typeface.MONOSPACE }

    private fun LinearLayout.add(v: View, top: Float = 0f, width: Int = ViewGroup.LayoutParams.MATCH_PARENT): View {
        v.layoutParams = LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(top) }
        addView(v); return v
    }

    private fun row(gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; this.gravity = gravity
    }

    private fun spacer(w: Float = 0f, h: Float = 0f): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(w), dp(h))
    }

    private fun chip(text: String, color: Int, filled: Boolean = false): TextView = TextView(this).apply {
        this.text = text; textSize = 10.5f; gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(if (filled) Color.WHITE else color)
        background = rounded(if (filled) color else Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)),
            999f, this@MainActivity, Color.argb(90, Color.red(color), Color.green(color), Color.blue(color)), 1f)
        setPadding(dp(9f), dp(3.5f), dp(9f), dp(3.5f))
    }

    /** Chip pilihan: terpilih = aksen penuh + centang + teks putih tegas.
     *  Posisi pilihan selalu terbaca sekilas, efek tekan skala+redup+ripple. */
    private fun choiceChip(label: String, selected: Boolean, click: () -> Unit): TextView {
        val c = chip(AppearanceLogic.choiceLabel(label, selected),
            if (selected) Theme.ACCENT else Theme.MUTED, filled = selected)
        c.isClickable = true
        c.setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
        c.textSize = 13f
        if (selected) c.background = pillBg(this, Theme.ACCENT)
        c.setOnClickListener { safeClick("pilihan $label") { click() } }
        c.pressFeedback(0.92f)
        return c
    }

    private fun primaryBtn(label: String, icon: Icon? = null, click: () -> Unit): LinearLayout {
        val b = row(Gravity.CENTER).apply {
            background = gradientPillBg(this@MainActivity, 14f)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            isClickable = true
            setOnClickListener { safeClick(label) { click() } }; pressFeedback(0.96f)
        }
        if (icon != null) {
            b.addView(IconView(this, icon, Color.WHITE).apply {
                layoutParams = LinearLayout.LayoutParams(dp(15f), dp(15f))
            })
            b.addView(spacer(8f))
        }
        b.addView(tv(label, 13.5f, Color.WHITE, bold = true))
        return b
    }

    private fun ghostBtn(label: String, icon: Icon? = null, click: () -> Unit): LinearLayout {
        val b = row(Gravity.CENTER).apply {
            background = cardBg(this@MainActivity, 14f, Theme.CARD_SOFT)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            isClickable = true
            setOnClickListener { safeClick(label) { click() } }; pressFeedback(0.96f)
        }
        if (icon != null) {
            b.addView(IconView(this, icon, Theme.ACCENT2).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16f), dp(16f))
            })
            b.addView(spacer(7f))
        }
        b.addView(tv(label, 12.5f, Theme.TEXT, bold = true))
        return b
    }

    private fun iconBtn(icon: Icon, tint: Int = Theme.MUTED, size: Float = 34f, click: () -> Unit): FrameLayout {
        val f = FrameLayout(this).apply {
            background = cardBg(this@MainActivity, 12f, Theme.CARD_SOFT)
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
            setOnClickListener { safeClick("tombol ikon") { click() } }; pressFeedback(0.9f)
        }
        f.addView(IconView(this, icon, tint).apply {
            layoutParams = FrameLayout.LayoutParams(dp(size * 0.52f), dp(size * 0.52f), Gravity.CENTER)
        })
        return f
    }

    private fun card(radius: Float = 18f, fill: Int = Theme.CARD): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(fill, radius, this@MainActivity, Theme.STROKE, 1f)
        setPadding(dp(15f), dp(13f), dp(15f), dp(13f))
    }

    private fun sectionHeader(parent: LinearLayout, icon: Icon, title: String, desc: String, top: Float = 24f) {
        val r = row()
        r.addView(IconView(this, icon, Theme.ACCENT).apply {
            layoutParams = LinearLayout.LayoutParams(dp(20f), dp(20f))
        })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(10f) }
        }
        col.addView(tv(title, 14.5f, Theme.TEXT, bold = true))
        if (desc.isNotBlank()) col.addView(tv(desc, 11.5f, Theme.MUTED))
        r.addView(col)
        parent.add(r, top)
    }

    private fun pageHeader(parent: LinearLayout, kicker: String, title: String, sub: String) {
        if (kicker.isNotBlank()) parent.add(tv(kicker, 11f, Theme.MUTED, bold = true, spacing = 0.08f))
        parent.add(tv(title, 24f, Theme.TEXT, bold = true), 4f)
        parent.add(tv(sub, 12.5f, Theme.MUTED), 4f)
    }

    private fun inputField(hint: String, value: String = "", monoFont: Boolean = false,
                           multiline: Boolean = false, password: Boolean = false,
                           number: Boolean = false): EditText = EditText(this).apply {
        this.hint = hint; setText(value)
        setTextColor(Theme.TEXT); setHintTextColor(Theme.FAINT)
        textSize = if (monoFont) 12.5f else 13.5f
        typeface = if (monoFont) Typeface.MONOSPACE else Typeface.create("sans-serif", Typeface.NORMAL)
        background = rounded(Theme.INPUT, 12f, this@MainActivity, Theme.STROKE, 1f)
        setPadding(dp(15f), dp(11f), dp(15f), dp(11f))
        inputType = when {
            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            number -> InputType.TYPE_CLASS_NUMBER
            multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            else -> InputType.TYPE_CLASS_TEXT
        }
        if (multiline) { minLines = 6; gravity = Gravity.TOP }
        setSingleLine(!multiline)
    }

    private fun fieldLabel(parent: LinearLayout, label: String, field: View, top: Float = 16f) {
        parent.add(tv(label, 12f, Theme.MUTED, bold = true, spacing = 0.06f), top)
        parent.add(field, 6f)
    }

    /** Dialog modern: kartu rounded besar, animasi spring masuk. */
    private fun sheet(title: String, build: LinearLayout.() -> Unit,
                      primaryLabel: String? = null, onPrimary: (() -> Boolean)? = null,
                      ghostLabel: String = "Batal"): Dialog {
        markAction("membuka dialog $title")
        val dialog = Dialog(this)
        if (isFinishing || isDestroyed) return dialog
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Theme.CARD, 20f, this@MainActivity, Theme.STROKE, 1f)
            setPadding(dp(22f), dp(20f), dp(22f), dp(18f))
            elevation = dp(24f).toFloat()
        }
        outer.add(tv(dispText(title), 18f, Theme.TEXT, bold = true))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        try { body.build() } catch (e: Throwable) {
            recordCrash("membuat dialog $title", e)
            body.add(tv("Isi dialog gagal dimuat: " +
                (e.message ?: e.javaClass.simpleName), 13f, Theme.RED), 6f)
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(body)
        }
        outer.add(scroll, 8f)
        val actions = row(Gravity.END)
        actions.addView(ghostBtn(ghostLabel) { dialog.dismiss() })
        if (primaryLabel != null) {
            actions.addView(spacer(10f))
            actions.addView(primaryBtn(primaryLabel) {
                val ok = try { onPrimary?.invoke() != false } catch (e: Throwable) {
                    recordCrash("aksi dialog $title", e)
                    toast("Gagal: " + (e.message ?: e.javaClass.simpleName))
                    false
                }
                if (ok) try { dialog.dismiss() } catch (_: Throwable) {}
            })
        }
        outer.add(actions, 20f)
        dialog.setContentView(outer)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
        try { dialog.show() } catch (e: Throwable) {
            recordCrash("menampilkan dialog $title", e)
            return dialog
        }
        outer.alpha = 0f; outer.translationY = dp(16f).toFloat()
        outer.animate().alpha(1f).translationY(0f).setDuration(240).start()
        return dialog
    }

    private fun confirmSheet(title: String, message: String, actionLabel: String, action: () -> Unit) {
        sheet(title, { add(tv(dispText(message), 14f, Theme.MUTED), 6f) }, actionLabel, { action(); true })
    }

    private fun toast(msg: String) {
        if (!rootReady || isFinishing || isDestroyed) return
        try { toastView?.let { root.removeView(it) } } catch (_: Throwable) {}
        val t = TextView(this).apply {
            text = dispText(msg); textSize = 13.5f; gravity = Gravity.CENTER
            setTextColor(Theme.TEXT)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = rounded(Theme.CARD_SOFT, 14f, this@MainActivity, Theme.STROKE, 1f)
            setPadding(dp(20f), dp(12f), dp(20f), dp(12f))
            elevation = dp(16f).toFloat()
        }
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        lp.setMargins(dp(24f), 0, dp(24f), dp(104f))
        root.addView(t, lp)
        toastView = t
        t.alpha = 0f; t.translationY = dp(24f).toFloat(); t.scaleX = 0.94f; t.scaleY = 0.94f
        t.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setDuration(420).setInterpolator(SPRING).start()
        handler.postDelayed({
            t.animate().alpha(0f).translationY(dp(16f).toFloat()).setDuration(300)
                .withEndAction { root.removeView(t); if (toastView === t) toastView = null }.start()
        }, 3000)
    }

    private fun copyClipboard(text: String) {
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("socks5", text))
    }

    private fun clipboardText(): String {
        val cm = getSystemService(ClipboardManager::class.java)
        return cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
    }

    private fun fmtBytes(b: Long): String = UsageLogic.fmtBytes(b)

    // Sensor IP v4.6: hanya tampilan, data asli/koneksi tidak berubah.
    private fun censorOn(): Boolean = Store.censorIp(this)
    private fun dispHost(host: String): String = LogLogic.displayHost(host, censorOn())
    private fun dispHostPort(host: String, port: Int): String =
        LogLogic.displayHostPort(host, port, censorOn())
    private fun dispIp(ip: String): String =
        if (censorOn()) LogLogic.censorIp(ip) else ip
    private fun dispText(s: String): String = LogLogic.censorText(s, censorOn())
    private fun dispName(s: String): String = LogLogic.displayName(s, censorOn())
    private fun logDisplay(): String =
        dispText(SocksVpnService.logSnapshot()).ifEmpty { "Belum ada log." }

    /** Total semua sesi live = persisten + sesi berjalan belum ter-flush. */
    private fun liveAllTotals(): UsageTotals = UsageLogic.allWithLive(
        Store.usage(this).totals(),
        SocksVpnService.liveSessionTotals(),
        UsageTotals(SocksVpnService.flushedSessionDown.get(),
            SocksVpnService.flushedSessionUp.get()))

    private fun usageCard(title: String): Triple<LinearLayout, TextView, TextView> {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(this@MainActivity, 18f)
            setPadding(dp(15f), dp(13f), dp(15f), dp(13f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        c.addView(tv(title, 10.5f, Theme.MUTED, bold = true, spacing = 0.12f))
        val big = tv("0 B", 21f, Theme.TEXT, bold = true)
        c.add(big, 6f)
        val detail = tv("↓ 0 B  •  ↑ 0 B", 12f, Theme.MUTED)
        c.add(detail, 4f)
        return Triple(c, big, detail)
    }

    private fun updateUsageTexts() {
        val session = SocksVpnService.liveSessionTotals()
        val all = liveAllTotals()
        usageSessionTv?.text = fmtBytes(session.total)
        usageSessionDetail?.text = "↓ ${fmtBytes(session.down)}  •  ↑ ${fmtBytes(session.up)}"
        usageAllTv?.text = fmtBytes(all.total)
        usageAllDetail?.text = "↓ ${fmtBytes(all.down)}  •  ↑ ${fmtBytes(all.up)}"
    }
    private fun fmtSpeed(bps: Float): String = fmtBytes(bps.toLong()) + "/s"

    private fun statusChipText(): Pair<String, Int> {
        val s = SocksVpnService.state
        return when {
            s.startsWith("Running") -> "● Terhubung" to Theme.GREEN
            s.startsWith("Starting") -> "● Menyambung…" to Theme.AMBER
            s.startsWith("Kill") -> "● Kill switch" to Theme.RED
            s.startsWith("Error") -> "● Error" to Theme.RED
            else -> "○ Terputus" to Theme.MUTED
        }
    }

    // ---------- Beranda ----------

    /** Beranda v4.5: TANPA scroll — semua blok muat satu layar,
     *  tombol power selalu terlihat. Tinggi isi ±696dp x skala 0,80. */
    private fun pageDashboard(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(92f))
        }
        val p = Store.activeProfile(this)
        // top bar ringkas
        val top = row()
        val logo = FrameLayout(this).apply {
            background = rounded(Theme.ACCENT, 11f, this@MainActivity)
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f))
        }
        logo.addView(IconView(this, Icon.BOLT, Color.WHITE).apply {
            layoutParams = FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER)
        })
        top.addView(logo)
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(11f) }
        }
        titleCol.addView(tv("Erlandi VPN", 16.5f, Theme.TEXT, bold = true))
        titleCol.addView(tv("v5.0", 10.5f, Theme.MUTED))
        top.addView(titleCol)
        val (chipText, chipColor) = statusChipText()
        dashChip = chip(chipText, chipColor, filled = SocksVpnService.runningFlag)
        top.addView(dashChip)
        col.add(top)

        // hero ringkas: status + power + speed + grafik kecil
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(Theme.CARD, 18f, this@MainActivity, Theme.STROKE, 1f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(10f))
        }
        dashStatus = tv("Terputus", 20f, Theme.TEXT, bold = true).apply { gravity = Gravity.CENTER }
        hero.add(dashStatus!!)
        dashSub = tv("", 11.5f, Theme.MUTED).apply { gravity = Gravity.CENTER; maxLines = 1 }
        hero.add(dashSub!!, 2f)
        connectBtn = ConnectButtonView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(104f), dp(104f))
                .apply { topMargin = dp(8f); gravity = Gravity.CENTER_HORIZONTAL }
            setOnClickListener {
                if (SocksVpnService.runningFlag) stopTunnel() else onStartClicked()
            }
            pressFeedback(0.94f)
        }
        hero.addView(connectBtn)
        hero.add(tv("Ketuk untuk ${if (SocksVpnService.runningFlag) "memutus" else "menyambung"}",
            11f, Theme.FAINT).apply { gravity = Gravity.CENTER }, 0f)
        val speeds = row()
        fun speedCard(icon: Icon, label: String, color: Int): Pair<LinearLayout, TextView> {
            val c = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(Theme.INPUT, 12f, this@MainActivity, Theme.STROKE, 1f)
                setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val r = row()
            r.addView(IconView(this@MainActivity, icon, color).apply {
                layoutParams = LinearLayout.LayoutParams(dp(15f), dp(15f))
            })
            r.addView(tv("  $label", 10f, Theme.MUTED, bold = true, spacing = 0.08f))
            c.addView(r)
            val v = tv("0 B/s", 15f, Theme.TEXT, bold = true)
            c.add(v, 3f)
            return c to v
        }
        val (downCard, downTv) = speedCard(Icon.ARROW_DOWN, "DOWNLOAD", Theme.ACCENT2)
        val (upCard, upTv) = speedCard(Icon.ARROW_UP, "UPLOAD", Theme.AMBER)
        speedDownTv = downTv; speedUpTv = upTv
        speeds.addView(downCard); speeds.addView(spacer(10f)); speeds.addView(upCard)
        hero.add(speeds, 10f)
        graph = SmoothGraphView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46f))
                .apply { topMargin = dp(8f) }
        }
        hero.addView(graph)
        col.add(hero, 12f)

        // meta 4 ringkas satu baris
        val meta = row()
        fun metaCard(icon: Icon, label: String): Pair<LinearLayout, TextView> {
            val c = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                background = cardBg(this@MainActivity, 14f)
                setPadding(dp(5f), dp(8f), dp(5f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            c.addView(IconView(this@MainActivity, icon, Theme.ACCENT2).apply {
                layoutParams = LinearLayout.LayoutParams(dp(15f), dp(15f))
            })
            val v = tv("—", 12f, Theme.TEXT, bold = true).apply {
                gravity = Gravity.CENTER; maxLines = 1
            }
            c.add(v, 4f)
            c.add(tv(label, 9f, Theme.MUTED, bold = true, spacing = 0.05f)
                .apply { gravity = Gravity.CENTER }, 1f)
            return c to v
        }
        val (latCard, latTv) = metaCard(Icon.GAUGE, "LATENSI"); metaLatency = latTv
        val (exitCard, exitTv) = metaCard(Icon.GLOBE, "EXIT IP"); metaExit = exitTv
        val (upCard2, upTv2) = metaCard(Icon.CLOCK, "UPTIME"); metaUptime = upTv2
        val (connCard, connTv) = metaCard(Icon.LAYERS, "KONEKSI"); metaConn = connTv
        exitCard.isClickable = true
        exitCard.setOnClickListener { safeClick("pilih IP") { ipPickerDialog() } }
        exitCard.pressFeedback(0.96f)
        meta.addView(latCard); meta.addView(spacer(8f)); meta.addView(exitCard)
        meta.addView(spacer(8f)); meta.addView(upCard2); meta.addView(spacer(8f)); meta.addView(connCard)
        col.add(meta, 10f)

        // total penggunaan ringkas
        val usageRow = row()
        fun usageMini(title: String): Triple<LinearLayout, TextView, TextView> {
            val c = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg(this@MainActivity, 14f)
                setPadding(dp(13f), dp(10f), dp(13f), dp(10f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            c.addView(tv(title, 10f, Theme.MUTED, bold = true, spacing = 0.12f))
            val big = tv("0 B", 18f, Theme.TEXT, bold = true)
            c.add(big, 3f)
            val detail = tv("↓ 0 B  •  ↑ 0 B", 11f, Theme.MUTED)
            c.add(detail, 2f)
            return Triple(c, big, detail)
        }
        val (sessCard, sessBig, sessDetail) = usageMini("TOTAL • SESI INI")
        usageSessionTv = sessBig; usageSessionDetail = sessDetail
        val (allCard, allBig, allDetail) = usageMini("TOTAL • SEMUA SESI")
        usageAllTv = allBig; usageAllDetail = allDetail
        usageRow.addView(sessCard); usageRow.addView(spacer(10f)); usageRow.addView(allCard)
        col.add(usageRow, 10f)
        updateUsageTexts()

        // profil aktif satu baris ringkas
        val profCard = card(16f).apply { setPadding(dp(13f), dp(10f), dp(13f), dp(10f)) }
        val pr = row()
        pr.addView(avatarView(dispName(p?.name ?: "?"), p?.lastStatus ?: -1, 38f))
        val pc = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(11f) }
        }
        pc.addView(tv(dispName(p?.name?.ifBlank { "Belum ada profil" } ?: "Belum ada profil"),
            14.5f, Theme.TEXT, bold = true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val g = p?.geo()
        pc.addView(tv(
            if (p == null || p.host.isBlank()) "isi host:port di tab Profil"
            else dispHostPort(p.host, p.port) +
                if (g != null && g.known) "  •  ${g.label()}" else "  •  region belum diketahui",
            11.5f, Theme.MUTED).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        pr.addView(pc)
        pr.addView(chip(statusLabel(p), statusColor(p)))
        profCard.addView(pr)
        profCard.add(tv("Ketuk untuk memilih IP berdasarkan ping dan region",
            10.5f, Theme.ACCENT2, bold = true), 7f)
        profCard.isClickable = true
        profCard.setOnClickListener { safeClick("pilih IP") { ipPickerDialog() } }
        profCard.pressFeedback(0.98f)
        col.add(profCard, 10f)

        // aksi cepat satu baris
        val qa = row()
        qa.addView(primaryBtn("Uji Semua", Icon.BOLT) { selectTab(2) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        qa.addView(spacer(9f))
        qa.addView(ghostBtn("Batch Import", Icon.PASTE) { batchImportDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        qa.addView(spacer(9f))
        qa.addView(ghostBtn("Exit IP", Icon.GLOBE) { checkExitIp() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        col.add(qa, 10f)
        return col
    }

    private fun avatarView(name: String, status: Int, size: Float): FrameLayout {
        val f = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        }
        f.addView(View(this).apply {
            background = circle(Theme.CARD_SOFT)
            layoutParams = FrameLayout.LayoutParams(dp(size), dp(size))
        })
        val initial = name.trim().firstOrNull()?.uppercase() ?: "?"
        f.addView(tv(initial, size * 0.38f, Theme.TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(dp(size), dp(size))
        })
        val dotColor = when (status) { 1 -> Theme.GREEN; 0 -> Theme.RED; else -> Theme.FAINT }
        f.addView(View(this).apply {
            background = circle(dotColor)
            layoutParams = FrameLayout.LayoutParams(dp(size * 0.24f), dp(size * 0.24f),
                Gravity.BOTTOM or Gravity.END)
        })
        return f
    }

    /** Pemilih IP dari Beranda (v5.0): ketuk IP/profil yang terlihat,
     *  daftar hidup terurut ping tercepat + pilihan region. */
    private fun ipPickerDialog() {
        val all = Store.profiles(this)
        val alive = IpPickerLogic.aliveByPing(all)
        var regionKey = IpPickerLogic.ALL_REGIONS
        var query = ""
        var limit = IpPickerLogic.PAGE_SIZE
        lateinit var dlg: Dialog
        lateinit var chipsBox: LinearLayout
        lateinit var countTv: TextView
        lateinit var listBox: LinearLayout
        lateinit var moreBox: LinearLayout

        fun render() {
            // pilihan region: Semua Region + region tersedia
            chipsBox.removeAllViews()
            val chipRow = row()
            chipRow.addView(choiceChip("Semua Region (${alive.size})",
                regionKey.isBlank()) {
                regionKey = IpPickerLogic.ALL_REGIONS
                limit = IpPickerLogic.PAGE_SIZE; render()
            })
            IpPickerLogic.regionOptions(all).forEach { opt ->
                chipRow.addView(spacer(8f))
                chipRow.addView(choiceChip("${opt.label} (${opt.count})",
                    regionKey.equals(opt.key, ignoreCase = true)) {
                    regionKey = opt.key
                    limit = IpPickerLogic.PAGE_SIZE; render()
                })
            }
            chipsBox.addView(HorizontalScrollView(this@MainActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(chipRow)
            })
            val items = IpPickerLogic.pickerList(all, regionKey, query)
            val shown = IpPickerLogic.page(items, limit)
            countTv.text = "${items.size} IP hidup • urut ping tercepat" +
                if (regionKey.isBlank()) "" else " • region terpilih"
            listBox.removeAllViews()
            if (items.isEmpty()) {
                listBox.add(tv(
                    if (alive.isEmpty()) "Belum ada IP hidup. Uji dulu di menu Uji."
                    else "Tidak ada IP hidup pada region/pencarian ini.",
                    13f, Theme.MUTED), 10f)
                if (alive.isEmpty()) listBox.add(ghostBtn("Uji Semua", Icon.BOLT) {
                    try { dlg.dismiss() } catch (_: Throwable) {}
                    selectTab(2)
                    handler.postDelayed(
                        { if (tab == 2 && !batchRunning) startBatchTest() }, 400)
                }, 12f)
            }
            val activeId = Store.activeId(this@MainActivity)
            shown.forEachIndexed { i, prof ->
                val g = prof.geo()
                val sub = dispHostPort(prof.host, prof.port) +
                    "  •  ping " + BatchTestLogic.latencyLabel(prof.lastLatencyMs) +
                    "  •  " + if (g.known) g.label() else "region belum diketahui" +
                    "  •  ● Hidup"
                listBox.add(menuRow(dispName(prof.name), sub,
                    selected = prof.id == activeId) {
                    try { dlg.dismiss() } catch (_: Throwable) {}
                    pickProfileFromHome(prof)
                }, if (i == 0) 10f else 8f)
            }
            moreBox.removeAllViews()
            val sisa = IpPickerLogic.remaining(items.size, shown.size)
            if (sisa > 0) moreBox.add(ghostBtn(
                "Tampilkan lebih banyak ($sisa lagi)", Icon.LAYERS) {
                limit += IpPickerLogic.PAGE_SIZE; render()
            }, 12f)
        }

        dlg = sheet("Pilih IP", {
            add(tv("IP hidup berdasarkan ping/latensi tercepat. " +
                "Pilih region untuk menyaring, ketuk IP untuk memakainya.",
                12.5f, Theme.MUTED), 4f)
            val search = inputField("Cari IP, nama, region…")
            search.addTextChangedListener(object : TextWatcher {
                private var pending: Runnable? = null
                override fun afterTextChanged(e: Editable?) {
                    pending?.let { handler.removeCallbacks(it) }
                    val r = Runnable {
                        query = e?.toString() ?: ""
                        limit = IpPickerLogic.PAGE_SIZE
                        try { render() } catch (err: Throwable) {
                            recordCrash("cari pemilih IP", err)
                        }
                    }
                    pending = r
                    handler.postDelayed(r, 250)
                }
                override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
            })
            add(search, 12f)
            chipsBox = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            add(chipsBox, 12f)
            countTv = tv("", 12f, Theme.MUTED, bold = true)
            add(countTv, 12f)
            listBox = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            add(listBox)
            moreBox = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            add(moreBox)
            render()
        }, null, ghostLabel = "Tutup")
    }

    /** Pakai IP/profil pilihan Beranda: tunnel nyala = pindah profil
     *  internal tanpa stop manual; mati = profil aktif berganti. */
    private fun pickProfileFromHome(prof: Profile) {
        Store.setActiveId(this, prof.id)
        val label = dispName(prof.name) + " • ping " +
            BatchTestLogic.latencyLabel(prof.lastLatencyMs) +
            if (prof.geo().known) " • " + prof.geo().label() else ""
        SocksVpnService.log("[PilihIP] " + label +
            if (SocksVpnService.runningFlag) " (pindah saat tunnel nyala)"
            else " (profil aktif, siap connect)")
        if (SocksVpnService.runningFlag) {
            toast("Pindah IP: $label")
            startTunnel()
            handler.postDelayed({ updateDashboard() }, 450)
        } else {
            toast("Profil aktif: $label — ketuk tombol connect")
            showPage(animate = false)
        }
    }

    private fun statusLabel(p: Profile?): String = when (p?.lastStatus) {
        1 -> "● Hidup ${BatchTestLogic.latencyLabel(p.lastLatencyMs)}"
        0 -> "● Mati"
        else -> "○ Belum diuji"
    }
    private fun statusColor(p: Profile?): Int = when (p?.lastStatus) {
        1 -> Theme.GREEN; 0 -> Theme.RED; else -> Theme.FAINT
    }

    private fun updateDashboard() {
        val state = SocksVpnService.state
        val running = SocksVpnService.runningFlag
        connectBtn?.mode = when {
            state.startsWith("Starting") -> 1
            running -> 2
            else -> 0
        }
        val p = Store.activeProfile(this)
        dashStatus?.text = when {
            state.startsWith("Running") -> "Terhubung"
            state.startsWith("Starting") -> "Menyambung…"
            state.startsWith("Kill") -> "Kill Switch Aktif"
            state.startsWith("Error") -> "Tunnel Error"
            else -> "Terputus"
        }
        dashSub?.text = when {
            state.startsWith("Running") -> "Lewat ${dispName(p?.name ?: "-")} • " +
                (if (p != null) dispHostPort(p.host, p.port) else "") +
                if (p != null && p.geo().known) " • ${p.geo().label()}" else ""
            state.startsWith("Kill") -> "Proxy putus, trafik diblokir agar tidak bocor"
            state.startsWith("Error") -> dispText(state.removePrefix("Error: "))
            else -> "Pilih profil, lalu ketuk tombol connect"
        }
        dashChip?.let {
            val (t, c) = statusChipText()
            it.text = t
            it.setTextColor(if (running) Color.WHITE else c)
            it.background = rounded(if (running) Theme.GREEN else
                Color.argb(38, Color.red(c), Color.green(c), Color.blue(c)),
                999f, this, Color.argb(90, Color.red(c), Color.green(c), Color.blue(c)), 1f)
        }
        shownUp = speedUp; shownDown = speedDown
        speedUpTv?.text = fmtSpeed(speedUp); speedDownTv?.text = fmtSpeed(speedDown)
        metaLatency?.text = if (p != null && p.lastLatencyMs >= 0)
            BatchTestLogic.latencyLabel(p.lastLatencyMs) else "—"
        metaExit?.text = p?.lastExitIp?.ifBlank { "—" }?.let { dispIp(it) } ?: "—"
        metaUptime?.text = if (running && SocksVpnService.startedAt > 0) {
            val s = (System.currentTimeMillis() - SocksVpnService.startedAt) / 1000
            if (s >= 3600) "${s / 3600}j ${(s % 3600) / 60}m" else "${s / 60}m ${s % 60}d"
        } else "—"
        metaConn?.text = "${SocksVpnService.connCount}"
        updateUsageTexts()
    }

    private fun animateSpeed(from: Float, to: Float, apply: (Float) -> Unit) {
        if (kotlin.math.abs(to - from) < 1f) { apply(to); return }
        ValueAnimator.ofFloat(from, to).apply {
            duration = 460
            addUpdateListener { apply(it.animatedValue as Float) }
            start()
        }
    }

    private fun onStartClicked() {
        val p = Store.activeProfile(this)
        if (p == null || p.host.isBlank()) {
            toast("Isi profil SOCKS5 dulu di tab Profil")
            selectTab(1); return
        }
        val consent = VpnService.prepare(this)
        if (consent != null) startActivityForResult(consent, 42) else startTunnel()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 77) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) saveCustomBackground(uri)
            return
        }
        if (requestCode == 42) {
            if (resultCode == RESULT_OK) startTunnel() else toast("Izin VPN ditolak")
        }
    }

    private fun startTunnel() {
        Store.markManualStart(this)
        SocksVpnService.manualStopFlag = false
        val i = Intent(this, SocksVpnService::class.java).setAction(SocksVpnService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        toast("Tunnel dimulai")
        handler.postDelayed({ updateDashboard() }, 350)
    }

    private fun stopTunnel() {
        // Flag final ditulis SEBELUM intent, agar reconnect yang sedang
        // tidur/probe langsung basi dan tidak menghidupkan lagi.
        Store.markManualStop(this)
        SocksVpnService.manualStopFlag = true
        SocksVpnService.runningFlag = false
        startService(Intent(this, SocksVpnService::class.java).setAction(SocksVpnService.ACTION_STOP))
        toast("Tunnel dihentikan")
        updateDashboard()
        handler.postDelayed({ updateDashboard() }, 350)
    }

    private fun statsLine(): String {
        val session = SocksVpnService.liveSessionTotals()
        val all = liveAllTotals()
        return "Status: ${SocksVpnService.state}\n" +
            "Kecepatan ↓ ${fmtSpeed(speedDown)}  ↑ ${fmtSpeed(speedUp)}\n" +
            "Sesi ini ↓ ${fmtBytes(session.down)}  ↑ ${fmtBytes(session.up)}  =  ${fmtBytes(session.total)}\n" +
            "Semua sesi ↓ ${fmtBytes(all.down)}  ↑ ${fmtBytes(all.up)}  =  ${fmtBytes(all.total)}\n" +
            "Koneksi TCP aktif: ${SocksVpnService.connCount}"
    }

    private fun updateStatsTexts() {
        val snap = Store.usage(this)
        val session = SocksVpnService.liveSessionTotals()
        val all = liveAllTotals()
        val now = System.currentTimeMillis()
        val offset = java.util.TimeZone.getDefault().getOffset(now).toLong()
        val today = UsageLogic.dayIndex(now, offset)
        val unflushed = UsageTotals(
            (session.down - SocksVpnService.flushedSessionDown.get()).coerceAtLeast(0),
            (session.up - SocksVpnService.flushedSessionUp.get()).coerceAtLeast(0))
        fun period(n: Int) = UsageLogic.aggregateDays(snap.days, today, n) + unflushed
        val sessionSec = if (SocksVpnService.sessionStartedAt > 0 && SocksVpnService.runningFlag)
            (now - SocksVpnService.sessionStartedAt) / 1000 else 0L
        statSessionTv?.text =
            "Download  ${fmtBytes(session.down)}\n" +
            "Upload  ${fmtBytes(session.up)}\n" +
            "Total  ${fmtBytes(session.total)}\n" +
            "Lama sesi  ${UsageLogic.fmtDuration(sessionSec)}\n" +
            "Rata-rata  ${fmtSpeed(UsageLogic.avgBps(session.total, sessionSec).toFloat())}\n" +
            "Puncak ↓ ${fmtSpeed(SocksVpnService.peakSessionDownBps.toFloat())}  " +
            "↑ ${fmtSpeed(SocksVpnService.peakSessionUpBps.toFloat())}"
        statAllTv?.text =
            "Download  ${fmtBytes(all.down)}\n" +
            "Upload  ${fmtBytes(all.up)}\n" +
            "Total  ${fmtBytes(all.total)}\n" +
            "Jumlah sesi  ${snap.sessionCount}\n" +
            "Total uptime  ${UsageLogic.fmtDuration(snap.totalUptimeSec + sessionSec)}\n" +
            "Puncak ↓ ${fmtSpeed(maxOf(snap.peakDownBps, SocksVpnService.peakSessionDownBps).toFloat())}  " +
            "↑ ${fmtSpeed(maxOf(snap.peakUpBps, SocksVpnService.peakSessionUpBps).toFloat())}"
        val todayT = period(1); val weekT = period(7); val monthT = period(30)
        statPeriodTv?.text =
            "Hari ini  ↓ ${fmtBytes(todayT.down)}  ↑ ${fmtBytes(todayT.up)}  =  ${fmtBytes(todayT.total)}\n" +
            "7 hari terakhir  ↓ ${fmtBytes(weekT.down)}  ↑ ${fmtBytes(weekT.up)}  =  ${fmtBytes(weekT.total)}\n" +
            "30 hari terakhir  ↓ ${fmtBytes(monthT.down)}  ↑ ${fmtBytes(monthT.up)}  =  ${fmtBytes(monthT.total)}"
    }

    // ---------- Profil ----------

    private fun pageProfiles(): View = scrollPage {
        // Menu Profil v4: sedikit menu utama. Filter/sort/region/import/
        // export/hapus mati masuk menu "Kelola", aksi per profil di •••.
        pageHeader(this, "", "Profil", "Server SOCKS5 yang tersedia.")
        val searchRow = row().apply {
            background = rounded(Theme.INPUT, 14f, this@MainActivity, Theme.STROKE, 1f)
            setPadding(dp(14f), dp(1f), dp(8f), dp(1f))
        }
        searchRow.addView(IconView(this@MainActivity, Icon.SEARCH, Theme.FAINT).apply {
            layoutParams = LinearLayout.LayoutParams(dp(19f), dp(19f))
        })
        val search = EditText(this@MainActivity).apply {
            hint = "Cari nama, host, region…"
            setText(profileQuery)
            setSelection(text.length)
            setTextColor(Theme.TEXT); setHintTextColor(Theme.FAINT); textSize = 14f
            background = null
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setSingleLine(true)
            addTextChangedListener(object : TextWatcher {
                private var pending: Runnable? = null
                override fun afterTextChanged(e: Editable?) {
                    profileQuery = e?.toString() ?: ""
                    profileRenderLimit = 80
                    pending?.let { handler.removeCallbacks(it) }
                    val r = Runnable { if (tab == 1) renderProfiles(animate = false) }
                    pending = r
                    handler.postDelayed(r, 250) // debounce: tidak render tiap ketikan
                }
                override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, n: Int) {}
                override fun onTextChanged(c: CharSequence?, a: Int, b: Int, n: Int) {}
            })
        }
        searchRow.addView(search)
        add(searchRow, 18f)
        val actions = row()
        actions.addView(primaryBtn("Tambah", Icon.PLUS) {
            editProfile(Profile(name = "Profil Baru"))
        }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        actions.addView(spacer(10f))
        actions.addView(ghostBtn("Batch Import", Icon.PASTE) { batchImportDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        actions.addView(spacer(10f))
        actions.addView(ghostBtn("Kelola", Icon.GRID) { profileManageMenu() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        add(actions, 14f)
        profileSortKey = Store.profileSortKey(this@MainActivity)
        val sortRow = row()
        sortRow.addView(ghostBtn("Urutkan: " + ProfileSortLogic.label(profileSortKey),
            Icon.GRID) { profileSortMenu() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        sortRow.addView(spacer(10f))
        sortRow.addView(ghostBtn("Filter: " + filterLabel(),
            Icon.SEARCH) { profileFilterMenu() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        add(sortRow, 10f)
        add(ghostBtn("Mode List: " + AppearanceLogic.listLabel(
            Store.listMode(this@MainActivity)), Icon.GRID) { listModeMenu() }, 10f)
        profileCountTv = tv("", 12.5f, Theme.MUTED)
        add(profileCountTv!!, 18f)
        profileListBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        add(profileListBox!!, 10f)
        renderProfiles(animate = false)
    }

    /** Menu Kelola: semua menu sekunder profil dalam satu tempat. */
    private fun profileManageMenu() {
        val all = Store.profiles(this)
        val dead = all.count { it.lastStatus == 0 }
        val alive = all.count { it.lastStatus == 1 }
        sheet("Kelola profil", {
            add(menuRow("Urutkan list profil",
                ProfileSortLogic.label(Store.profileSortKey(this@MainActivity))) {
                profileSortMenu() }, 8f)
            add(menuRow("Filter status & region", filterLabel()) {
                profileFilterMenu() }, 10f)
            add(menuRow("Mode list profil",
                AppearanceLogic.listLabel(Store.listMode(this@MainActivity))) {
                listModeMenu() }, 10f)
            add(menuRow("Uji semua profil", "${all.count { it.host.isNotBlank() }} profil") { selectTab(2); handler.postDelayed({ if (tab == 2 && !batchRunning) startBatchTest() }, 400) }, 10f)
            add(menuRow("Import dari clipboard", "Batch atau JSON") { importFromClipboard() }, 10f)
            add(menuRow("Import manual / JSON", "Tempel teks") { importManualDialog() }, 10f)
            add(menuRow("Export semua (JSON)", "${all.size} profil") {
                copyClipboard(Store.exportJson(this@MainActivity)); toast("JSON semua profil disalin")
            }, 10f)
            add(menuRow("Export profil hidup", "$alive profil") { exportAliveMenu(alive) }, 10f)
            add(menuRow("Hapus profil mati", "$dead profil", danger = dead > 0) {
                if (dead == 0) toast("Tidak ada profil mati") else deleteDeadFromProfiles(dead)
            }, 10f)
        }, null, ghostLabel = "Tutup")
    }

    private fun menuRow(title: String, sub: String, danger: Boolean = false,
                        selected: Boolean = false,
                        click: () -> Unit): LinearLayout {
        val r = row().apply {
            background = if (selected) rounded(
                Color.argb(52, Color.red(Theme.ACCENT), Color.green(Theme.ACCENT),
                    Color.blue(Theme.ACCENT)), 14f, this@MainActivity, Theme.ACCENT, 2f)
            else cardBg(this@MainActivity, 14f, Theme.CARD_SOFT)
            setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
            isClickable = true
            setOnClickListener { safeClick(title) { click() } }
            pressFeedback(0.97f)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(tv(AppearanceLogic.choiceLabel(title, selected), 14f,
            if (danger) Theme.RED else if (selected) Theme.ACCENT else Theme.TEXT, bold = true))
        if (sub.isNotBlank()) col.addView(tv(sub, 12f, Theme.MUTED))
        r.addView(col)
        if (selected) {
            val check = FrameLayout(this).apply {
                background = circle(Theme.ACCENT)
                layoutParams = LinearLayout.LayoutParams(dp(26f), dp(26f))
            }
            check.addView(IconView(this, Icon.CHECK, Color.WHITE).apply {
                layoutParams = FrameLayout.LayoutParams(dp(16f), dp(16f), Gravity.CENTER)
            })
            r.addView(check)
        } else r.addView(tv("›", 20f, Theme.FAINT, bold = true))
        return r
    }

    private fun filterLabel(): String {
        val f = listOf("Semua", "Hidup", "Mati", "Belum diuji")[profileFilter]
        val reg = if (profileRegionFilter.isBlank()) "" else " • $profileRegionFilter"
        return "$f$reg"
    }

    private fun filterSortLabel(): String =
        filterLabel() + " • urut " + ProfileSortLogic.label(profileSortKey)

    /** Menu urutan list profil: 9 pilihan, persisten. */
    private fun profileSortMenu() {
        profileSortKey = Store.profileSortKey(this)
        sheet("Urutkan list profil", {
            ProfileSortLogic.options.forEachIndexed { i, opt ->
                add(menuRow(opt.label, opt.sub, selected = profileSortKey == opt.key) {
                    profileSortKey = opt.key
                    Store.setProfileSortKey(this@MainActivity, opt.key)
                    profileRenderLimit = 80
                    toast("Urutan: " + opt.label)
                    showPage(animate = false)
                }, if (i == 0) 8f else 10f)
            }
        }, null, ghostLabel = "Tutup")
    }

    /** Menu filter status + region. */
    private fun profileFilterMenu() {
        sheet("Filter profil", {
            add(tv("STATUS", 11f, Theme.MUTED, bold = true, spacing = 0.08f), 8f)
            val filters = listOf("Semua", "Hidup", "Mati", "Belum diuji")
            filters.forEachIndexed { i, label ->
                add(menuRow(label, "", selected = profileFilter == i) {
                    profileFilter = i; profileRenderLimit = 80
                    toast("Filter: $label")
                    showPage(animate = false)
                }, 8f)
            }
            val regions = BatchTestLogic.regionCountries(
                Store.profiles(this@MainActivity).map { it.regionCountry })
            add(tv("REGION", 11f, Theme.MUTED, bold = true, spacing = 0.08f), 18f)
            if (regions.isEmpty()) {
                add(tv("Belum ada region terdeteksi — jalankan Uji Semua dulu.",
                    12.5f, Theme.MUTED), 8f)
            } else {
                add(menuRow("Semua region", "", selected = profileRegionFilter.isEmpty()) {
                    profileRegionFilter = ""; profileRenderLimit = 80
                    showPage(animate = false)
                }, 8f)
                regions.forEach { country ->
                    val sample = Store.profiles(this@MainActivity)
                        .firstOrNull { it.regionCountry == country }
                    val label = (sample?.geo()?.label() ?: country)
                    add(menuRow(label, "", selected = profileRegionFilter == country) {
                        profileRegionFilter = country; profileRenderLimit = 80
                        showPage(animate = false)
                    }, 8f)
                }
            }
        }, null, ghostLabel = "Tutup")
    }

    private fun exportAliveMenu(alive: Int) {
        if (alive == 0) { toast("Belum ada profil hidup — uji dulu"); return }
        sheet("Export profil hidup", {
            add(tv("$alive profil hidup terurut tercepat.", 13f, Theme.MUTED), 4f)
            add(menuRow("Salin URI hidup (batch)", "Siap paste lagi") {
                copyClipboard(Store.exportAliveUris(this@MainActivity))
                toast("URI $alive profil hidup disalin")
            }, 12f)
            add(menuRow("Salin JSON hidup", "Format JSON") {
                copyClipboard(Store.exportAliveJson(this@MainActivity))
                toast("JSON $alive profil hidup disalin")
            }, 10f)
        }, null, ghostLabel = "Tutup")
    }

    private fun deleteDeadFromProfiles(dead: Int) {
        confirmSheet("Hapus profil mati?",
            "$dead profil berstatus mati akan dihapus permanen. Profil hidup dan belum diuji tetap aman.",
            "Hapus $dead Profil") {
            val l = Store.profiles(this@MainActivity)
            l.removeAll { it.lastStatus == 0 }
            if (l.isEmpty()) l.add(Profile(name = "Profil Utama"))
            Store.saveProfiles(this@MainActivity, l)
            if (l.none { it.id == Store.activeId(this@MainActivity) })
                Store.setActiveId(this@MainActivity, l.first().id)
            toast("$dead profil mati dihapus")
            renderProfiles(animate = false)
        }
    }

    private fun profileItemMenu(p: Profile) {
        sheet(dispName(p.name.ifBlank { p.host }), {
            add(menuRow("Uji profil ini", "Latensi, exit IP, region, UDP") { testSingleProfile(p) }, 8f)
            add(menuRow("Edit profil", dispHostPort(p.host, p.port)) { editProfile(p) }, 10f)
            add(menuRow("Salin URI", "socks5://…") {
                copyClipboard(p.toUri()); toast("URI disalin")
            }, 10f)
            add(menuRow("Duplikat profil", "Buat salinan") {
                val l = Store.profiles(this@MainActivity)
                val nowDup = System.currentTimeMillis()
                l.add(p.copy(id = UUID.randomUUID().toString(),
                    name = p.name + " (salinan)", createdAt = nowDup, updatedAt = nowDup))
                Store.saveProfiles(this@MainActivity, l)
                toast("Profil diduplikat"); renderProfiles(animate = false)
            }, 10f)
            add(menuRow("Hapus profil", "Permanen", danger = true) {
                confirmSheet("Hapus profil?",
                    "\"${dispName(p.name)}\" (${dispHostPort(p.host, p.port)}) akan dihapus permanen.", "Hapus") {
                    val l = Store.profiles(this@MainActivity)
                    l.removeAll { it.id == p.id }
                    if (l.isEmpty()) l.add(Profile(name = "Profil Utama"))
                    Store.saveProfiles(this@MainActivity, l)
                    toast("Profil dihapus"); renderProfiles(animate = false)
                }
            }, 10f)
        }, null, ghostLabel = "Tutup")
    }

    private fun filteredProfiles(): List<Profile> {
        val q = profileQuery.trim().lowercase()
        var list = Store.profiles(this).filter { p ->
            (q.isEmpty() || p.name.lowercase().contains(q) || p.host.lowercase().contains(q) ||
                p.port.toString().contains(q) || p.user.lowercase().contains(q) ||
                p.regionCountry.lowercase().contains(q) ||
                p.regionCountryCode.lowercase().contains(q) ||
                p.regionCity.lowercase().contains(q) ||
                p.regionIsp.lowercase().contains(q) ||
                p.lastExitIp.contains(q)) &&
            (profileRegionFilter.isEmpty() || p.regionCountry == profileRegionFilter) &&
            when (profileFilter) {
                1 -> p.lastStatus == 1
                2 -> p.lastStatus == 0
                3 -> p.lastStatus == -1
                else -> true
            }
        }
        list = ProfileSortLogic.sort(list, profileSortKey)
        return list
    }

    /** Pengaturan mode list profil: Standar / Ringkas / Detail / Petak. */
    private fun listModeMenu() {
        val current = Store.listMode(this)
        sheet("Mode list profil", {
            AppearanceLogic.listOptions.forEachIndexed { i, (key, label) ->
                val sub = when (key) {
                    AppearanceLogic.LIST_GRID -> "Petak 2 kolom, ringkas"
                    AppearanceLogic.LIST_COMPACT -> "Baris padat, banyak muat"
                    AppearanceLogic.LIST_DETAIL -> "Kartu lengkap region/ISP/exit/UDP"
                    else -> "Kartu nyaman standar"
                }
                add(menuRow(label, sub, selected = current == key) {
                    Store.setListMode(this@MainActivity, key)
                    toast("Mode list: $label")
                    showPage(animate = false)
                }, if (i == 0) 8f else 10f)
            }
        }, null, ghostLabel = "Tutup")
    }

    private fun profileUseButton(p: Profile, isActive: Boolean): View =
        if (isActive) primaryBtn(
            if (SocksVpnService.runningFlag) "Terhubung" else "Connect", Icon.POWER) {
            if (SocksVpnService.runningFlag) stopTunnel() else onStartClicked()
        } else ghostBtn("Pakai profil ini", Icon.CHECK) {
            Store.setActiveId(this, p.id)
            toast("Profil aktif: ${dispName(p.name)}")
            renderProfiles(animate = false)
        }

    /** Kartu profil sesuai mode list. Aksi Pakai/Connect + ••• selalu ada. */
    private fun profileCardView(p: Profile, isActive: Boolean, mode: String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(
                if (isActive) Color.argb(52, Color.red(Theme.ACCENT),
                    Color.green(Theme.ACCENT), Color.blue(Theme.ACCENT)) else Theme.CARD,
                16f, this@MainActivity, if (isActive) Theme.ACCENT else Theme.STROKE,
                if (isActive) 2f else 1f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            isClickable = true
            setOnClickListener { profileItemMenu(p) }
            pressFeedback(0.98f)
        }
        val g = p.geo()
        if (mode == AppearanceLogic.LIST_COMPACT) {
            val head = row()
            head.addView(avatarView(dispName(p.name), p.lastStatus, 30f))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { leftMargin = dp(10f) }
            }
            col.addView(tv((if (isActive) "✓ " else "") + dispName(p.name.ifBlank { p.host }),
                13.5f, Theme.TEXT, bold = true).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            col.addView(mono(dispHostPort(p.host, p.port) + "  •  ${statusLabel(p)}" +
                if (g.known) "  •  ${g.label()}" else "", 11f, Theme.MUTED).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            head.addView(col)
            head.addView(tv("•••", 16f, Theme.MUTED, bold = true).apply {
                setPadding(dp(10f), dp(6f), dp(2f), dp(6f))
                isClickable = true; setOnClickListener { profileItemMenu(p) }
                pressFeedback(0.9f)
            })
            c.addView(head)
            return c
        }
        val head = row()
        head.addView(avatarView(dispName(p.name), p.lastStatus,
            if (mode == AppearanceLogic.LIST_GRID) 34f else 38f))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(12f) }
        }
        val nameRow = row()
        nameRow.addView(tv(dispName(p.name.ifBlank { p.host }), 14.5f, Theme.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (isActive) nameRow.addView(chip("✓ Aktif", Theme.ACCENT, filled = true))
        col.addView(nameRow)
        col.addView(mono(dispHostPort(p.host, p.port) +
            if (p.user.isNotEmpty()) "  •  ${p.user}" else "").apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val meta = StringBuilder(statusLabel(p))
        if (g.known) meta.append("  •  ").append(g.label())
        if (p.udpSupported == 1) meta.append("  •  UDP")
        col.addView(tv(meta.toString(), 12f,
            if (p.lastStatus == 1) Theme.MUTED else statusColor(p)).apply {
            maxLines = if (mode == AppearanceLogic.LIST_GRID) 2 else 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (mode == AppearanceLogic.LIST_DETAIL) {
            if (g.known && g.isp.isNotBlank()) col.addView(tv("ISP: ${g.isp}", 11.5f, Theme.FAINT))
            if (p.lastExitIp.isNotBlank()) col.addView(mono("exit " + dispIp(p.lastExitIp), 11f, Theme.FAINT))
            if (p.udpSupported >= 0) col.addView(tv(BatchTestLogic.udpLabel(p.udpSupported), 11.5f, Theme.FAINT))
            col.addView(tv("Terakhir diupdate: " +
                if (p.updatedAt > 0) timeAgo(p.updatedAt) else "—", 11.5f, Theme.FAINT))
        } else if (g.known && g.isp.isNotBlank() && mode != AppearanceLogic.LIST_GRID) {
            col.addView(tv(g.isp, 11.5f, Theme.FAINT).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        head.addView(col)
        head.addView(tv("•••", 16f, Theme.MUTED, bold = true).apply {
            setPadding(dp(10f), dp(6f), dp(2f), dp(6f))
            isClickable = true; setOnClickListener { profileItemMenu(p) }
            pressFeedback(0.9f)
        })
        c.addView(head)
        val btn = profileUseButton(p, isActive)
        btn.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(12f) }
        c.addView(btn)
        return c
    }

    private fun renderProfiles(animate: Boolean) {
        val box = profileListBox ?: return
        try {
            box.removeAllViews()
            val all = Store.profiles(this)
            val list = filteredProfiles()
            val alive = all.count { it.lastStatus == 1 }
            profileCountTv?.text = "${list.size} dari ${all.size} profil • $alive hidup • " +
                filterSortLabel()
            if (list.isEmpty()) {
                val empty = card().apply { gravity = Gravity.CENTER_HORIZONTAL }
                empty.add(tv("Tidak ada profil cocok", 15f, Theme.TEXT, bold = true)
                    .apply { gravity = Gravity.CENTER }, 6f)
                empty.add(tv("Ubah pencarian/filter, atau batch import server baru.",
                    13f, Theme.MUTED).apply { gravity = Gravity.CENTER }, 4f)
                box.add(empty)
                return
            }
            val activeId = Store.activeId(this)
            // Batasi kartu yang dibuat sekaligus: ratusan profil tidak
            // membekukan UI. Sisanya lewat tombol tampilkan lebih banyak.
            val shown = list.take(profileRenderLimit)
            val mode = Store.listMode(this)
            profileCountTv?.text = "${list.size} dari ${all.size} profil • $alive hidup • " +
                filterSortLabel() + " • mode " + AppearanceLogic.listLabel(mode)
            if (mode == AppearanceLogic.LIST_GRID) {
                var idx = 0
                while (idx < shown.size) {
                    val r = row().apply { gravity = Gravity.TOP }
                    val left = profileCardView(shown[idx], shown[idx].id == activeId, mode)
                    left.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    r.addView(left)
                    r.addView(spacer(10f))
                    if (idx + 1 < shown.size) {
                        val right = profileCardView(shown[idx + 1], shown[idx + 1].id == activeId, mode)
                        right.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        r.addView(right)
                    } else {
                        r.addView(View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                        })
                    }
                    box.add(r, if (idx == 0) 0f else 10f)
                    idx += 2
                }
            } else {
                shown.forEachIndexed { i, p ->
                    box.add(profileCardView(p, p.id == activeId, mode),
                        if (i == 0) 0f else if (mode == AppearanceLogic.LIST_COMPACT) 7f else 10f)
                }
            }
            if (list.size > shown.size) {
                box.add(ghostBtn("Tampilkan lebih banyak (${list.size - shown.size} lagi)") {
                    profileRenderLimit += CrashLogic.RENDER_STEP
                    renderProfiles(animate = false)
                }, 12f)
            }
        } catch (e: Exception) {
            SocksVpnService.log("[UI] render profil gagal: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun timeAgo(ts: Long): String {
        val s = (System.currentTimeMillis() - ts) / 1000
        return when {
            s < 60 -> "baru saja"
            s < 3600 -> "${s / 60} mnt lalu"
            s < 86400 -> "${s / 3600} jam lalu"
            else -> "${s / 86400} hari lalu"
        }
    }

    private fun importFromClipboard() {
        val text = clipboardText()
        if (text.isBlank()) { toast("Clipboard kosong"); return }
        if (text.trim().startsWith("[") || text.trim().startsWith("{")) {
            val n = Store.importText(this, text)
            toast(if (n > 0) "Import $n profil berhasil" else "Clipboard tidak berisi JSON profil valid")
            if (n > 0) renderProfiles(animate = true)
        } else {
            val report = Store.batchImport(this, text)
            renderProfiles(animate = true)
            showBatchReport(report)
        }
    }

    private fun importManualDialog() {
        lateinit var input: EditText
        sheet("Import manual", {
            add(tv("Tempel batch SOCKS5 atau JSON profil. Batch mendukung 4 format dan pemisah enter/koma/titik/spasi/|.",
                13f, Theme.MUTED), 4f)
            input = inputField("sock5s://ip:port\nip:port\nsock5s://ip:port@username:pw\nip:port@username:pw\natau JSON",
                monoFont = true, multiline = true)
            add(input, 12f)
        }, "Import", {
            val text = input.text.toString()
            if (text.trim().startsWith("[") || text.trim().startsWith("{")) {
                val n = Store.importText(this, text)
                toast(if (n > 0) "Import $n profil berhasil" else "Format tidak dikenali")
                if (n > 0) renderProfiles(animate = true)
            } else {
                val report = Store.batchImport(this, text)
                renderProfiles(animate = true)
                showBatchReport(report)
            }
            true
        })
    }

    private fun batchImportDialog() {
        lateinit var input: EditText
        sheet("Batch Import SOCKS5", {
            add(tv("Paste banyak server sekaligus. Semua type support pemisah enter, koma, titik, spasi, atau |.",
                13.5f, Theme.MUTED), 4f)
            val fmt = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(Theme.INPUT, 18f, this@MainActivity, Theme.STROKE, 1f)
                setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
            }
            fmt.addView(tv("4 FORMAT", 10.5f, Theme.ACCENT2, bold = true, spacing = 0.16f))
            fmt.addView(mono("sock5s://ip:port\nip:port\nsock5s://ip:port@username:pw\nip:port@username:pw",
                13f, Theme.TEXT))
            add(fmt, 12f)
            val seps = row()
            listOf("enter", "koma", "titik", "spasi", "|").forEachIndexed { i, s ->
                if (i > 0) seps.addView(spacer(7f))
                seps.addView(chip(s, Theme.ACCENT2))
            }
            add(seps, 12f)
            input = inputField("1.2.3.4:1080\n5.6.7.8:1080\n9.9.9.9:1080@user:pass",
                monoFont = true, multiline = true)
            input.minLines = 7
            add(input, 12f)
            add(ghostBtn("Paste dari clipboard", Icon.PASTE) {
                val text = clipboardText()
                input.setText(text)
                toast(if (text.isBlank()) "Clipboard kosong" else "Clipboard ditempel — cek lalu Import Semua")
            }, 12f)
        }, "Import Semua", {
            val report = Store.batchImport(this, input.text.toString())
            if (tab == 1) renderProfiles(animate = true)
            showBatchReport(report)
            true
        })
    }

    private fun showBatchReport(report: Store.BatchImportReport) {
        sheet("Hasil Batch Import", {
            val summary = row()
            summary.addView(chip("✓ ${report.added} berhasil", Theme.GREEN, filled = true))
            summary.addView(spacer(8f))
            summary.addView(chip("${report.duplicates.size} duplikat", Theme.AMBER))
            summary.addView(spacer(8f))
            summary.addView(chip("${report.failures.size} gagal", Theme.RED))
            add(summary, 6f)
            if (report.duplicates.isNotEmpty()) {
                add(tv("Duplikat dilewati (host:port+username sudah ada)", 13f, Theme.TEXT, bold = true), 16f)
                report.duplicates.take(CrashLogic.POPUP_MAX_ROWS)
                    .forEach { add(mono("•  ${dispText(it)}"), 5f) }
            }
            if (report.failures.isNotEmpty()) {
                add(tv("Baris gagal", 13f, Theme.TEXT, bold = true), 16f)
                report.failures.take(CrashLogic.POPUP_MAX_ROWS)
                    .forEach { add(mono("•  ${dispText(it.raw)}\n    ${dispText(it.reason)}", 12f, Theme.RED), 5f) }
            }
            if (report.added > 0) {
                add(tv("Profil baru sudah masuk list. Jalankan Uji Semua untuk cari yang tercepat.",
                    13f, Theme.MUTED), 16f)
            }
        }, "Uji Semua", { selectTab(2); true }, ghostLabel = "Tutup")
    }

    private fun editProfile(p: Profile) {
        val isNew = Store.profiles(this).none { it.id == p.id }
        lateinit var nameF: EditText; lateinit var hostF: EditText; lateinit var portF: EditText
        lateinit var userF: EditText; lateinit var passF: EditText
        val shownName = dispName(p.name)
        val shownHost = dispHost(p.host)
        sheet(if (isNew) "Profil baru" else "Edit profil", {
            nameF = inputField("mis. Server SG 01", shownName)
            fieldLabel(this, "NAMA PROFIL", nameF, 6f)
            hostF = inputField("ip atau hostname", shownHost, monoFont = true)
            fieldLabel(this, "HOST SOCKS5", hostF)
            portF = inputField("1080", p.port.toString(), monoFont = true, number = true)
            fieldLabel(this, "PORT", portF)
            userF = inputField("opsional", p.user, monoFont = true)
            fieldLabel(this, "USERNAME", userF)
            passF = inputField("opsional", p.pass, monoFont = true, password = true)
            fieldLabel(this, "PASSWORD", passF)
        }, "Simpan", {
            val port = portF.text.toString().toIntOrNull()
            // Sensor ON: field tampil tersensor; simpan tanpa ubah = data asli.
            val resolvedHost = LogLogic.resolveEdited(p.host, shownHost,
                hostF.text.toString().trim())
            val resolvedName = LogLogic.resolveEdited(p.name, shownName,
                nameF.text.toString())
            if (resolvedHost.isBlank() || port == null || port !in 1..65535) {
                toast("Host/port wajib valid"); return@sheet false
            }
            p.name = resolvedName.ifBlank { resolvedHost }
            p.host = resolvedHost; p.port = port
            p.user = userF.text.toString(); p.pass = passF.text.toString()
            p.touch()
            val list = Store.profiles(this)
            val idx = list.indexOfFirst { it.id == p.id }
            if (idx >= 0) list[idx] = p else list.add(p)
            Store.saveProfiles(this, list)
            if (Store.activeId(this).isEmpty()) Store.setActiveId(this, p.id)
            toast("Profil tersimpan")
            if (tab == 1) renderProfiles(animate = false) else showPage(animate = false)
            true
        })
    }

    // ---------- Uji Batch ----------

    private fun pageBatchTest(): View = scrollPage {
        pageHeader(this, "", "Uji", "Cek semua server: hidup/mati, latensi, region, UDP.")
        val hero = card(18f)
        val hr = row()
        val badge = FrameLayout(this@MainActivity).apply {
            background = rounded(Theme.CARD_SOFT, 12f, this@MainActivity, Theme.STROKE, 1f)
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f))
        }
        badge.addView(IconView(this@MainActivity, Icon.BOLT, Theme.ACCENT).apply {
            layoutParams = FrameLayout.LayoutParams(dp(22f), dp(22f), Gravity.CENTER)
        })
        hr.addView(badge)
        val hc = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(14f) }
        }
        val totalProfiles = Store.profiles(this@MainActivity).count { it.host.isNotBlank() }
        parallelChoice = Store.parallelChoice(this@MainActivity)
        hc.addView(tv("$totalProfiles profil siap diuji", 15.5f, Theme.TEXT, bold = true))
        hc.addView(tv("Paralel: " + ParallelLogic.label(parallelChoice),
            12f, Theme.MUTED))
        hr.addView(hc)
        hero.addView(hr)
        batchStageTv = tv(
            ParallelLogic.stageText(parallelChoice, batchStage, batchRunning),
            12.5f, Theme.MUTED, bold = true)
        hero.add(batchStageTv!!, 14f)
        hero.add(tv("PILIHAN PARALEL", 11f, Theme.MUTED, bold = true, spacing = 0.08f), 16f)
        val parRow = row()
        ParallelLogic.options.forEachIndexed { i, n ->
            if (i > 0) parRow.addView(spacer(8f))
            parRow.addView(choiceChip("$n×", parallelChoice == n) { chooseParallel(n) })
        }
        hero.add(parRow, 9f)
        batchProgress = ModernProgress(this@MainActivity)
        hero.add(batchProgress!!, 18f)
        batchCountTv = tv(if (batchTotal > 0) "$batchDone / $batchTotal selesai • ${BatchTestLogic.progressPercent(batchDone, batchTotal)}%"
            else "Belum diuji pada sesi ini", 12.5f, Theme.MUTED, bold = true)
        hero.add(batchCountTv!!, 9f)
        batchProgress?.fraction = BatchTestLogic.progressFraction(batchDone, batchTotal)
        batchActionBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        hero.add(batchActionBox!!, 14f)
        add(hero, 20f)
        hero.enterAnim(0)
        renderBatchActions()

        batchSummaryBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        add(batchSummaryBox!!, 16f)
        renderBatchSummary()

        handlerSection(this)
        speedTestSection(this)

        sectionHeader(this, Icon.GAUGE, "Hasil uji",
            "Hidup terurut latensi tercepat, lengkap region + exit IP + UDP. " +
                "Ketuk Pakai untuk menjadikannya profil aktif.", top = 24f)
        batchListBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        add(batchListBox!!, 14f)
        renderBatchResults(animate = true)
    }

    private fun chooseParallel(choice: Int) {
        parallelChoice = ParallelLogic.sanitize(choice)
        Store.setParallelChoice(this, parallelChoice)
        toast("Paralel: " + ParallelLogic.label(parallelChoice) +
            if (batchRunning) " (berlaku uji berikutnya)" else "")
        if (tab == 2) showPage(animate = false)
    }

    private fun renderBatchActions() {
        val box = batchActionBox ?: return
        box.removeAllViews()
        if (batchRunning) {
            box.add(primaryBtn("Batalkan Uji", Icon.STOP) { cancelBatchTest() })
            box.add(tv("Menguji " + ParallelLogic.label(parallelChoice) +
                " (aktif $batchStage)… hasil masuk bertahap.",
                12.5f, Theme.MUTED).apply { gravity = Gravity.CENTER }, 10f)
        } else {
            val r = row()
            r.addView(primaryBtn("Uji Semua", Icon.BOLT) { startBatchTest() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val fastest = BatchTestLogic.fastest(batchResults)
            if (fastest != null) {
                r.addView(spacer(10f))
                r.addView(ghostBtn("Pakai Tercepat", Icon.POWER) { useFastest() }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
            }
            box.add(r)
            val deadNow = Store.profiles(this).count { it.lastStatus == 0 }
            if (deadNow > 0) {
                box.add(ghostBtn("Hapus IP Mati (Batch) — $deadNow profil", Icon.TRASH) {
                    deleteDeadBatch()
                }, 10f)
            }
            val fastest2 = BatchTestLogic.fastest(batchResults)
            if (fastest2 != null) {
                box.add(tv("Tercepat: ${dispName(fastest2.name)} • ${BatchTestLogic.latencyLabel(fastest2.latencyMs)}",
                    12.5f, Theme.GREEN, bold = true).apply { gravity = Gravity.CENTER }, 10f)
            }
        }
    }

    private fun renderBatchSummary() {
        val box = batchSummaryBox ?: return
        box.removeAllViews()
        if (batchResults.isEmpty()) return
        val s = BatchTestLogic.summarize(batchResults)
        val r = row()
        fun statCard(label: String, value: String, color: Int): LinearLayout {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                background = cardBg(this@MainActivity, 19f)
                setPadding(dp(7f), dp(11f), dp(7f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            c.addView(tv(value, 18f, color, bold = true).apply { gravity = Gravity.CENTER })
            c.add(tv(label, 10.5f, Theme.MUTED, bold = true, spacing = 0.06f)
                .apply { gravity = Gravity.CENTER }, 2f)
            return c
        }
        r.addView(statCard("HIDUP", "${s.alive}", Theme.GREEN))
        r.addView(spacer(10f))
        r.addView(statCard("MATI", "${s.dead}", Theme.RED))
        r.addView(spacer(10f))
        r.addView(statCard("TERCEPAT", if (s.fastestMs >= 0) BatchTestLogic.latencyLabel(s.fastestMs) else "—",
            Theme.ACCENT2))
        box.add(r)
        r.enterAnim(0)
    }

    private fun renderBatchResults(animate: Boolean) {
        val box = batchListBox ?: return
        box.removeAllViews()
        if (batchResults.isEmpty()) {
            val empty = card().apply { gravity = Gravity.CENTER_HORIZONTAL }
            empty.addView(IconView(this, Icon.GAUGE, Theme.FAINT).apply {
                layoutParams = LinearLayout.LayoutParams(dp(46f), dp(46f))
                    .apply { gravity = Gravity.CENTER_HORIZONTAL }
            })
            empty.add(tv(if (batchRunning) "Menguji profil…" else "Belum ada hasil uji",
                16f, Theme.TEXT, bold = true).apply { gravity = Gravity.CENTER }, 10f)
            empty.add(tv("Ketuk Uji Semua. Server mati/hidup dan latensinya tampil di sini terurut tercepat.",
                13f, Theme.MUTED).apply { gravity = Gravity.CENTER }, 4f)
            box.add(empty)
            if (animate) empty.enterAnim(0)
            return
        }
        val sortedAll = BatchTestLogic.sortResults(batchResults)
        val sorted = sortedAll.take(batchRenderLimit)
        val activeId = Store.activeId(this)
        sorted.forEachIndexed { i, r ->
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(
                    if (i == 0 && r.alive) Color.argb(40, 53, 196, 141) else Theme.CARD,
                    16f, this@MainActivity,
                    if (i == 0 && r.alive) Theme.ACCENT else Theme.STROKE, 1f)
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            }
            val head = row()
            // peringkat
            val rank = FrameLayout(this).apply {
                background = circle(if (r.alive) Theme.ACCENT else Theme.CARD_SOFT)
                layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f))
            }
            rank.addView(tv(if (r.alive) "${i + 1}" else "✕", 14.5f, if (r.alive) Color.WHITE else Theme.RED, bold = true).apply {
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(dp(38f), dp(38f))
            })
            head.addView(rank)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { leftMargin = dp(13f) }
            }
            val nameRow = row()
            nameRow.addView(tv(dispName(r.name), 15f, Theme.TEXT, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            if (r.profileId == activeId) nameRow.addView(chip("AKTIF", Theme.ACCENT2, filled = true))
            col.addView(nameRow)
            col.addView(mono(dispHostPort(r.host, r.port) +
                if (r.exitIp.isNotBlank()) "  •  exit ${dispIp(r.exitIp)}" else ""))
            if (r.alive) {
                val g = r.geo()
                col.addView(tv(
                    if (g.known) g.label() + if (g.isp.isNotBlank()) " • ${g.isp}" else ""
                    else "Region belum diketahui",
                    12f, if (g.known) Theme.TEXT else Theme.FAINT, bold = g.known))
            }
            if (!r.alive && r.error.isNotBlank()) {
                col.addView(tv(dispText(r.error), 11.5f, Theme.RED).apply { maxLines = 2 })
            }
            head.addView(col)
            head.addView(chip(
                if (r.alive) "● ${BatchTestLogic.latencyLabel(r.latencyMs)}" else "● Mati",
                if (r.alive) Theme.GREEN else Theme.RED))
            c.addView(head)
            if (r.alive && (r.udpSupported >= 0 || r.exitIp.isNotBlank())) {
                val bits = mutableListOf<String>()
                if (r.geo().known) bits.add(r.geo().chipLabel())
                bits.add(BatchTestLogic.udpLabel(r.udpSupported))
                if (r.exitIp.isNotBlank()) bits.add("exit " + dispIp(r.exitIp))
                c.add(tv(bits.joinToString("  •  "), 11.5f, Theme.FAINT), 8f)
            }
            if (r.alive) {
                val actions = row()
                if (r.profileId == activeId) {
                    actions.addView(primaryBtn(
                        if (SocksVpnService.runningFlag) "Terhubung" else "Connect Sekarang", Icon.POWER) {
                        if (SocksVpnService.runningFlag) stopTunnel() else onStartClicked()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                } else {
                    actions.addView(ghostBtn("Pakai Profil Ini", Icon.CHECK) {
                        Store.setActiveId(this@MainActivity, r.profileId)
                        toast("Profil aktif: ${dispName(r.name)}")
                        renderBatchResults(animate = false)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    actions.addView(spacer(10f))
                    actions.addView(primaryBtn("Pakai + Connect", Icon.POWER) {
                        Store.setActiveId(this@MainActivity, r.profileId)
                        onStartClicked()
                        handler.postDelayed({ renderBatchResults(animate = false) }, 400)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                }
                c.add(actions, 12f)
            }
            box.add(c, if (i == 0) 0f else 10f)
        }
        if (sortedAll.size > sorted.size) {
            box.add(ghostBtn("Tampilkan lebih banyak (${sortedAll.size - sorted.size} lagi)") {
                batchRenderLimit += CrashLogic.RENDER_STEP
                renderBatchResults(animate = false)
            }, 12f)
        }
    }

    private fun startBatchTest() {
        val profiles = Store.profiles(this).filter { it.host.isNotBlank() }
        if (profiles.isEmpty()) { toast("Belum ada profil untuk diuji"); return }
        if (batchRunning) return
        batchRunning = true
        batchCancelled.set(false)
        batchResults.clear()
        batchDone = 0
        batchTotal = profiles.size
        batchPersistPending = 0
        batchRenderLimit = 80
        parallelChoice = Store.parallelChoice(this)
        batchStage = ParallelLogic.initialStage(parallelChoice, profiles.size)
        lastBatchRenderAt = 0L
        batchStartAt = System.currentTimeMillis()
        batchFirstCoreAt = 0L
        batchEnrichPending.set(0)
        val session = batchSession.incrementAndGet()
        renderBatchActions(); renderBatchSummary(); renderBatchResults(animate = false)
        updateBatchProgress()
        // Akar lambat lama: satu worker mengerjakan inti + exit IP + geo +
        // UDP berurutan (timeout bertumpuk s/d ~30 dtk/profil), hasil baru
        // tampil setelah semua tahap. Sekarang inti (handshake+CONNECT)
        // paralel penuh dan streaming; exit IP/geo/UDP menyusul async di
        // pool terpisah tanpa memblokir hasil inti.
        SocksVpnService.log("[Uji] mulai n=${profiles.size} paralel=" +
            ParallelLogic.label(parallelChoice) +
            " (inti streaming, exit/region/UDP async)")
        val enrichPool = Executors.newFixedThreadPool(min(8, profiles.size))
        batchEnrichExecutor = enrichPool
        Thread({
            val taskFn: (Profile) -> TestResult = { p ->
                    if (batchCancelled.get())
                        TestResult(p.id, p.name, p.host, p.port, false, error = "Dibatalkan")
                    else testCore(p)
                }
            val resultFn: (TestResult) -> Unit = resultFn@ { result ->
                    if (session != batchSession.get()) return@resultFn
                    val now = System.currentTimeMillis()
                    if (batchFirstCoreAt == 0L) {
                        batchFirstCoreAt = now
                        SocksVpnService.log("[Uji] hasil inti pertama ${now - batchStartAt} ms")
                    }
                    if (result.alive && !batchCancelled.get()) {
                        batchEnrichPending.incrementAndGet()
                        val prof = profiles.firstOrNull { it.id == result.profileId }
                        if (prof != null) enrichPool.execute {
                            try {
                                val enriched = enrichResult(prof, result)
                                if (session == batchSession.get()) runOnUiThread {
                                    val idx = batchResults.indexOfFirst { it.profileId == enriched.profileId }
                                    if (idx >= 0) batchResults[idx] = enriched else batchResults.add(enriched)
                                    batchPersistPending++
                                    if (batchPersistPending >= 20) persistAllTestResults()
                                    scheduleBatchRender()
                                }
                            } finally {
                                if (batchEnrichPending.decrementAndGet() == 0 && !batchRunning) {
                                    SocksVpnService.log("[Uji] enrich (exit/geo/UDP) selesai " +
                                        "${System.currentTimeMillis() - batchStartAt} ms")
                                    persistAllTestResults()
                                }
                            }
                        } else batchEnrichPending.decrementAndGet()
                    }
                    runOnUiThread {
                        if (session != batchSession.get()) return@runOnUiThread
                        if (result.error != "Dibatalkan") {
                            if (batchResults.none { it.profileId == result.profileId }) {
                                batchResults.add(result)
                                while (batchResults.size > LogLogic.MAX_STORED_RESULTS)
                                    batchResults.removeAt(0)
                            }
                            batchPersistPending++
                            if (batchPersistPending >= 20) persistAllTestResults()
                        }
                        batchDone++
                        updateBatchProgress()
                        scheduleBatchRender()
                    }
            }
            batchStage = ParallelLogic.initialStage(parallelChoice, profiles.size)
            SocksVpnService.log("[Uji] paralel tetap $batchStage (pilihan ${parallelChoice}x)")
            BatchTestLogic.runParallel(profiles, parallelChoice,
                task = taskFn, onResult = resultFn)
            runOnUiThread {
                if (session != batchSession.get()) return@runOnUiThread
                batchDone = batchTotal
                updateBatchProgress()
                SocksVpnService.log("[Uji] inti selesai ${System.currentTimeMillis() - batchStartAt} ms, " +
                    "hidup=${batchResults.count { it.alive }}/${batchTotal}, enrich pending=${batchEnrichPending.get()}")
                finishBatchTest()
            }
        }).start()
    }

    /** Render hasil di-throttle: 48 hasil paralel tidak me-render list 48x. */
    private fun scheduleBatchRender() {
        val now = System.currentTimeMillis()
        if (now - lastBatchRenderAt >= 250) {
            lastBatchRenderAt = now
            renderBatchSummary()
            renderBatchResults(animate = false)
        } else if (!batchRenderPending) {
            batchRenderPending = true
            handler.postDelayed({
                batchRenderPending = false
                lastBatchRenderAt = System.currentTimeMillis()
                if (batchRunning) {
                    renderBatchSummary()
                    renderBatchResults(animate = false)
                }
            }, 260)
        }
    }

    private fun updateBatchProgress() {
        batchProgress?.fraction = BatchTestLogic.progressFraction(batchDone, batchTotal)
        batchCountTv?.text = "$batchDone / $batchTotal selesai • " +
            "${BatchTestLogic.progressPercent(batchDone, batchTotal)}%"
    }

    private fun finishBatchTest() {
        val wasCancelled = batchCancelled.get()
        batchRunning = false
        batchExecutor = null
        // Enrich pool dibiarkan menyelesaikan exit/geo/UDP; shutdown setelah antrean habis.
        batchEnrichExecutor?.shutdown(); batchEnrichExecutor = null
        persistAllTestResults()
        renderBatchActions(); renderBatchSummary(); renderBatchResults(animate = true)
        val s = BatchTestLogic.summarize(batchResults)
        val fastest = BatchTestLogic.fastest(batchResults)
        toast(when {
            wasCancelled -> "Uji dibatalkan: ${s.alive} hidup, ${s.dead} mati dari ${batchResults.size} teruji"
            fastest != null ->
                "Uji selesai: ${s.alive} hidup, ${s.dead} mati. Tercepat ${dispName(fastest.name)} " +
                    "${BatchTestLogic.latencyLabel(fastest.latencyMs)} ${fastest.geo().chipLabel()}"
            else -> "Uji selesai: semua ${s.dead} profil mati"
        })
        SocksVpnService.log("Uji batch: ${s.alive} hidup, ${s.dead} mati" +
            (fastest?.let { ", tercepat ${it.name} ${it.latencyMs} ms" } ?: ""))
        if (!wasCancelled && Store.getBool(this, "autoBestPing", false)) {
            applyBestPing("setelah uji batch")
        }
        // Popup hasil WAJIB: hidup/mati jelas, bukan cuma status di list.
        // Tunggu enrich region sebentar (maks ~8 dtk) agar region ikut tampil.
        showBatchResultPopupWhenReady(wasCancelled, attempts = 0)
    }

    private fun showBatchResultPopupWhenReady(wasCancelled: Boolean, attempts: Int) {
        if (batchResults.isEmpty()) return
        if (batchEnrichPending.get() > 0 && attempts < 16) {
            handler.postDelayed({
                showBatchResultPopupWhenReady(wasCancelled, attempts + 1)
            }, 500)
            return
        }
        persistAllTestResults()
        showBatchResultPopup(wasCancelled)
    }

    private fun showBatchResultPopup(wasCancelled: Boolean) {
        val sorted = BatchTestLogic.sortResults(batchResults)
        val alive = sorted.filter { it.alive }
        val dead = sorted.filter { !it.alive }
        val fastest = alive.firstOrNull()
        lateinit var dlg: Dialog
        dlg = sheet(if (wasCancelled) "Hasil Uji (dibatalkan)" else "Hasil Uji Batch", {
            add(tv("${alive.size} HIDUP  •  ${dead.size} MATI  •  ${sorted.size} TOTAL",
                15f, Theme.TEXT, bold = true), 6f)
            if (fastest != null) {
                add(tv("Tercepat: ${dispName(fastest.name)} • " +
                    BatchTestLogic.latencyLabel(fastest.latencyMs) +
                    (if (fastest.geo().known) " • " + fastest.geo().label() else ""),
                    12.5f, Theme.GREEN, bold = true), 4f)
            }
            val act = row()
            act.addView(primaryBtn("Pakai Tercepat", Icon.POWER) {
                if (fastest == null) toast("Tidak ada profil hidup")
                else { dlg.dismiss(); useFastest() }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            act.addView(spacer(10f))
            act.addView(ghostBtn("Hapus yang Mati", Icon.TRASH) {
                if (dead.isEmpty()) toast("Tidak ada yang mati")
                else { dlg.dismiss(); deleteDeadBatch() }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            add(act, 14f)
            add(tv("HIDUP (${alive.size})", 12f, Theme.GREEN, bold = true, spacing = 0.08f), 20f)
            if (alive.isEmpty()) {
                add(tv("Tidak ada yang hidup.", 13f, Theme.MUTED), 8f)
            } else {
                alive.take(CrashLogic.POPUP_MAX_ROWS).forEachIndexed { i, r ->
                    val region = if (r.geo().known) r.geo().label() else "Region belum diketahui"
                    add(menuRow("${i + 1}. ${dispName(r.name)} — ${BatchTestLogic.latencyLabel(r.latencyMs)}",
                        dispHostPort(r.host, r.port) + " • $region") {
                        Store.setActiveId(this@MainActivity, r.profileId)
                        toast("Profil aktif: ${dispName(r.name)}")
                    }, 8f)
                }
                if (alive.size > CrashLogic.POPUP_MAX_ROWS) add(tv("…dan ${alive.size - CrashLogic.POPUP_MAX_ROWS} hidup lagi di list hasil.",
                    12.5f, Theme.MUTED), 8f)
            }
            add(tv("MATI (${dead.size})", 12f, Theme.RED, bold = true, spacing = 0.08f), 20f)
            if (dead.isEmpty()) {
                add(tv("Tidak ada yang mati.", 13f, Theme.MUTED), 8f)
            } else {
                dead.take(CrashLogic.POPUP_MAX_ROWS).forEach { r ->
                    add(menuRow(dispName(r.name), dispHostPort(r.host, r.port) + " • " +
                        dispText(r.error.ifBlank { "Gagal terhubung" }), danger = true) {
                        toast("${dispName(r.name)}: ${dispText(r.error.ifBlank { "mati" })}")
                    }, 8f)
                }
                if (dead.size > CrashLogic.POPUP_MAX_ROWS) add(tv("…dan ${dead.size - CrashLogic.POPUP_MAX_ROWS} mati lagi di list hasil.",
                    12.5f, Theme.MUTED), 8f)
            }
        }, null, ghostLabel = "Tutup")
    }

    // ---------- Handler otomatis v3.4 ----------

    private fun handlerSection(parent: LinearLayout) {
        sectionHeader(parent, Icon.REFRESH, "Handler otomatis",
            "Ketuk ikon info untuk deskripsi tiap switch.", top = 24f)
        toggleRowCb(parent, Icon.SHIELD, "Sensor Semua IP",
            LogLogic.switchSpec("censorIp")?.desc ?: "",
            "censorIp", false, top = 12f) { v ->
            SocksVpnService.log("[SensorIP] switch " + if (v) "ON" else "OFF")
            toast("Sensor Semua IP: " + if (v) "ON — IP tersensor, aman pamer" else "OFF")
            handler.postDelayed({ if (tab == 2) showPage(animate = false) }, 350)
        }
        toggleRowCb(parent, Icon.BOLT, "Auto Gunakan Ping Terbaik",
            LogLogic.switchSpec("autoBestPing")?.desc ?: "",
            "autoBestPing", false, top = 10f) { v ->
            SocksVpnService.log("[AutoPing] switch " + if (v) "ON" else "OFF")
            if (v && batchResults.isNotEmpty()) applyBestPing("switch dinyalakan")
            else toast("Auto Gunakan Ping Terbaik: " + if (v) "ON — berlaku setelah uji batch" else "OFF")
            handler.postDelayed({ if (tab == 2) showPage(animate = false) }, 450)
        }
        toggleRowCb(parent, Icon.ROUTE, "Auto Pindah Ketika IP Lambat",
            LogLogic.switchSpec("autoSwitchSlow")?.desc ?: "",
            "autoSwitchSlow", false, top = 10f,
            extra = { box ->
                val threshold = Store.getInt(this@MainActivity, "slowThresholdMs", 350)
                box.add(tv("Ambang lambat", 14f, Theme.TEXT, bold = true), 16f)
                box.add(tv("Latensi di atas ambang ini 3 kali berturut dianggap IP lambat.",
                    12f, Theme.MUTED), 3f)
                val thRow = row()
                listOf(200, 350, 500, 800).forEachIndexed { i, ms ->
                    if (i > 0) thRow.addView(spacer(9f))
                    thRow.addView(choiceChip("$ms ms", threshold == ms) {
                        Store.setInt(this@MainActivity, "slowThresholdMs", ms)
                        toast("Ambang lambat: $ms ms")
                    })
                }
                box.add(thRow, 12f)
            }) { v ->
            SocksVpnService.log("[AutoPindah] switch " + if (v) "ON" else "OFF")
            toast("Auto Pindah Ketika IP Lambat: " + if (v) "ON" else "OFF")
            handler.postDelayed({ if (tab == 2) showPage(animate = false) }, 450)
        }
        parent.add(ghostBtn("Hasil Uji", Icon.LOG) { testResultsMenu() }, 12f)
    }

    /** Menu Hasil Uji: lihat hasil terakhir, hapus log hasil uji,
     *  hapus log koneksi. Hapus manual membersihkan tampilan + penyimpanan. */
    private fun testResultsMenu() {
        val s = BatchTestLogic.summarize(batchResults)
        lateinit var dlg: Dialog
        dlg = sheet("Hasil Uji", {
            add(tv(if (batchResults.isEmpty()) "Belum ada hasil uji pada sesi ini."
                else "${s.alive} hidup • ${s.dead} mati • ${s.total} total",
                13.5f, Theme.TEXT, bold = true), 6f)
            add(tv("Log koneksi menyimpan ${LogLogic.MAX_LOG_LINES} baris terakhir " +
                "(${SocksVpnService.logCount()} baris saat ini), yang lama auto dihapus.",
                12.5f, Theme.MUTED), 4f)
            add(menuRow("Lihat hasil terakhir", "Popup hidup/mati lengkap") {
                dlg.dismiss()
                if (batchResults.isEmpty()) toast("Belum ada hasil uji")
                else showBatchResultPopup(wasCancelled = false)
            }, 14f)
            add(menuRow("Hapus log hasil uji", "Bersihkan hasil uji + status uji profil",
                danger = true) {
                dlg.dismiss(); clearTestResultsLog()
            }, 10f)
            add(menuRow("Hapus log koneksi", "Bersihkan ${LogLogic.MAX_LOG_LINES} baris log",
                danger = true) {
                dlg.dismiss(); clearConnectionLog()
            }, 10f)
        }, null, ghostLabel = "Tutup")
    }

    private fun clearConnectionLog() {
        SocksVpnService.clearLogs()
        lastLogShown = ""
        logText?.text = "Belum ada log."
        toast("Log koneksi dihapus")
        if (tab == 2) showPage(animate = false)
    }

    private fun clearTestResultsLog() {
        if (batchRunning) { toast("Uji sedang berjalan, batalkan dulu"); return }
        batchResults.clear()
        batchDone = 0; batchTotal = 0
        val profiles = Store.profiles(this)
        var changed = false
        profiles.forEach { p ->
            if (p.lastStatus != -1 || p.lastExitIp.isNotEmpty()) {
                p.lastStatus = -1; p.lastLatencyMs = -1; p.lastExitIp = ""
                p.lastTestedAt = 0; p.udpSupported = -1; changed = true
            }
        }
        if (changed) Store.saveProfiles(this, profiles)
        SocksVpnService.log("[HasilUji] log hasil uji dihapus manual")
        toast("Log hasil uji dihapus")
        showPage(animate = false)
    }

    /** Hapus semua IP mati sekaligus dari menu Uji. */
    private fun deleteDeadBatch() {
        val profiles = Store.profiles(this)
        val plan = AutoLogic.planDeleteDead(profiles, Store.activeId(this))
        if (plan.removeIds.isEmpty()) { toast("Tidak ada IP mati"); return }
        confirmSheet("Hapus IP mati (batch)?",
            "${plan.removeIds.size} profil berstatus mati hasil uji akan dihapus permanen. " +
                "Profil hidup dan belum diuji tetap aman." +
                if (plan.keepIds.isEmpty()) " Semua profil mati — daftar akan diisi satu profil utama kosong." else "",
            "Hapus ${plan.removeIds.size} IP Mati") {
            val keep = profiles.filter { it.id in plan.keepIds }.toMutableList()
            if (keep.isEmpty()) keep.add(Profile(name = "Profil Utama"))
            Store.saveProfiles(this, keep)
            Store.setActiveId(this, if (plan.newActiveId.isNotBlank()) plan.newActiveId else keep.first().id)
            batchResults.removeAll { it.profileId in plan.removeIds }
            SocksVpnService.log("[HapusMati] ${plan.removeIds.size} profil mati dihapus batch")
            toast("${plan.removeIds.size} IP mati dihapus")
            showPage(animate = false)
        }
    }

    /** Pakai profil ping terbaik hasil uji, connect/pindah bila boleh. */
    private fun applyBestPing(source: String) {
        val best = AutoLogic.bestPing(batchResults)
        val profile = if (best != null)
            Store.profiles(this).firstOrNull { it.id == best.profileId }
        else AutoLogic.bestPingProfile(Store.profiles(this))
        if (profile == null || profile.host.isBlank()) {
            toast("Auto ping terbaik: belum ada profil hidup")
            return
        }
        val wasActive = Store.activeId(this) == profile.id
        Store.setActiveId(this, profile.id)
        val label = "${dispName(profile.name)} • ${BatchTestLogic.latencyLabel(profile.lastLatencyMs)}"
        SocksVpnService.log("[AutoPing] ping terbaik ($source): $label")
        val manualStop = Store.tunnelState(this).manualStop || SocksVpnService.manualStopFlag
        when {
            manualStop -> {
                toast("Ping terbaik dipakai: $label. Tunnel tidak dihidupkan (stop manual).")
                if (tab == 2) { renderBatchResults(animate = false); renderBatchActions() }
            }
            SocksVpnService.runningFlag && wasActive ->
                toast("Sudah di ping terbaik: $label")
            else -> {
                toast("Auto ping terbaik: $label — connect")
                onStartClicked()
                handler.postDelayed({
                    if (tab == 2) { renderBatchResults(animate = false); renderBatchActions() }
                }, 450)
            }
        }
    }

    // ---------- Speed Test Internet (menu Uji) ----------

    private fun speedTestSection(parent: LinearLayout) {
        sectionHeader(parent, Icon.GAUGE, "Speed Test",
            "Ping, download, dan upload berdasarkan durasi.", top = 24f)
        val c = card(18f)
        val pAktif = Store.activeProfile(this)
        val jalur = "Jalur: " + dispText(SpeedLogic.pathLabel(
            SpeedLogic.useSocks(SocksVpnService.runningFlag),
            pAktif?.host ?: "", pAktif?.port ?: 0))
        c.add(tv(jalur, 12.5f, Theme.MUTED, bold = true))
        val seconds = Store.speedSeconds(this)
        val durRow = row()
        speedDurationTv = tv(SpeedLogic.planLabel(seconds), 13f, Theme.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        durRow.addView(speedDurationTv)
        durRow.addView(ghostBtn("Durasi", Icon.CLOCK) { speedDurationMenu() })
        c.add(durRow, 12f)
        speedGauge = SpeedGaugeView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150f))
        }
        c.add(speedGauge!!, 4f)
        speedStatusTv = tv("Siap. Hasil perkiraan jalur ini.",
            12.5f, Theme.MUTED).apply { gravity = Gravity.CENTER }
        c.add(speedStatusTv!!, 2f)
        speedResultTv = tv("", 13.5f, Theme.TEXT, bold = true).apply { gravity = Gravity.CENTER }
        c.add(speedResultTv!!, 8f)
        speedActionBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.add(speedActionBox!!, 12f)
        renderSpeedAction()
        val hist = Store.getStr(this, "speedHistory")
        speedHistoryTv = tv(
            if (hist.isBlank()) "Riwayat: belum ada speed test."
            else "Riwayat terakhir:\n" + hist.lines().take(5).joinToString("\n"),
            12f, Theme.MUTED)
        c.add(speedHistoryTv!!, 12f)
        parent.add(c, 14f)
    }

    /** Menu template durasi + tulis manual, tersimpan persisten. */
    private fun speedDurationMenu() {
        val current = Store.speedSeconds(this)
        lateinit var custom: EditText
        sheet("Durasi speed test", {
            add(tv("Template", 11f, Theme.MUTED, bold = true, spacing = 0.08f), 8f)
            SpeedLogic.presets.forEach { sec ->
                add(menuRow("$sec detik", "Download $sec dtk • Upload $sec dtk",
                    selected = current == sec) {
                    Store.setSpeedSeconds(this@MainActivity, sec)
                    speedDurationTv?.text = SpeedLogic.planLabel(sec)
                    toast("Durasi speed test: $sec detik per arah")
                }, 8f)
            }
            add(tv("TULIS MANUAL (DETIK)", 11f, Theme.MUTED, bold = true, spacing = 0.08f), 18f)
            custom = inputField("mis. 20", current.toString(), monoFont = true, number = true)
            add(custom, 8f)
            add(tv("1–120 detik per arah. Tersimpan dan dipakai seterusnya.",
                12f, Theme.MUTED), 8f)
        }, "Simpan Manual", {
            val sec = SpeedLogic.parseSeconds(custom.text.toString())
            if (sec == null) { toast("Tulis durasi dalam detik, mis. 20"); return@sheet false }
            Store.setSpeedSeconds(this, sec)
            speedDurationTv?.text = SpeedLogic.planLabel(sec)
            toast("Durasi speed test: $sec detik per arah")
            true
        }, ghostLabel = "Tutup")
    }

    private fun renderSpeedAction() {
        val box = speedActionBox ?: return
        box.removeAllViews()
        if (speedRunning) {
            box.add(ghostBtn("Speed Test Berjalan…", Icon.GAUGE) {
                toast("Tunggu speed test selesai")
            })
        } else {
            box.add(primaryBtn("Mulai Speed Test", Icon.PLAY) { runSpeedTest() })
        }
    }

    /** Socket TLS ke endpoint speedtest, lewat SOCKS5 bila tunnel hidup,
     *  langsung bila mati. SNI + verifikasi hostname eksplisit: tanpa SNI
     *  endpoint Cloudflare bisa menolak handshake (akar speedtest mati). */
    private fun speedSocket(host: String): Socket {
        val raw = if (SocksVpnService.runningFlag) {
            val prof = Store.activeProfile(this)
                ?: throw IllegalStateException("Profil aktif kosong")
            if (prof.host.isBlank()) throw IllegalStateException("Profil aktif belum diisi")
            socksSocket(prof, host, null, 443, timeoutMs = 10000)
        } else {
            Socket().apply {
                tcpNoDelay = true
                SocksVpnService.protectSocket(this)
                connect(InetSocketAddress(host, 443), 10000)
            }
        }
        raw.soTimeout = 15000
        val tls = (javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory)
            .createSocket(raw, host, 443, true) as javax.net.ssl.SSLSocket
        val params = tls.sslParameters
        params.serverNames = listOf(javax.net.ssl.SNIHostName(host))
        params.endpointIdentificationAlgorithm = "HTTPS"
        tls.sslParameters = params
        tls.soTimeout = 15000
        tls.startHandshake()
        return tls
    }

    private fun speedHeaders(host: String, method: String, path: String,
                             extra: String = ""): ByteArray =
        ("$method $path HTTP/1.1\r\nHost: $host\r\n" +
            "User-Agent: Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36\r\n" +
            "Accept: */*\r\nAccept-Encoding: identity\r\n" + extra +
            "Connection: close\r\n\r\n").toByteArray()

    private fun readHttpHeaders(input: InputStream): String {
        val buf = StringBuilder()
        var matched = 0
        val end = "\r\n\r\n"
        while (matched < 4) {
            val b = input.read()
            if (b < 0) break
            buf.append(b.toChar())
            matched = if (b.toChar() == end[matched]) matched + 1
                else if (b.toChar() == '\r') 1 else 0
            if (buf.length > 16384) break
        }
        return buf.toString()
    }

    /** Baca body sampai deadline; hitung byte payload (dechunk bila perlu).
     *  Timeout baca setelah byte masuk = fase selesai, bukan gagal total. */
    private fun readBodyCount(input: InputStream, headers: String,
                              deadline: Long, onBytes: (Long) -> Unit): Long {
        var total = 0L
        val buf = ByteArray(65536)
        if (SpeedEndpoints.isChunked(headers)) {
            val line = StringBuilder()
            while (System.currentTimeMillis() < deadline) {
                line.setLength(0)
                var c: Int
                while (true) {
                    c = try { input.read() } catch (_: Exception) { -1 }
                    if (c < 0 || c == '\n'.code) break
                    if (c != '\r'.code) line.append(c.toChar())
                    if (line.length > 64) break
                }
                if (c < 0) break
                val size = SpeedEndpoints.chunkSize(line.toString())
                if (size <= 0) break
                var remain = size
                while (remain > 0 && System.currentTimeMillis() < deadline) {
                    val r = try { input.read(buf, 0, minOf(buf.size.toLong(), remain).toInt()) }
                        catch (_: Exception) { -1 }
                    if (r < 0) return total
                    remain -= r; total += r; onBytes(total)
                }
                // CRLF penutup chunk
                try { input.read(); input.read() } catch (_: Exception) {}
            }
            return total
        }
        while (System.currentTimeMillis() < deadline) {
            val r = try { input.read(buf) } catch (_: Exception) { -1 }
            if (r < 0) break
            total += r; onBytes(total)
        }
        return total
    }

    private fun runSpeedTest() {
        if (speedRunning) return
        speedRunning = true
        val seconds = Store.speedSeconds(this)
        val durationMs = seconds * 1000L
        val viaTunnel = SpeedLogic.useSocks(SocksVpnService.runningFlag)
        val profAktif = Store.activeProfile(this)
        val jalur = dispText(SpeedLogic.pathLabel(viaTunnel, profAktif?.host ?: "", profAktif?.port ?: 0))
        renderSpeedAction()
        speedGauge?.label = "Mbps"
        speedGauge?.mbps = 0.0
        speedResultTv?.text = ""
        speedStatusTv?.text = "Mengukur ping lewat $jalur…"
        SocksVpnService.log("[SpeedTest] mulai jalur=$jalur durasi=${seconds}dtk/arah")
        Thread({
            var pingMs = -1L
            var downMbps = 0.0
            var upMbps = 0.0
            val errors = mutableListOf<String>()
            // Ping TIDAK boleh membunuh tes: gagal ping, download tetap jalan.
            try {
                val samples = mutableListOf<Long>()
                for (ep in SpeedEndpoints.download) {
                    if (samples.size >= 3) break
                    try {
                        val t0 = System.currentTimeMillis()
                        speedSocket(ep.host).use { sock ->
                            sock.soTimeout = 8000
                            val out = sock.getOutputStream()
                            out.write(speedHeaders(ep.host, "GET",
                                "/__down?bytes=0".takeIf { ep.host.contains("cloudflare") }
                                    ?: ep.downPath))
                            out.flush()
                            readHttpHeaders(sock.getInputStream())
                        }
                        samples.add(System.currentTimeMillis() - t0)
                    } catch (e: Exception) {
                        SocksVpnService.log("[SpeedTest] ping ${ep.host} gagal: ${friendlyError(e)}")
                    }
                }
                if (samples.isNotEmpty()) pingMs = samples.sorted()[samples.size / 2]
                SocksVpnService.log("[SpeedTest] ping ${if (pingMs >= 0) "$pingMs ms" else "gagal"} jalur=$jalur")
            } catch (e: Exception) {
                SocksVpnService.log("[SpeedTest] ping gagal: ${friendlyError(e)}")
            }
            runOnUiThread {
                speedStatusTv?.text = "Ping ${if (pingMs >= 0) "$pingMs ms" else "—"} • " +
                    "download $seconds detik lewat $jalur…"
                speedGauge?.label = "download Mbps"
            }
            // Download: endpoint fallback, request diulang sampai durasi habis.
            try {
                var downBytes = 0L
                val downStart = System.currentTimeMillis()
                val deadline = downStart + durationMs
                var lastErr = ""
                for (ep in SpeedEndpoints.download) {
                    if (downBytes > 0 || System.currentTimeMillis() >= deadline) break
                    try {
                        while (System.currentTimeMillis() < deadline) {
                            speedSocket(ep.host).use { sock ->
                                sock.soTimeout = 15000
                                val out = sock.getOutputStream()
                                out.write(speedHeaders(ep.host, "GET", ep.downPath))
                                out.flush()
                                val input = sock.getInputStream()
                                val headers = readHttpHeaders(input)
                                val status = SpeedEndpoints.httpStatus(headers)
                                if (status !in 200..299) throw IllegalStateException(
                                    "HTTP $status dari ${ep.host}")
                                var lastUi = 0L
                                val base = downBytes
                                downBytes = base + readBodyCount(input, headers, deadline) { here ->
                                    val now = System.currentTimeMillis()
                                    if (now - lastUi >= 200) {
                                        lastUi = now
                                        val cur = AutoLogic.mbps(base + here, now - downStart)
                                        val left = ((deadline - now) / 1000).coerceAtLeast(0)
                                        runOnUiThread {
                                            speedGauge?.mbps = cur
                                            speedStatusTv?.text =
                                                "Download ${AutoLogic.mbpsLabel(cur)} • sisa ${left} dtk"
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        lastErr = "${ep.host}: ${friendlyError(e)}"
                        SocksVpnService.log("[SpeedTest] download $lastErr")
                    }
                }
                val downElapsed = (System.currentTimeMillis() - downStart).coerceAtLeast(1)
                downMbps = AutoLogic.mbps(downBytes, downElapsed)
                SocksVpnService.log("[SpeedTest] download $downBytes byte / ${downElapsed}ms = " +
                    AutoLogic.mbpsLabel(downMbps))
                if (downBytes == 0L) errors.add("Download gagal ($lastErr)")
            } catch (e: Exception) {
                errors.add("Download gagal: ${friendlyError(e)}")
                SocksVpnService.log("[SpeedTest] download gagal: ${friendlyError(e)}")
            }
            runOnUiThread {
                speedGauge?.mbps = downMbps
                speedStatusTv?.text = "Download ${AutoLogic.mbpsLabel(downMbps)} • upload $seconds detik…"
                speedGauge?.label = "upload Mbps"
            }
            // Upload: endpoint fallback, fase independen dari download.
            try {
                var upBytes = 0L
                val upStart = System.currentTimeMillis()
                val deadline = upStart + durationMs
                val chunk = ByteArray(65536) { 0x61 }
                var lastErr = ""
                for (ep in SpeedEndpoints.upload) {
                    if (upBytes > 0 || System.currentTimeMillis() >= deadline) break
                    val upPath = ep.upPath ?: continue
                    try {
                        while (System.currentTimeMillis() < deadline) {
                            speedSocket(ep.host).use { sock ->
                                sock.soTimeout = 15000
                                val total = 25_000_000
                                val out = sock.getOutputStream()
                                out.write(speedHeaders(ep.host, "POST", upPath,
                                    "Content-Type: application/octet-stream\r\n" +
                                        "Content-Length: $total\r\n"))
                                out.flush()
                                var sentHere = 0
                                var lastUi = 0L
                                while (sentHere < total &&
                                    System.currentTimeMillis() < deadline) {
                                    val n = minOf(chunk.size, total - sentHere)
                                    out.write(chunk, 0, n)
                                    sentHere += n; upBytes += n
                                    val now = System.currentTimeMillis()
                                    if (now - lastUi >= 200) {
                                        lastUi = now
                                        out.flush()
                                        val cur = AutoLogic.mbps(upBytes, now - upStart)
                                        val left = ((deadline - now) / 1000).coerceAtLeast(0)
                                        runOnUiThread {
                                            speedGauge?.mbps = cur
                                            speedStatusTv?.text =
                                                "Upload ${AutoLogic.mbpsLabel(cur)} • sisa ${left} dtk"
                                        }
                                    }
                                }
                                try { out.flush() } catch (_: Exception) {}
                            }
                        }
                    } catch (e: Exception) {
                        lastErr = "${ep.host}: ${friendlyError(e)}"
                        SocksVpnService.log("[SpeedTest] upload $lastErr")
                    }
                }
                val upElapsed = (System.currentTimeMillis() - upStart).coerceAtLeast(1)
                upMbps = AutoLogic.mbps(upBytes, upElapsed)
                SocksVpnService.log("[SpeedTest] upload $upBytes byte / ${upElapsed}ms = " +
                    AutoLogic.mbpsLabel(upMbps))
                if (upBytes == 0L) errors.add("Upload gagal ($lastErr)")
            } catch (e: Exception) {
                errors.add("Upload gagal: ${friendlyError(e)}")
                SocksVpnService.log("[SpeedTest] upload gagal: ${friendlyError(e)}")
            }
            val fPing = pingMs; val fDown = downMbps; val fUp = upMbps
            val fErr = errors.joinToString("; ")
            runOnUiThread {
                speedRunning = false
                renderSpeedAction()
                if (fDown <= 0.0 && fUp <= 0.0) {
                    speedGauge?.mbps = 0.0
                    speedGauge?.label = "Mbps"
                    speedStatusTv?.text = "Speed test gagal lewat $jalur: $fErr"
                    speedResultTv?.text = ""
                    SocksVpnService.log("[SpeedTest] gagal jalur=$jalur: $fErr")
                } else {
                    speedGauge?.mbps = fDown
                    speedGauge?.label = "download Mbps"
                    speedStatusTv?.text = "Selesai lewat $jalur • ${seconds} dtk/arah" +
                        if (fErr.isNotBlank()) " (sebagian gagal: $fErr)" else ""
                    speedResultTv?.text =
                        "Ping ${if (fPing >= 0) "$fPing ms" else "—"}  •  " +
                        "↓ ${AutoLogic.mbpsLabel(fDown)}  •  ↑ ${AutoLogic.mbpsLabel(fUp)}"
                    val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                        .format(java.util.Date())
                    val line = "$time • $jalur • ${seconds}dtk • ping " +
                        "${if (fPing >= 0) "$fPing ms" else "—"} • " +
                        "↓ ${AutoLogic.mbpsLabel(fDown)} • ↑ ${AutoLogic.mbpsLabel(fUp)}"
                    val old = Store.getStr(this, "speedHistory").lines()
                        .filter { it.isNotBlank() }.take(4)
                    Store.setStr(this, "speedHistory", (listOf(line) + old).joinToString("\n"))
                    speedHistoryTv?.text = "Riwayat terakhir:\n" +
                        (listOf(line) + old).joinToString("\n")
                    SocksVpnService.log("[SpeedTest] selesai $line" +
                        if (fErr.isNotBlank()) " sebagian gagal: $fErr" else "")
                }
            }
        }, "speed-test").start()
    }

    private fun cancelBatchTest() {
        batchCancelled.set(true)
        // Task yang belum mulai langsung jadi "Dibatalkan", yang sedang
        // jalan selesai/timeout sendiri; finishBatchTest menutup sesi.
        toast("Membatalkan uji…")
        renderBatchActions()
    }

    private fun useFastest() {
        val fastest = BatchTestLogic.fastest(batchResults)
        if (fastest == null) { toast("Tidak ada profil hidup"); return }
        Store.setActiveId(this, fastest.profileId)
        toast("Profil tercepat dipakai: ${dispName(fastest.name)}")
        onStartClicked()
        handler.postDelayed({ renderBatchResults(animate = false); renderBatchActions() }, 400)
    }

    private fun applyTestResult(p: Profile, r: TestResult) {
        p.lastStatus = if (r.alive) 1 else 0
        p.lastLatencyMs = r.latencyMs
        if (r.exitIp.isNotBlank()) p.lastExitIp = r.exitIp
        if (r.geo().known) p.setGeo(r.geo())
        if (r.udpSupported >= 0) p.udpSupported = r.udpSupported
        val now = System.currentTimeMillis()
        p.lastTestedAt = now
        p.updatedAt = now
        if (p.createdAt <= 0) p.createdAt = now
    }

    private fun persistTestResult(r: TestResult) {
        val list = Store.profiles(this)
        val p = list.firstOrNull { it.id == r.profileId } ?: return
        applyTestResult(p, r)
        Store.saveProfiles(this, list)
    }

    /** Persist snapshot hasil di thread latar — tidak memblokir UI/render. */
    private fun persistAllTestResults() {
        batchPersistPending = 0
        if (batchResults.isEmpty()) return
        val snapshot = batchResults.toList()
        Thread({
            val list = Store.profiles(this)
            val byId = list.associateBy { it.id }
            snapshot.forEach { r -> byId[r.profileId]?.let { applyTestResult(it, r) } }
            Store.saveProfiles(this, list)
        }, "batch-persist").start()
    }

    private fun testSingleProfile(p: Profile) {
        toast("Menguji ${dispName(p.name)}…")
        Thread({
            val r = testProfile(p, withExitIp = true)
            runOnUiThread {
                persistTestResult(r)
                toast(if (r.alive) "${dispName(p.name)} hidup • ${BatchTestLogic.latencyLabel(r.latencyMs)}" +
                    (if (r.geo().known) " • ${r.geo().label()}" else "") +
                    (if (r.exitIp.isNotBlank()) " • exit ${dispIp(r.exitIp)}" else "") +
                    " • ${BatchTestLogic.udpLabel(r.udpSupported)}"
                else "${dispName(p.name)} mati: ${dispText(r.error)}")
                if (tab == 1) renderProfiles(animate = false)
            }
        }).start()
    }

    /** Inti uji: handshake+CONNECT+latensi saja. Cepat, paralel, streaming. */
    private fun testCore(p: Profile): TestResult {
        val t0 = System.currentTimeMillis()
        return try {
            socksSocket(p, null, "1.1.1.1", 443, timeoutMs = 3500).close()
            TestResult(p.id, p.name, p.host, p.port, true, System.currentTimeMillis() - t0)
        } catch (e: Exception) {
            TestResult(p.id, p.name, p.host, p.port, false, error = friendlyError(e))
        }
    }

    /** Enrich async: exit IP + region + UDP. Tidak memblokir hasil inti. */
    private fun enrichResult(p: Profile, core: TestResult): TestResult {
        if (!core.alive) return core
        val exitIp = fetchExitIp(p)
        val geo = if (exitIp.isNotBlank()) Store.regionFor(this, exitIp) { SocksVpnService.log(it) }
            else { SocksVpnService.log("[Region] ${p.name}: exit IP tidak terbaca, region dilewati"); GeoInfo() }
        val udp = testUdpSupport(p)
        return core.copy(exitIp = exitIp, regionCountry = geo.country,
            regionCountryCode = geo.countryCode, regionCity = geo.city,
            regionIsp = geo.isp, udpSupported = udp)
    }

    /**
     * Exit IP lewat proxy dengan beberapa fallback. HTTPS dulu (TLS di atas
     * socket SOCKS), lalu HTTP polos. Balasan divalidasi sebagai IP literal.
     */
    private fun fetchExitIp(p: Profile): String {
        val endpoints = listOf(
            Triple("api.ipify.org", 443, "/"),
            Triple("api64.ipify.org", 443, "/"),
            Triple("api.ipify.org", 80, "/"),
            Triple("ifconfig.me", 443, "/ip")
        )
        for ((host, port, path) in endpoints) {
            try {
                val raw = socksSocket(p, host, null, port, timeoutMs = 4000)
                raw.soTimeout = 4000
                val sock: Socket = if (port == 443) {
                    (javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory)
                        .createSocket(raw, host, port, true).apply { soTimeout = 4000 }
                } else raw
                sock.use { s ->
                    s.getOutputStream().apply {
                        write(("GET $path HTTP/1.0\r\nHost: $host\r\n" +
                            "User-Agent: Socks5Tunnel/4.1\r\nConnection: close\r\n\r\n").toByteArray())
                        flush()
                    }
                    val body = s.getInputStream().readBytes().toString(Charsets.UTF_8)
                    val payload = body.substringAfter("\r\n\r\n", body)
                    val ip = payload.trim().lines().firstOrNull()?.trim().orEmpty()
                    if (Geo.isIpLiteral(ip)) return ip
                    SocksVpnService.log("[Region] exit via $host:$port tidak valid: " + ip.take(40))
                }
            } catch (e: Exception) {
                SocksVpnService.log("[Region] exit via $host:$port gagal: " +
                    (e.message ?: e.javaClass.simpleName).take(80))
            }
        }
        return ""
    }

    /** Uji satu profil lengkap (tunggal): inti lalu enrich. */
    private fun testProfile(p: Profile, withExitIp: Boolean): TestResult {
        val core = testCore(p)
        return if (withExitIp && core.alive) enrichResult(p, core) else core
    }

    /**
     * Uji UDP ASSOCIATE: minta relay UDP ke proxy, kirim query DNS ke
     * 8.8.8.8:53 lewat relay, tunggu balasan.
     * 1 = didukung (balasan diterima), 0 = associate ditolak proxy,
     * -1 = tidak diketahui (timeout/gangguan jaringan).
     */
    private fun testUdpSupport(p: Profile): Int {
        var control: Socket? = null
        var udpSock: java.net.DatagramSocket? = null
        return try {
            control = socksHandshake(p, timeoutMs = 3000)
            val out = control.getOutputStream(); val input = control.getInputStream()
            // UDP ASSOCIATE, DST 0.0.0.0:0
            out.write(byteArrayOf(5, 3, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
            val head = readFully(input, 4)
            if (head[1].toInt() != 0) return 0
            val bndIp: String
            when (head[3].toInt() and 0xFF) {
                1 -> bndIp = readFully(input, 4).joinToString(".") { (it.toInt() and 0xFF).toString() }
                3 -> { val l = readFully(input, 1)[0].toInt() and 0xFF
                       bndIp = readFully(input, l).toString(Charsets.US_ASCII) }
                4 -> { readFully(input, 16); return -1 }
                else -> return -1
            }
            val bndPortBytes = readFully(input, 2)
            val bndPort = ((bndPortBytes[0].toInt() and 0xFF) shl 8) or
                (bndPortBytes[1].toInt() and 0xFF)
            val relayHost = if (bndIp == "0.0.0.0" || bndIp.isBlank()) p.host else bndIp
            if (bndPort == 0) return -1
            // Paket SOCKS UDP: RSV(2) FRAG(1) ATYP(1) DST 8.8.8.8:53 + query DNS
            val dns = byteArrayOf(
                0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00,
                7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(),
                'm'.code.toByte(), 'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
                3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
                0, 0x00, 0x01, 0x00, 0x01)
            val packet = byteArrayOf(0, 0, 0, 1, 8, 8, 8, 8, 0, 53) + dns
            udpSock = java.net.DatagramSocket()
            SocksVpnService.protectDatagram(udpSock!!)
            udpSock.soTimeout = 2000
            val relayAddr = java.net.InetAddress.getByName(relayHost)
            udpSock.send(java.net.DatagramPacket(packet, packet.size, relayAddr, bndPort))
            val buf = ByteArray(1024)
            val resp = java.net.DatagramPacket(buf, buf.size)
            udpSock.receive(resp)
            // Balasan valid: header SOCKS UDP + DNS response id cocok
            if (resp.length > 12 && buf[2].toInt() == 0) 1 else -1
        } catch (_: java.net.SocketTimeoutException) {
            -1
        } catch (_: Exception) {
            -1
        } finally {
            try { udpSock?.close() } catch (_: Exception) {}
            try { control?.close() } catch (_: Exception) {}
        }
    }

    private fun friendlyError(e: Exception): String {
        val m = e.message ?: e.javaClass.simpleName
        return when {
            m.contains("timed out", true) || m.contains("timeout", true) -> "Timeout — server tidak menjawab"
            m.contains("refused", true) -> "Koneksi ditolak — port tertutup/server mati"
            m.contains("Auth", true) -> "Auth ditolak — username/password salah"
            m.contains("Unable to resolve", true) || m.contains("No address", true) -> "Host tidak ditemukan"
            else -> m.take(90)
        }
    }

    /** Koneksi TCP ke proxy + greeting + auth. Socket siap kirim request. */
    private fun socksHandshake(p: Profile, timeoutMs: Int): Socket {
        val sock = Socket(); sock.tcpNoDelay = true
        // WAJIB saat tunnel nyala: socket ke server SOCKS5 tidak boleh loop
        // masuk tun sendiri.
        SocksVpnService.protectSocket(sock)
        sock.connect(InetSocketAddress(p.host, p.port), timeoutMs)
        sock.soTimeout = timeoutMs
        val out = sock.getOutputStream(); val input = sock.getInputStream()
        if (p.user.isNotEmpty()) out.write(byteArrayOf(5, 2, 0, 2)) else out.write(byteArrayOf(5, 1, 0))
        out.flush()
        val greet = readFully(input, 2)
        if (greet[1].toInt() == 2) {
            val u = p.user.toByteArray(); val pw = p.pass.toByteArray()
            out.write(1); out.write(u.size); out.write(u); out.write(pw.size); out.write(pw); out.flush()
            if (readFully(input, 2)[1].toInt() != 0) {
                sock.close(); throw IllegalStateException("Auth SOCKS5 ditolak")
            }
        } else if (greet[1].toInt() != 0) {
            sock.close(); throw IllegalStateException("Metode SOCKS5 tidak diterima")
        }
        return sock
    }

    private fun socksSocket(p: Profile, dstHost: String?, dstIp: String?, dstPort: Int,
                            timeoutMs: Int = 10000): Socket {
        val sock = socksHandshake(p, timeoutMs)
        val out = sock.getOutputStream(); val input = sock.getInputStream()
        val req = mutableListOf<Byte>(5, 1, 0)
        if (dstHost != null) {
            val d = dstHost.toByteArray(Charsets.US_ASCII)
            req.add(3); req.add(d.size.toByte()); d.forEach { req.add(it) }
        } else {
            req.add(1); dstIp!!.split(".").forEach { req.add(it.toInt().toByte()) }
        }
        req.add((dstPort ushr 8).toByte()); req.add(dstPort.toByte())
        out.write(req.toByteArray()); out.flush()
        val head = readFully(input, 4)
        if (head[1].toInt() != 0) {
            sock.close(); throw IllegalStateException("CONNECT gagal rep=${head[1]}")
        }
        when (head[3].toInt() and 0xFF) {
            1 -> readFully(input, 4)
            3 -> { val l = readFully(input, 1)[0].toInt() and 0xFF; readFully(input, l) }
            4 -> readFully(input, 16)
        }
        readFully(input, 2)
        return sock
    }

    private fun readFully(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n); var off = 0
        while (off < n) {
            val r = input.read(buf, off, n - off)
            if (r < 0) throw IllegalStateException("Stream tertutup")
            off += r
        }
        return buf
    }

    private fun testLatency() {
        val p = Store.activeProfile(this) ?: return
        if (p.host.isBlank()) { toast("Profil aktif belum diisi"); return }
        toast("Menguji latensi ${dispHostPort(p.host, p.port)}…")
        Thread({
            val r = testProfile(p, withExitIp = false)
            runOnUiThread {
                persistTestResult(r)
                val msg = if (r.alive) "Latensi ${dispName(p.name)}: ${BatchTestLogic.latencyLabel(r.latencyMs)} (handshake+CONNECT)"
                    else "Tes latensi gagal: ${dispText(r.error)}"
                toast(msg); SocksVpnService.log(msg); updateDashboard()
            }
        }).start()
    }

    private fun checkExitIp() {
        val p = Store.activeProfile(this) ?: return
        if (p.host.isBlank()) { toast("Profil aktif belum diisi"); return }
        toast("Mengecek exit IP lewat proxy…")
        Thread({
            val r = testProfile(p, withExitIp = true)
            runOnUiThread {
                persistTestResult(r)
                val msg = when {
                    r.alive && r.exitIp.isNotBlank() -> "Exit IP: ${dispIp(r.exitIp)}" +
                        if (r.geo().known) " • ${r.geo().label()}" +
                            if (r.geo().isp.isNotBlank()) " • ${r.geo().isp}" else "" else ""
                    r.alive -> "Proxy hidup, exit IP tidak terbaca"
                    else -> "Cek exit IP gagal: ${dispText(r.error)}"
                }
                toast(msg); SocksVpnService.log(msg); updateDashboard()
            }
        }).start()
    }

    // ---------- Routing ----------

    private fun segmented(parent: LinearLayout, options: List<Pair<String, String>>,
                          current: String, onSelect: (String) -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Theme.INPUT, 18f, this@MainActivity, Theme.STROKE, 1f)
            setPadding(dp(5f), dp(5f), dp(5f), dp(5f))
        }
        options.forEach { (value, label) ->
            val selected = value == current
            val r = row().apply {
                background = if (selected) gradientPillBg(this@MainActivity, 16f) else null
                setPadding(dp(13f), dp(10f), dp(13f), dp(10f))
                isClickable = true
                setOnClickListener { onSelect(value) }
                pressFeedback(0.98f)
            }
            r.addView(IconView(this, if (selected) Icon.CHECK else Icon.DOT,
                if (selected) Color.WHITE else Theme.FAINT).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16f), dp(16f))
            })
            r.addView(tv("  " + AppearanceLogic.choiceLabel(label, selected), 12.5f, if (selected) Color.WHITE else Theme.MUTED,
                bold = selected))
            box.addView(r)
        }
        parent.add(box, 14f)
    }

    /**
     * Baris switch profesional v4.6: layar utama hanya ikon + nama +
     * status ON/OFF + toggle. Deskripsi lengkap ada di menu
     * (ketuk baris / ikon info), tidak memenuhi layar.
     */
    private fun toggleRow(parent: LinearLayout, icon: Icon, title: String, desc: String,
                          key: String, def: Boolean, top: Float = 14f) {
        toggleRowCb(parent, icon, title, desc, key, def, top) { v ->
            toast("$title: ${if (v) "ON" else "OFF"} — berlaku saat tunnel restart")
        }
    }

    private fun toggleRowCb(parent: LinearLayout, icon: Icon, title: String, desc: String,
                            key: String, def: Boolean, top: Float = 14f,
                            extra: ((LinearLayout) -> Unit)? = null,
                            onChange: (Boolean) -> Unit) {
        val c = card(16f)
        val r = row()
        val badge = FrameLayout(this).apply {
            background = rounded(Color.argb(46, 124, 92, 255), 12f, this@MainActivity)
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f))
        }
        badge.addView(IconView(this, icon, Theme.ACCENT2).apply {
            layoutParams = FrameLayout.LayoutParams(dp(22f), dp(22f), Gravity.CENTER)
        })
        r.addView(badge)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(13f); rightMargin = dp(10f) }
            isClickable = true
            setOnClickListener { safeClick("detail $title") { switchDetailMenu(title, desc, key, def, extra) } }
            pressFeedback(0.98f)
        }
        col.addView(tv(title, 14f, Theme.TEXT, bold = true))
        val statusTv = tv("", 12f, Theme.MUTED, bold = true)
        fun paintStatus() {
            val on = Store.getBool(this@MainActivity, key, def)
            statusTv.text = LogLogic.switchStatusLabel(on)
            statusTv.setTextColor(if (on) Theme.GREEN else Theme.MUTED)
        }
        paintStatus()
        col.addView(statusTv)
        r.addView(col)
        val info = tv("ⓘ", 17f, Theme.ACCENT2, bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(40f))
            isClickable = true
            setOnClickListener { safeClick("detail $title") { switchDetailMenu(title, desc, key, def, extra) } }
            pressFeedback(0.9f)
        }
        r.addView(info)
        val toggle = ModernToggle(this)
        toggle.setCheckedInstant(Store.getBool(this, key, def))
        toggle.onChange = { v ->
            safeClick("switch $title") {
                Store.setBool(this, key, v)
                paintStatus()
                onChange(v)
            }
        }
        r.addView(toggle)
        c.addView(r)
        parent.add(c, top)
    }

    /** Menu deskripsi switch + pilihan terkait (mis. ambang lambat). */
    private fun switchDetailMenu(title: String, desc: String, key: String,
                                 def: Boolean, extra: ((LinearLayout) -> Unit)?) {
        sheet(title, {
            val on = Store.getBool(this@MainActivity, key, def)
            add(chip("Status: " + LogLogic.switchStatusLabel(on),
                if (on) Theme.GREEN else Theme.MUTED, filled = on), 6f,
                ViewGroup.LayoutParams.WRAP_CONTENT)
            add(tv(desc, 13.5f, Theme.TEXT).apply { setLineSpacing(0f, 1.45f) }, 12f)
            extra?.invoke(this)
        }, null, ghostLabel = "Tutup")
    }

    private fun pageRouting(): View = scrollPage {
        pageHeader(this, "ATUR JALUR TRAFIK", "Routing",
            "Semua aplikasi lewat SOCKS5 secara default. Ketuk ikon info untuk deskripsi switch.")

        // Grup 1: mode aplikasi
        sectionHeader(this, Icon.PHONE, "Mode aplikasi",
            "Aplikasi mana yang masuk tunnel.", top = 22f)
        val perAppCard = card()
        perAppCard.add(tv("Per-aplikasi", 14.5f, Theme.TEXT, bold = true))
        val perAppDecision = Store.normalizePerApp(this@MainActivity)
        perAppCard.add(tv("Mode efektif: " + when (perAppDecision.effectiveMode) {
            "proxy" -> "Hanya aplikasi terpilih lewat tunnel"
            "bypass" -> "Aplikasi terpilih bypass (langsung)"
            else -> "Semua aplikasi lewat tunnel"
        } + ". Berlaku saat tunnel di-restart.", 12f, Theme.MUTED), 3f)
        segmented(perAppCard, listOf(
            "all" to "Semua aplikasi lewat tunnel",
            "proxy" to "Hanya aplikasi terpilih lewat tunnel",
            "bypass" to "Aplikasi terpilih bypass (langsung)"),
            perAppDecision.effectiveMode) { v ->
            if (v != "all" && Store.getSet(this@MainActivity, "perAppSet").isEmpty()) {
                toast("Pilih minimal satu aplikasi dulu")
                pickApps()
            } else {
                Store.setStr(this@MainActivity, "perAppMode", v)
                toast("Mode per-app disimpan — berlaku saat tunnel restart")
                showPage(animate = false)
            }
        }
        perAppCard.add(ghostBtn(
            "Pilih aplikasi (${Store.getSet(this@MainActivity, "perAppSet").size} terpilih)",
            Icon.GRID) { pickApps() }, 12f)
        add(perAppCard, 12f)
        perAppCard.enterAnim(0)
        toggleRow(this, Icon.WIFI, "Bypass LAN / IP privat",
            "Default OFF: semua trafik masuk tunnel. ON hanya bila Master mau trafik lokal (192.168.x, 10.x, 172.16.x) langsung.",
            "bypassLan", false, top = 10f)

        // Grup 2: aturan tujuan
        sectionHeader(this, Icon.ROUTE, "Aturan",
            "Direct/proxy per domain atau IP. Default mati.", top = 24f)
        toggleRow(this, Icon.ROUTE, "Aktifkan aturan direct/proxy",
            "OFF berarti aturan di bawah diabaikan dan semua app jalan lewat SOCKS5.",
            "rulesEnabled", false, top = 12f)
        val rulesCard = card()
        val fmt = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Theme.INPUT, 14f, this@MainActivity, Theme.STROKE, 1f)
            setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
        }
        fmt.addView(tv("CONTOH FORMAT", 10.5f, Theme.ACCENT2, bold = true, spacing = 0.16f))
        fmt.addView(mono("direct domain:bank.example\nproxy domain:video.example\ndirect ip:1.2.3.0/24\ndirect 8.8.8.8",
            12f, Theme.TEXT))
        rulesCard.addView(fmt)
        val rulesInput = inputField("direct domain:contoh.com\nproxy domain:contoh.com",
            Store.getStr(this@MainActivity, "rules"), monoFont = true, multiline = true)
        rulesInput.minLines = 5
        rulesCard.add(rulesInput, 10f)
        rulesCard.add(primaryBtn("Simpan Aturan", Icon.CHECK) {
            Store.setStr(this@MainActivity, "rules", rulesInput.text.toString())
            toast("Aturan routing tersimpan")
        }, 10f)
        add(rulesCard, 10f)
        rulesCard.enterAnim(1)

        // Grup 3: DNS
        sectionHeader(this, Icon.GLOBE, "DNS",
            "Cegah kebocoran DNS ke ISP.", top = 24f)
        val dnsCard = card()
        dnsCard.add(tv("Mode DNS", 14.5f, Theme.TEXT, bold = true))
        dnsCard.add(tv("Fake-IP: domain diteruskan ke proxy. Remote: query lewat proxy UDP ke 8.8.8.8.",
            12f, Theme.MUTED), 3f)
        segmented(dnsCard, listOf(
            "fake" to "Fake-IP (anti DNS leak, disarankan)",
            "remote" to "Remote DNS lewat proxy UDP"),
            Store.getStr(this@MainActivity, "dnsMode", "fake")) { v ->
            Store.setStr(this@MainActivity, "dnsMode", v)
            toast("Mode DNS disimpan")
            showPage(animate = false)
        }
        add(dnsCard, 12f)
        dnsCard.enterAnim(2)

        // Grup 4: jaringan
        sectionHeader(this, Icon.LAYERS, "Jaringan",
            "UDP dan IPv6.", top = 24f)
        toggleRow(this, Icon.LAYERS, "UDP lewat SOCKS5",
            "UDP diteruskan via UDP ASSOCIATE. Butuh server SOCKS5 yang mendukungnya; " +
                "bila OFF, UDP selain DNS diblokir.",
            "udpEnabled", true, top = 12f)
        toggleRow(this, Icon.SHIELD, "Blokir IPv6 (anti-bocor)",
            "IPv6 diblokir di tunnel agar tidak bocor di luar proxy. " +
                "OFF berarti IPv6 tidak di-route sama sekali.",
            "ipv6Block", true, top = 10f)
    }

    private fun pickApps() {
        toast("Memuat daftar aplikasi…")
        Thread({
            val pm = packageManager
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .filter { it.packageName != packageName }
                .map { pm.getApplicationLabel(it).toString() to it.packageName }
                .sortedBy { it.first.lowercase() }
            runOnUiThread { showPickApps(apps) }
        }).start()
    }

    private fun showPickApps(apps: List<Pair<String, String>>) {
        val selected = Store.getSet(this, "perAppSet")
        lateinit var listBox: LinearLayout
        lateinit var countTv: TextView
        fun render(query: String) {
            listBox.removeAllViews()
            val filtered = apps.filter {
                query.isBlank() || it.first.lowercase().contains(query) ||
                    it.second.lowercase().contains(query)
            }.take(120)
            countTv.text = "${selected.size} terpilih • menampilkan ${filtered.size} aplikasi"
            filtered.forEach { (label, pkg) ->
                val r = row().apply {
                    background = cardBg(this@MainActivity, 16f, Theme.GLASS)
                    setPadding(dp(13f), dp(10f), dp(13f), dp(10f))
                    isClickable = true
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(tv(label, 14f, Theme.TEXT, bold = true).apply {
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                col.addView(mono(pkg, 11f, Theme.FAINT).apply {
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                r.addView(col)
                val check = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(27f), dp(27f))
                }
                fun paintCheck() {
                    check.removeAllViews()
                    val on = selected.contains(pkg)
                    check.background = if (on) gradientCircle(intArrayOf(Theme.ACCENT, Theme.ACCENT2))
                        else circle(Color.argb(70, 90, 100, 160))
                    if (on) check.addView(IconView(this@MainActivity, Icon.CHECK, Color.WHITE).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(17f), dp(17f), Gravity.CENTER)
                    })
                }
                paintCheck()
                r.addView(check)
                r.setOnClickListener {
                    if (selected.contains(pkg)) selected.remove(pkg) else selected.add(pkg)
                    paintCheck()
                    countTv.text = "${selected.size} terpilih"
                    r.animate().scaleX(0.98f).scaleY(0.98f).setDuration(90)
                        .withEndAction {
                            r.animate().scaleX(1f).scaleY(1f).setDuration(300)
                                .setInterpolator(SPRING).start()
                        }.start()
                }
                r.pressFeedback(0.98f)
                listBox.add(r, 8f)
            }
        }
        sheet("Pilih aplikasi", {
            add(tv("Aplikasi terpilih mengikuti mode per-aplikasi di Routing.",
                13f, Theme.MUTED), 4f)
            val search = inputField("Cari aplikasi…")
            add(search, 12f)
            countTv = tv("", 12.5f, Theme.MUTED, bold = true)
            add(countTv, 10f)
            listBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            add(listBox, 4f)
            search.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { render(s?.toString()?.lowercase() ?: "") }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            render("")
        }, "Simpan", {
            Store.setSet(this, "perAppSet", selected)
            val eff = Store.normalizePerApp(this).effectiveMode
            toast(if (selected.isEmpty())
                "Belum ada aplikasi dipilih — semua aplikasi lewat tunnel"
                else "${selected.size} aplikasi terpilih (mode $eff)")
            showPage(animate = false)
            true
        })
    }

    // ---------- Lainnya: Statistik / Log / Pengaturan ----------

    private fun pageMore(): View = scrollPage {
        pageHeader(this, "PANTAU & ATUR", "Lainnya",
            "Statistik sesi, log koneksi, dan pengaturan tunnel.")
        val seg = row().apply {
            background = rounded(Theme.INPUT, 999f, this@MainActivity, Theme.STROKE, 1f)
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
        }
        listOf(Icon.CHART to "Statistik", Icon.LOG to "Log", Icon.GEAR to "Pengaturan")
            .forEachIndexed { i, (icon, label) ->
                val selected = subTab == i
                val item = row(Gravity.CENTER).apply {
                    background = if (selected) gradientPillBg(this@MainActivity) else null
                    setPadding(dp(9f), dp(9f), dp(9f), dp(9f))
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { subTab = i; showPage(animate = false) }
                    pressFeedback(0.94f)
                }
                item.addView(IconView(this@MainActivity, icon,
                    if (selected) Color.WHITE else Theme.MUTED).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(18f), dp(18f))
                })
                item.addView(tv("  " + AppearanceLogic.choiceLabel(label, selected), 13f, if (selected) Color.WHITE else Theme.MUTED,
                    bold = selected))
                seg.addView(item)
            }
        add(seg, 20f)
        seg.enterAnim(0)
        when (subTab) {
            0 -> statsSection(this)
            1 -> logSection(this)
            else -> settingsSection(this)
        }
    }

    private fun statsSection(parent: LinearLayout) {
        // Kartu ringkasan realtime
        val c = card(24f)
        c.add(tv("RINGKASAN", 10.5f, Theme.ACCENT2, bold = true, spacing = 0.16f))
        statText = tv(statsLine(), 14f, Theme.TEXT).apply { setLineSpacing(0f, 1.35f) }
        c.add(statText!!, 10f)
        graph = SmoothGraphView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(104f))
                .apply { topMargin = dp(14f) }
        }
        c.addView(graph)
        val legend = row(Gravity.CENTER)
        legend.addView(chip("━ download", Theme.ACCENT2))
        legend.addView(spacer(8f))
        legend.addView(chip("━ upload", Theme.ACCENT3))
        c.add(legend, 8f)
        parent.add(c, 18f)
        c.enterAnim(1)

        // Sesi ini vs semua sesi, berdampingan
        val pair = row()
        fun detailCard(title: String): Pair<LinearLayout, TextView> {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg(this@MainActivity, 18f)
                setPadding(dp(15f), dp(13f), dp(15f), dp(13f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            card.addView(tv(title, 10.5f, Theme.MUTED, bold = true, spacing = 0.12f))
            val body = tv("", 13f, Theme.TEXT).apply { setLineSpacing(0f, 1.45f) }
            card.add(body, 8f)
            return card to body
        }
        val (sessCard, sessBody) = detailCard("SESI INI"); statSessionTv = sessBody
        val (allCard, allBody) = detailCard("SEMUA SESI"); statAllTv = allBody
        pair.addView(sessCard); pair.addView(spacer(12f)); pair.addView(allCard)
        parent.add(pair, 14f)
        pair.enterAnim(2)

        // Periode hari ini / 7 hari / 30 hari
        sectionHeader(parent, Icon.CLOCK, "Penggunaan per periode",
            "Hari ini, 7 hari terakhir, dan 30 hari terakhir.", top = 24f)
        val periodCard = card()
        statPeriodTv = tv("", 13.5f, Theme.TEXT).apply { setLineSpacing(0f, 1.5f) }
        periodCard.addView(statPeriodTv!!)
        parent.add(periodCard, 12f)
        periodCard.enterAnim(3)

        // Grafik riwayat harian 7 hari terakhir (batang sederhana)
        sectionHeader(parent, Icon.CHART, "Riwayat 7 hari",
            "Total download + upload per hari.", top = 24f)
        val snap = Store.usage(this)
        val now = System.currentTimeMillis()
        val offset = java.util.TimeZone.getDefault().getOffset(now).toLong()
        val today = UsageLogic.dayIndex(now, offset)
        val session = SocksVpnService.liveSessionTotals()
        val unflushed = UsageTotals(
            (session.down - SocksVpnService.flushedSessionDown.get()).coerceAtLeast(0),
            (session.up - SocksVpnService.flushedSessionUp.get()).coerceAtLeast(0))
        val days = UsageLogic.lastDays(snap.days, today, 7).mapIndexed { i, (idx, t) ->
            idx to if (i == 6) t + unflushed else t
        }
        val maxDay = days.maxOfOrNull { it.second.total }?.coerceAtLeast(1L) ?: 1L
        val histCard = card()
        val dateFmt = java.text.SimpleDateFormat("EEE dd MMM", java.util.Locale("id", "ID"))
        days.forEachIndexed { i, (idx, t) ->
            val label = if (i == 6) "Hari ini"
                else dateFmt.format(java.util.Date(idx * 86_400_000L - offset + 43_200_000L))
            val r = row()
            r.addView(tv(label, 12f, Theme.MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(dp(92f), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val barBox = FrameLayout(this).apply {
                background = rounded(Theme.INPUT, 6f, this@MainActivity)
                layoutParams = LinearLayout.LayoutParams(0, dp(14f), 1f)
            }
            val frac = (t.total.toFloat() / maxDay.toFloat()).coerceIn(0f, 1f)
            if (frac > 0f) {
                val bar = View(this).apply {
                    background = rounded(Theme.ACCENT, 6f, this@MainActivity)
                }
                barBox.addView(bar, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
                barBox.post {
                    val w = (barBox.width * frac).toInt().coerceAtLeast(dp(6f))
                    bar.layoutParams = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT)
                }
            }
            r.addView(barBox)
            r.addView(tv("  " + fmtBytes(t.total), 12f, Theme.TEXT, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(dp(78f), ViewGroup.LayoutParams.WRAP_CONTENT)
                gravity = Gravity.END
            })
            histCard.add(r, if (i == 0) 0f else 10f)
        }
        parent.add(histCard, 12f)
        histCard.enterAnim(4)

        // Penggunaan per profil, terurut terbesar
        sectionHeader(parent, Icon.SERVER, "Penggunaan per profil",
            "Download, upload, dan total tiap profil, terbesar di atas.", top = 24f)
        val profCard = card()
        val profs = UsageLogic.sortedProfiles(snap.profiles)
        if (profs.isEmpty()) {
            profCard.addView(tv("Belum ada penggunaan tercatat. Nyalakan tunnel, " +
                "statistik per profil akan terisi otomatis.", 13f, Theme.MUTED))
        } else {
            profs.forEachIndexed { i, pu ->
                val r = row()
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(tv(dispName(pu.name), 13.5f, Theme.TEXT, bold = true))
                col.addView(tv("↓ ${fmtBytes(pu.down)}  •  ↑ ${fmtBytes(pu.up)}",
                    12f, Theme.MUTED))
                r.addView(col)
                r.addView(tv(fmtBytes(pu.total), 14f, Theme.TEXT, bold = true))
                profCard.add(r, if (i == 0) 0f else 14f)
            }
        }
        parent.add(profCard, 12f)
        profCard.enterAnim(5)

        updateStatsTexts()

        val r = row()
        r.addView(ghostBtn("Tes Latensi", Icon.GAUGE) { testLatency() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        r.addView(spacer(10f))
        r.addView(ghostBtn("Cek Exit IP", Icon.GLOBE) { checkExitIp() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        parent.add(r, 14f)
        r.enterAnim(6)

        parent.add(ghostBtn("Reset Statistik Semua Sesi", Icon.TRASH) {
            confirmSheet("Reset statistik?",
                "Total semua sesi, riwayat harian, dan penggunaan per profil " +
                    "dihapus permanen. Sesi yang sedang berjalan mulai dari nol.",
                "Reset") {
                Store.resetUsage(this)
                SocksVpnService.onUsageReset()
                toast("Statistik direset")
                showPage(animate = false)
            }
        }, 12f)
    }

    private fun logSection(parent: LinearLayout) {
        val c = card(24f)
        val head = row()
        head.addView(tv("Log koneksi", 15f, Theme.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(chip("${LogLogic.MAX_LOG_LINES} baris terakhir", Theme.GREEN))
        c.addView(head)
        c.add(tv("Hanya ${LogLogic.MAX_LOG_LINES} baris terakhir disimpan, " +
            "yang lama auto dihapus agar memori efisien." +
            if (censorOn()) " Sensor IP ON." else "",
            12f, Theme.MUTED), 6f)
        logText = mono(logDisplay(), 11.5f, Theme.MUTED)
            .apply { setTextIsSelectable(true); setLineSpacing(0f, 1.3f) }
        c.add(logText!!, 12f)
        parent.add(c, 18f)
        c.enterAnim(1)
        val crash = Store.crashReport(this)
        if (crash.isNotBlank()) {
            val cc = card(24f)
            cc.add(tv("Crash terakhir", 15f, Theme.RED, bold = true))
            cc.add(tv("Jejak crash terakhir tersimpan di bawah ini. " +
                "Salin dan kirim untuk bukti perbaikan.", 12f, Theme.MUTED), 6f)
            cc.add(mono(dispText(crash), 11f, Theme.MUTED)
                .apply { setTextIsSelectable(true); setLineSpacing(0f, 1.3f) }, 10f)
            val cacts = row()
            cacts.addView(ghostBtn("Salin Jejak Crash", Icon.COPY) {
                copyClipboard(crash); toast("Jejak crash disalin")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            cacts.addView(spacer(10f))
            cacts.addView(ghostBtn("Hapus Jejak Crash", Icon.TRASH) {
                Store.clearCrashReport(this); toast("Jejak crash dihapus")
                showPage(animate = false)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            cc.add(cacts, 12f)
            parent.add(cc, 14f)
        }
        val acts = row()
        acts.addView(ghostBtn("Salin Log", Icon.COPY) {
            copyClipboard(logDisplay()); toast("Log disalin")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        acts.addView(spacer(10f))
        acts.addView(ghostBtn("Hapus Log", Icon.TRASH) { clearConnectionLog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        parent.add(acts, 12f)
    }

    private fun settingsSection(parent: LinearLayout) {
        sectionHeader(parent, Icon.GRID, "Tampilan",
            "Tema dan mode list profil sesuai selera.", top = 24f)
        val themeCard = card()
        themeCard.add(tv("Tema", 15f, Theme.TEXT, bold = true))
        themeCard.add(tv("Ikuti Sistem adalah default. Custom memakai gambar " +
            "upload (jpg, png, gif, webp) sebagai background.", 12.5f, Theme.MUTED), 3f)
        val currentTheme = Store.themeMode(this)
        AppearanceLogic.themeOptions.forEach { (key, label) ->
            themeCard.add(menuRow(label, when (key) {
                AppearanceLogic.THEME_SYSTEM -> "Mengikuti mode gelap/terang HP"
                AppearanceLogic.THEME_LIGHT -> "Background putih"
                AppearanceLogic.THEME_DARK -> "Background gelap"
                else -> if (customBgFile() != null) "Background gambar terpasang"
                        else "Upload gambar background"
            }, selected = currentTheme == key) {
                if (key == AppearanceLogic.THEME_CUSTOM && customBgFile() == null) {
                    pickCustomBackground()
                } else {
                    Store.setThemeMode(this, key)
                    toast("Tema: $label")
                    recreate()
                }
            }, 10f)
        }
        themeCard.add(ghostBtn("Upload Background Custom", Icon.UPLOAD) {
            pickCustomBackground()
        }, 12f)
        if (customBgFile() != null) {
            themeCard.add(ghostBtn("Hapus Background Custom", Icon.TRASH) {
                customBgFile()?.delete()
                Store.setCustomBgName(this, "")
                Store.setThemeMode(this, AppearanceLogic.THEME_SYSTEM)
                toast("Background custom dihapus, kembali Ikuti Sistem")
                recreate()
            }, 10f)
        }
        parent.add(themeCard, 14f)
        val listCard = card()
        listCard.add(tv("Mode list profil", 15f, Theme.TEXT, bold = true))
        listCard.add(tv("Petak, Ringkas, Detail, atau Standar.", 12.5f, Theme.MUTED), 3f)
        val currentList = Store.listMode(this)
        AppearanceLogic.listOptions.forEach { (key, label) ->
            listCard.add(menuRow(label, when (key) {
                AppearanceLogic.LIST_GRID -> "Petak 2 kolom"
                AppearanceLogic.LIST_COMPACT -> "Baris padat"
                AppearanceLogic.LIST_DETAIL -> "Kartu lengkap"
                else -> "Kartu standar"
            }, selected = currentList == key) {
                Store.setListMode(this, key)
                toast("Mode list: $label")
                showPage(animate = false)
            }, 10f)
        }
        parent.add(listCard, 14f)

        sectionHeader(parent, Icon.SHIELD, "Keamanan tunnel",
            "Jaga trafik tidak bocor. Ketuk ikon info untuk deskripsi switch.", top = 24f)
        toggleRow(parent, Icon.LOCK, "Kill switch",
            "Bila proxy putus, trafik diblokir di tunnel — tidak bocor lewat koneksi langsung.",
            "killSwitch", true, top = 10f)
        toggleRow(parent, Icon.REFRESH, "Auto-reconnect",
            "Tunnel menyambung ulang otomatis dengan jeda bertahap saat proxy putus.",
            "autoReconnect", true, top = 10f)
        toggleRow(parent, Icon.POWER, "Start on boot",
            "Tunnel mulai otomatis setelah HP restart. Butuh izin VPN sudah pernah diberikan.",
            "startOnBoot", false, top = 10f)

        sectionHeader(parent, Icon.GRID, "Akses cepat",
            "Notifikasi dan tile untuk kontrol tanpa buka aplikasi.", top = 24f)
        val info = card()
        info.add(tv("Notifikasi persisten", 15f, Theme.TEXT, bold = true))
        info.add(tv("Saat tunnel jalan, notifikasi menampilkan status, total trafik, " +
            "jumlah koneksi, dan tombol Stop.", 13f, Theme.MUTED), 4f)
        info.add(tv("Quick Settings tile", 15f, Theme.TEXT, bold = true), 16f)
        info.add(tv("Edit panel Quick Settings Android, tambahkan tile \"Erlandi VPN\" " +
            "untuk start/stop satu ketuk.", 13f, Theme.MUTED), 4f)
        parent.add(info, 14f)
        info.enterAnim(1)

        sectionHeader(parent, Icon.BOLT, "Tentang",
            "Handler otomatis ping terbaik, auto pindah lambat, speed test.", top = 24f)
        val about = card()
        val ar = row()
        val logo = FrameLayout(this).apply {
            background = gradientRounded(intArrayOf(Theme.ACCENT, Theme.ACCENT2), 14f, this@MainActivity)
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f))
        }
        logo.addView(IconView(this, Icon.BOLT, Color.WHITE).apply {
            layoutParams = FrameLayout.LayoutParams(dp(26f), dp(26f), Gravity.CENTER)
        })
        ar.addView(logo)
        val ac = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { leftMargin = dp(14f) }
        }
        ac.addView(tv("Erlandi VPN 1.0 Beta", 15.5f, Theme.TEXT, bold = true))
        ac.addView(tv("Multi-profil • batch import • uji paralel pilihan 2/4/8/16 • auto-region • " +
            "per-app routing • DNS anti-bocor • UDP associate • auto ping • speed test", 12f, Theme.MUTED))
        ar.addView(ac)
        about.addView(ar)
        about.add(tv("Batas jujur: UDP butuh server SOCKS5 yang mendukung UDP ASSOCIATE. " +
            "IPv6 diblokir anti-bocor, bukan diteruskan. Exit IP dicek via HTTP melalui proxy.",
            12.5f, Theme.FAINT), 14f)
        parent.add(about, 14f)
        about.enterAnim(2)
    }
}
