package erlandi.vpn

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.Interpolator
import kotlin.math.*

/** Bahasa desain v4: bersih seperti buatan manusia — warna tenang, satu aksen, tanpa aurora/glow/gradient berlebihan. */
object Theme {
    var BG_TOP = Color.rgb(14, 17, 22)
    var BG_BOT = Color.rgb(14, 17, 22)
    var CARD = Color.rgb(23, 27, 34)
    var CARD_SOFT = Color.rgb(28, 33, 42)
    var GLASS = Color.rgb(28, 33, 42)
    var STROKE = Color.rgb(38, 44, 54)
    var TEXT = Color.rgb(242, 244, 247)
    var MUTED = Color.rgb(154, 163, 178)
    var FAINT = Color.rgb(110, 119, 133)
    var ACCENT = Color.rgb(53, 196, 141)
    var ACCENT2 = Color.rgb(53, 196, 141)
    var ACCENT3 = Color.rgb(217, 164, 65)
    var GREEN = Color.rgb(53, 196, 141)
    var RED = Color.rgb(224, 92, 92)
    var AMBER = Color.rgb(217, 164, 65)
    var INPUT = Color.rgb(18, 21, 27)
    var CUSTOM_BG = false

    fun applyPalette(light: Boolean, customBg: Boolean = false) {
        CUSTOM_BG = customBg
        if (light) {
            BG_TOP = Color.rgb(244, 246, 248); BG_BOT = BG_TOP
            CARD = Color.WHITE; CARD_SOFT = Color.rgb(238, 241, 244)
            GLASS = CARD_SOFT; STROKE = Color.rgb(214, 220, 227)
            TEXT = Color.rgb(22, 27, 34); MUTED = Color.rgb(92, 102, 116)
            FAINT = Color.rgb(130, 140, 154); INPUT = Color.rgb(238, 241, 244)
            ACCENT = Color.rgb(16, 150, 102); ACCENT2 = ACCENT; GREEN = ACCENT
            ACCENT3 = Color.rgb(184, 128, 28); AMBER = ACCENT3
            RED = Color.rgb(200, 60, 60)
        } else {
            // Gelap / custom: kartu sedikit transparan di atas gambar custom.
            BG_TOP = Color.rgb(14, 17, 22); BG_BOT = BG_TOP
            CARD = if (customBg) Color.argb(225, 20, 24, 31) else Color.rgb(23, 27, 34)
            CARD_SOFT = if (customBg) Color.argb(225, 27, 32, 41) else Color.rgb(28, 33, 42)
            GLASS = CARD_SOFT; STROKE = Color.rgb(52, 60, 72)
            TEXT = Color.rgb(242, 244, 247); MUTED = Color.rgb(168, 177, 191)
            FAINT = Color.rgb(122, 131, 146)
            INPUT = if (customBg) Color.argb(225, 17, 20, 26) else Color.rgb(18, 21, 27)
            ACCENT = Color.rgb(53, 196, 141); ACCENT2 = ACCENT; GREEN = ACCENT
            ACCENT3 = Color.rgb(217, 164, 65); AMBER = ACCENT3
            RED = Color.rgb(224, 92, 92)
        }
    }
}

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density).roundToInt()
fun View.dp(v: Float): Int = context.dp(v)

fun rounded(color: Int, radiusDp: Float, ctx: Context, strokeColor: Int = 0, strokeDp: Float = 0f): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = ctx.dp(radiusDp).toFloat()
        setColor(color)
        if (strokeDp > 0f) setStroke(ctx.dp(strokeDp), strokeColor)
    }

fun gradientRounded(colors: IntArray, radiusDp: Float, ctx: Context,
                    orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR): GradientDrawable =
    rounded(colors.firstOrNull() ?: Theme.CARD, radiusDp, ctx, Theme.STROKE, 1f)

fun circle(color: Int): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.OVAL; setColor(color)
}

fun gradientCircle(colors: IntArray): GradientDrawable = circle(colors.firstOrNull() ?: Theme.ACCENT)

/** Background kartu glass + ripple sentuh modern. */
fun cardBg(ctx: Context, radiusDp: Float = 22f, fill: Int = Theme.CARD): Drawable {
    val content = rounded(fill, radiusDp, ctx, Theme.STROKE, 1f)
    val mask = rounded(Color.WHITE, radiusDp, ctx)
    return RippleDrawable(ColorStateList.valueOf(Color.argb(72, 53, 196, 141)), content, mask)
}

fun pillBg(ctx: Context, fill: Int, radiusDp: Float = 999f): Drawable {
    val content = rounded(fill, radiusDp, ctx)
    val mask = rounded(Color.WHITE, radiusDp, ctx)
    return RippleDrawable(ColorStateList.valueOf(Color.argb(90, 53, 196, 141)), content, mask)
}

fun gradientPillBg(ctx: Context, radiusDp: Float = 14f): Drawable {
    val content = rounded(Theme.ACCENT, radiusDp, ctx)
    val mask = rounded(Color.WHITE, radiusDp, ctx)
    return RippleDrawable(ColorStateList.valueOf(Color.argb(90, 255, 255, 255)), content, mask)
}

/** Interpolator spring: overshoot lembut teredam, terasa hidup tidak kaku. */
class SpringInterpolator(private val tension: Float = 0.55f) : Interpolator {
    override fun getInterpolation(t: Float): Float {
        if (t >= 1f) return 1f
        val w = 2.2f * PI.toFloat()
        return 1f - exp(-3.2f * t) * cos(w * tension * t)
    }
}

val SPRING = SpringInterpolator()
val SPRING_SOFT = SpringInterpolator(0.35f)

/** Feedback tekan: skala mengecil halus lalu spring kembali. */
fun View.pressFeedback(scaleTo: Float = 0.96f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(scaleTo).scaleY(scaleTo)
                .alpha(0.72f).setDuration(90).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(320)
                    .setInterpolator(SPRING).start()
        }
        false
    }
}

/** Animasi masuk list: fade + naik + skala, bertahap per item. */
fun View.enterAnim(index: Int, baseDelay: Long = 0) {
    alpha = 0f; translationY = dp(8f).toFloat()
    animate().alpha(1f).translationY(0f)
        .setStartDelay(baseDelay + min(index, 6) * 28L)
        .setDuration(260).setInterpolator(SPRING_SOFT).start()
}

enum class Icon {
    HOME, SERVER, BOLT, ROUTE, GRID, POWER, PLUS, PASTE, PLAY, STOP, EDIT, TRASH, COPY,
    CHECK, X, SEARCH, GAUGE, GLOBE, SHIELD, CLOCK, CHART, LOG, GEAR, PHONE, LOCK,
    ARROW_UP, ARROW_DOWN, REFRESH, DOWNLOAD, UPLOAD, LAYERS, WIFI, DOT
}

/** Ikon vektor digambar sendiri di canvas: konsisten, garis membulat modern. */
class IconView(ctx: Context, private val icon: Icon, private val tint: Int = Theme.TEXT) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    var iconTint: Int = tint
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat(); val h = height.toFloat()
        val u = min(w, h) / 24f
        fun x(v: Float) = (w - 24 * u) / 2 + v * u
        fun y(v: Float) = (h - 24 * u) / 2 + v * u
        p.color = iconTint; p.strokeWidth = 1.9f * u
        fill.color = iconTint
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = c.drawLine(x(x1), y(y1), x(x2), y(y2), p)
        fun circleS(cx: Float, cy: Float, r: Float) = c.drawCircle(x(cx), y(cy), r * u, p)
        fun circleF(cx: Float, cy: Float, r: Float) = c.drawCircle(x(cx), y(cy), r * u, fill)
        fun rectS(l: Float, t: Float, r: Float, b: Float, rad: Float = 2f) =
            c.drawRoundRect(RectF(x(l), y(t), x(r), y(b)), rad * u, rad * u, p)
        fun path(pts: List<Pair<Float, Float>>, close: Boolean = false, filled: Boolean = false) {
            val pa = Path()
            pts.forEachIndexed { i, pt -> if (i == 0) pa.moveTo(x(pt.first), y(pt.second)) else pa.lineTo(x(pt.first), y(pt.second)) }
            if (close) pa.close()
            c.drawPath(pa, if (filled) fill else p)
        }
        fun arc(l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float) =
            c.drawArc(RectF(x(l), y(t), x(r), y(b)), start, sweep, false, p)
        when (icon) {
            Icon.HOME -> { path(listOf(4f to 11f, 12f to 4f, 20f to 11f)); path(listOf(6f to 9.5f, 6f to 20f, 18f to 20f, 18f to 9.5f)); rectS(10f, 14f, 14f, 20f, 1f) }
            Icon.SERVER -> { rectS(4f, 4f, 20f, 10f, 2.5f); rectS(4f, 14f, 20f, 20f, 2.5f); circleF(7.5f, 7f, 1.1f); circleF(7.5f, 17f, 1.1f); line(11f, 7f, 16.5f, 7f); line(11f, 17f, 16.5f, 17f) }
            Icon.BOLT -> path(listOf(13f to 2.5f, 5f to 13.5f, 11f to 13.5f, 10f to 21.5f, 19f to 10.5f, 13f to 10.5f), close = true, filled = true)
            Icon.ROUTE -> { circleS(6f, 19f, 2.6f); circleS(18f, 5f, 2.6f); path(listOf(6f to 16.4f, 6f to 12f, 18f to 12f, 18f to 7.6f)) }
            Icon.GRID -> { rectS(4f, 4f, 10.5f, 10.5f, 2f); rectS(13.5f, 4f, 20f, 10.5f, 2f); rectS(4f, 13.5f, 10.5f, 20f, 2f); rectS(13.5f, 13.5f, 20f, 20f, 2f) }
            Icon.POWER -> { arc(6f, 6f, 18f, 18f, -55f, 290f); line(12f, 3.5f, 12f, 11f) }
            Icon.PLUS -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
            Icon.PASTE -> { rectS(6f, 5f, 18f, 20f, 2.5f); rectS(9.5f, 3f, 14.5f, 7f, 1.5f); line(9.5f, 12f, 14.5f, 12f); line(9.5f, 16f, 13f, 16f) }
            Icon.PLAY -> path(listOf(8f to 5.5f, 18.5f to 12f, 8f to 18.5f), close = true, filled = true)
            Icon.STOP -> c.drawRoundRect(RectF(x(7f), y(7f), x(17f), y(17f)), 2f * u, 2f * u, fill)
            Icon.EDIT -> { path(listOf(5f to 19f, 6.2f to 14.8f, 16.5f to 4.5f, 19.5f to 7.5f, 9.2f to 17.8f), close = true); line(14.5f, 6.5f, 17.5f, 9.5f) }
            Icon.TRASH -> { line(4.5f, 6.5f, 19.5f, 6.5f); path(listOf(7f to 6.5f, 8f to 20f, 16f to 20f, 17f to 6.5f)); line(10f, 10f, 10.3f, 16.5f); line(14f, 10f, 13.7f, 16.5f); path(listOf(9.5f to 6.5f, 9.5f to 4f, 14.5f to 4f, 14.5f to 6.5f)) }
            Icon.COPY -> { rectS(9f, 9f, 20f, 20f, 2.5f); path(listOf(15f to 9f, 15f to 6.5f, 13f to 4.5f, 6.5f to 4.5f, 4.5f to 6.5f, 4.5f to 15f, 6.5f to 17f, 9f to 17f)) }
            Icon.CHECK -> path(listOf(4.5f to 12.5f, 9.5f to 17.5f, 19.5f to 6.5f))
            Icon.X -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            Icon.SEARCH -> { circleS(10.5f, 10.5f, 6f); line(15.2f, 15.2f, 20.5f, 20.5f) }
            Icon.GAUGE -> { arc(4f, 6f, 20f, 20f, 180f, 180f); line(12f, 13f, 16.5f, 8.5f); circleF(12f, 13f, 1.4f) }
            Icon.GLOBE -> { circleS(12f, 12f, 8.5f); line(3.5f, 12f, 20.5f, 12f); arc(8f, 3.5f, 16f, 20.5f, 90f, 180f); arc(8f, 3.5f, 16f, 20.5f, 270f, 180f) }
            Icon.SHIELD -> { path(listOf(12f to 3.5f, 19f to 6f, 19f to 12f, 12f to 20.5f, 5f to 12f, 5f to 6f), close = true); path(listOf(9f to 12f, 11.2f to 14.2f, 15.2f to 9.8f)) }
            Icon.CLOCK -> { circleS(12f, 12f, 8.5f); path(listOf(12f to 7.5f, 12f to 12f, 15.5f to 14f)) }
            Icon.CHART -> { line(4f, 20f, 20f, 20f); path(listOf(5f to 16f, 9.5f to 10.5f, 13f to 13.5f, 19f to 5.5f)); circleF(19f, 5.5f, 1.3f) }
            Icon.LOG -> { line(8f, 6f, 20f, 6f); line(8f, 12f, 20f, 12f); line(8f, 18f, 15f, 18f); circleF(4.5f, 6f, 1.2f); circleF(4.5f, 12f, 1.2f); circleF(4.5f, 18f, 1.2f) }
            Icon.GEAR -> { circleS(12f, 12f, 3.2f); for (a in 0 until 8) { val r = a * PI / 4; line(12f + 6.2f * cos(r).toFloat(), 12f + 6.2f * sin(r).toFloat(), 12f + 8.6f * cos(r).toFloat(), 12f + 8.6f * sin(r).toFloat()) } }
            Icon.PHONE -> { rectS(7f, 3f, 17f, 21f, 2.5f); line(10.5f, 18f, 13.5f, 18f) }
            Icon.LOCK -> { rectS(5.5f, 10.5f, 18.5f, 20f, 2.5f); arc(8f, 4f, 16f, 13f, 180f, 180f); circleF(12f, 15.2f, 1.5f) }
            Icon.ARROW_UP -> { line(12f, 19f, 12f, 5.5f); path(listOf(6f to 11f, 12f to 5f, 18f to 11f)) }
            Icon.ARROW_DOWN -> { line(12f, 5f, 12f, 18.5f); path(listOf(6f to 13f, 12f to 19f, 18f to 13f)) }
            Icon.REFRESH -> { arc(5f, 5f, 19f, 19f, -30f, 300f); path(listOf(19.5f to 4.5f, 19.2f to 9.5f, 14.5f to 8.8f)) }
            Icon.DOWNLOAD -> { line(12f, 4f, 12f, 15f); path(listOf(6.5f to 10f, 12f to 15.5f, 17.5f to 10f)); path(listOf(5f to 19f, 5f to 20f, 19f to 20f, 19f to 19f)) }
            Icon.UPLOAD -> { line(12f, 15f, 12f, 4.5f); path(listOf(6.5f to 9.5f, 12f to 4f, 17.5f to 9.5f)); path(listOf(5f to 19f, 5f to 20f, 19f to 20f, 19f to 19f)) }
            Icon.LAYERS -> { path(listOf(12f to 4f, 20.5f to 8.5f, 12f to 13f, 3.5f to 8.5f), close = true); path(listOf(4.5f to 12.5f, 12f to 16.5f, 19.5f to 12.5f)); path(listOf(4.5f to 16.5f, 12f to 20.5f, 19.5f to 16.5f)) }
            Icon.WIFI -> { arc(4f, 5f, 20f, 19f, 215f, 110f); arc(7.5f, 8.5f, 16.5f, 17f, 215f, 110f); circleF(12f, 17.5f, 1.6f) }
            Icon.DOT -> circleF(12f, 12f, 4f)
        }
    }
}

/** Latar polos v4: satu warna tenang, tanpa glow/aurora. */
class AuroraView(ctx: Context) : View(ctx) {
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        c.drawColor(Theme.BG_TOP)
    }
}

/** Grafik kecepatan mulus: kurva bezier + isian gradien + titik ujung berdenyut. */
class SmoothGraphView(ctx: Context) : View(ctx) {
    private val upHist = ArrayDeque<Float>()
    private val downHist = ArrayDeque<Float>()
    private var animFrac = 1f
    private var pulse = 0f
    private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val gridP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.argb(28, 154, 163, 178); strokeWidth = 1f
    }

    private var pulseAnim: ValueAnimator? = null
    private var pushAnim: ValueAnimator? = null

    init {
        repeat(60) { upHist.addLast(0f); downHist.addLast(0f) }
    }

    // Animator infinite hanya hidup saat view menempel & terlihat;
    // halaman lama tidak menumpuk animator yang terus invalidate.
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (pulseAnim == null) {
            pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600; repeatCount = ValueAnimator.INFINITE
                addUpdateListener { pulse = it.animatedValue as Float; if (isShown) invalidate() }
                start()
            }
        }
    }
    override fun onDetachedFromWindow() {
        pulseAnim?.cancel(); pulseAnim = null
        pushAnim?.cancel(); pushAnim = null
        super.onDetachedFromWindow()
    }

    fun push(up: Float, down: Float) {
        upHist.addLast(up); downHist.addLast(down)
        while (upHist.size > 60) upHist.removeFirst()
        while (downHist.size > 60) downHist.removeFirst()
        animFrac = 0f
        pushAnim?.cancel()
        pushAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480
            addUpdateListener { animFrac = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        for (i in 1..3) {
            val gy = h * i / 4f
            c.drawLine(0f, gy, w, gy, gridP)
        }
        val maxV = maxOf(upHist.maxOrNull() ?: 1f, downHist.maxOrNull() ?: 1f, 8192f) * 1.15f
        fun series(hist: ArrayDeque<Float>, color: Int, fillAlpha: Int) {
            val pts = hist.mapIndexed { i, v ->
                val x = w * i / 59f
                val y = h - (v / maxV) * (h - dp(18f)) - dp(8f)
                x to y
            }
            val path = Path()
            path.moveTo(pts[0].first, pts[0].second)
            for (i in 1 until pts.size) {
                val mx = (pts[i - 1].first + pts[i].first) / 2f
                path.cubicTo(mx, pts[i - 1].second, mx, pts[i].second, pts[i].first, pts[i].second)
            }
            val fillPath = Path(path)
            fillPath.lineTo(w, h); fillPath.lineTo(0f, h); fillPath.close()
            fillP.shader = LinearGradient(0f, 0f, 0f, h,
                Color.argb(fillAlpha, Color.red(color), Color.green(color), Color.blue(color)),
                Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawPath(fillPath, fillP)
            lineP.color = color; lineP.strokeWidth = dp(2.2f).toFloat()
            lineP.setShadowLayer(dp(6f).toFloat(), 0f, 0f, Color.argb(160, Color.red(color), Color.green(color), Color.blue(color)))
            c.drawPath(path, lineP)
            lineP.clearShadowLayer()
            val last = pts.last()
            dotP.color = Color.argb((90 * (1f - pulse)).toInt(), Color.red(color), Color.green(color), Color.blue(color))
            c.drawCircle(last.first - dp(2f), last.second, dp(5f) + pulse * dp(9f), dotP)
            dotP.color = color
            c.drawCircle(last.first - dp(2f), last.second, dp(3.6f).toFloat(), dotP)
            dotP.color = Color.WHITE
            c.drawCircle(last.first - dp(2f), last.second, dp(1.6f).toFloat(), dotP)
        }
        series(downHist, Theme.ACCENT2, 70)
        series(upHist, Theme.ACCENT3, 46)
    }
}

/** Tombol connect bundar besar: cincin gradien, denyut saat connecting/running. */
class ConnectButtonView(ctx: Context) : View(ctx) {
    var mode: Int = 0 // 0 off, 1 connecting, 2 on
        set(v) { if (field != v) { field = v; invalidate() } }
    private var pulse = 0f
    private var spin = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val iconP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Color.WHITE
    }

    private var pulseAnim: ValueAnimator? = null

    init {
        isClickable = true
        pressFeedback(0.94f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (pulseAnim == null) {
            pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1800; repeatCount = ValueAnimator.INFINITE
                addUpdateListener {
                    pulse = it.animatedValue as Float
                    spin = (spin + 2.4f) % 360f
                    if (isShown && mode != 0) invalidate()
                }
                start()
            }
        }
    }
    override fun onDetachedFromWindow() {
        pulseAnim?.cancel(); pulseAnim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f
        if (mode != 0) {
            for (i in 0..1) {
                val f = (pulse + i * 0.5f) % 1f
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(2f).toFloat()
                p.color = Color.argb((70 * (1f - f)).toInt(), 53, 196, 141)
                c.drawCircle(cx, cy, r * (0.72f + 0.26f * f), p)
            }
        }
        val coreR = r * 0.70f
        p.style = Paint.Style.FILL
        p.shader = null
        p.color = if (mode == 0) Color.rgb(38, 44, 54) else Theme.ACCENT
        c.drawCircle(cx, cy, coreR, p)
        ringP.strokeWidth = dp(3f).toFloat()
        ringP.color = if (mode == 0) Theme.STROKE else Theme.ACCENT
        if (mode == 1) {
            c.save(); c.rotate(spin, cx, cy)
            c.drawArc(RectF(cx-coreR-dp(7f),cy-coreR-dp(7f),cx+coreR+dp(7f),cy+coreR+dp(7f)),-90f,110f,false,ringP)
            c.restore()
        } else {
            c.drawCircle(cx, cy, coreR + dp(7f), ringP)
        }
        iconP.strokeWidth = dp(4f).toFloat()
        iconP.alpha = if (mode == 0) 190 else 255
        val ir = coreR * 0.42f
        c.drawArc(RectF(cx - ir, cy - ir + dp(3f), cx + ir, cy + ir + dp(3f)), -52f, 284f, false, iconP)
        c.drawLine(cx, cy - ir - dp(2f), cx, cy - dp(2f), iconP)
    }
}

/** Toggle modern animasi: track gradien + knob spring. */
class ModernToggle(ctx: Context) : View(ctx) {
    var checked: Boolean = false
        set(v) { if (field != v) { field = v; animateTo(if (v) 1f else 0f) } }
    var onChange: ((Boolean) -> Unit)? = null
    private var frac = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        setOnClickListener {
            checked = !checked
            onChange?.invoke(checked)
        }
        pressFeedback(0.92f)
    }

    fun setCheckedInstant(v: Boolean) { checked = v; frac = if (v) 1f else 0f; invalidate() }

    private var toggleAnim: ValueAnimator? = null
    private fun animateTo(target: Float) {
        val from = frac
        toggleAnim?.cancel()
        toggleAnim = ValueAnimator.ofFloat(from, target).apply {
            duration = 340; interpolator = SPRING
            addUpdateListener { frac = it.animatedValue as Float; invalidate() }
            start()
        }
    }
    override fun onDetachedFromWindow() {
        toggleAnim?.cancel(); toggleAnim = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        setMeasuredDimension(dp(48f), dp(28f))
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat(); val h = height.toFloat()
        val off = Color.rgb(52, 59, 70)
        val onA = Theme.ACCENT; val onB = Theme.ACCENT2
        fun mix(a: Int, b: Int, f: Float): Int = Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt())
        p.style = Paint.Style.FILL
        p.color = mix(off, onA, frac)
        c.drawRoundRect(RectF(0f, 0f, w, h), h / 2, h / 2, p)
        p.shader = null
        val knobR = h / 2 - dp(3.5f)
        val kx = h / 2 + (w - h) * frac.coerceIn(0f, 1f)
        p.color = Color.WHITE
        p.setShadowLayer(dp(4f).toFloat(), 0f, dp(1.5f).toFloat(), Color.argb(140, 0, 0, 0))
        c.drawCircle(kx, h / 2, knobR, p)
        p.clearShadowLayer()
    }
}

/** Progress bar batch: track glass + isian gradien animasi + shimmer. */
class ModernProgress(ctx: Context) : View(ctx) {
    var fraction: Float = 0f
        set(v) {
            val target = v.coerceIn(0f, 1f)
            if (target == field) return
            val from = field; field = target
            fracAnim?.cancel()
            fracAnim = ValueAnimator.ofFloat(from, target).apply {
                duration = 420; interpolator = SPRING_SOFT
                addUpdateListener { shown = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    private var shown = 0f
    private var shimmer = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private var shimmerAnim: ValueAnimator? = null
    private var fracAnim: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (shimmerAnim == null) {
            shimmerAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1400; repeatCount = ValueAnimator.INFINITE
                addUpdateListener { shimmer = it.animatedValue as Float; if (isShown && fraction in 0.01f..0.99f) invalidate() }
                start()
            }
        }
    }
    override fun onDetachedFromWindow() {
        shimmerAnim?.cancel(); shimmerAnim = null
        fracAnim?.cancel(); fracAnim = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(wSpec), dp(10f))
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.FILL
        p.color = Theme.STROKE
        c.drawRoundRect(RectF(0f, 0f, w, h), h / 2, h / 2, p)
        val fw = w * shown.coerceIn(0f, 1f)
        if (fw > h * 0.6f) {
            p.color = Theme.ACCENT
            c.drawRoundRect(RectF(0f, 0f, fw, h), h / 2, h / 2, p)
            p.shader = null
            if (fraction in 0.01f..0.99f) {
                val sx = fw * shimmer
                p.color = Color.argb(90, 255, 255, 255)
                c.save()
                c.clipRect(0f, 0f, fw, h)
                c.drawRoundRect(RectF(sx - dp(18f), 0f, sx + dp(18f), h), h / 2, h / 2, p)
                c.restore()
            }
        }
    }
}

/** Gauge speed test modern: busur gradien animasi + angka Mbps besar. */
class SpeedGaugeView(ctx: Context) : View(ctx) {
    var mbps: Double = 0.0
        set(v) {
            val target = v.coerceAtLeast(0.0)
            if (kotlin.math.abs(target - field) < 0.01) { field = target; shown = target; invalidate(); return }
            val from = shown; field = target
            gaugeAnim?.cancel()
            gaugeAnim = ValueAnimator.ofFloat(from.toFloat(), target.toFloat()).apply {
                duration = 520; interpolator = SPRING_SOFT
                addUpdateListener { shown = (it.animatedValue as Float).toDouble(); invalidate() }
                start()
            }
        }
    var label: String = "Mbps"
    private var gaugeAnim: ValueAnimator? = null
    private var shown = 0.0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.TEXT; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.MUTED; textAlign = Paint.Align.CENTER
    }
    // Skala log agar 1..1000 Mbps terbaca dalam satu busur.
    private fun fraction(v: Double): Float =
        (ln(1.0 + v.coerceAtLeast(0.0)) / ln(1.0 + 1000.0)).toFloat().coerceIn(0f, 1f)

    override fun onDetachedFromWindow() {
        gaugeAnim?.cancel(); gaugeAnim = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(wSpec), dp(150f))
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h * 0.62f
        val r = min(w * 0.36f, h * 0.52f)
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = dp(13f).toFloat()
        p.color = Theme.STROKE; p.shader = null
        c.drawArc(rect, 150f, 240f, false, p)
        val sweep = 240f * fraction(shown)
        if (sweep > 1f) {
            p.color = Theme.ACCENT
            c.drawArc(rect, 150f, sweep, false, p)
            p.shader = null
            val ang = Math.toRadians((150f + sweep).toDouble())
            p.style = Paint.Style.FILL; p.color = Color.WHITE
            c.drawCircle(cx + r * cos(ang).toFloat(), cy + r * sin(ang).toFloat(),
                dp(6f).toFloat(), p)
        }
        textP.textSize = dp(34f).toFloat()
        val num = when {
            shown <= 0.0 -> "0"
            shown < 10.0 -> String.format("%.2f", shown)
            shown < 100.0 -> String.format("%.1f", shown)
            else -> String.format("%.0f", shown)
        }
        c.drawText(num, cx, cy + dp(6f), textP)
        subP.textSize = dp(12f).toFloat()
        c.drawText(label, cx, cy + dp(26f), subP)
    }
}
