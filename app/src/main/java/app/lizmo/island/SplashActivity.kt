package app.lizmo.island

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Full-screen Avengers: Doomsday launch splash featuring live emerald equalizer bars,
 * animated bottom energy waves, and a real progress bar before opening MainActivity.
 */
class SplashActivity : Activity() {

    private val h = Handler(Looper.getMainLooper())
    private var navigated = false
    private lateinit var eqView: SplashEqualizerView
    private lateinit var progressView: DoomsdayProgressBar
    private lateinit var waveView: EnergyWaveView
    private lateinit var progressAnimator: ValueAnimator

    private val launchMainTask = Runnable { proceedToMain() }

    private fun dp(v: Int): Int = LizmoUi.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#020B07")
        window.navigationBarColor = Color.parseColor("#020705")

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#020907"))
            setOnClickListener { proceedToMain() }
        }

        // Full-bleed Doomsday artwork cropped to keep the hood clear near the top edge
        val heroBg = TopCropImageView(this).apply {
            setImageResource(R.drawable.splash_doomsday_bg)
        }
        root.addView(heroBg, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Subtle emerald bottom energy ribbons matching the reference glow
        waveView = EnergyWaveView(this)
        root.addView(waveView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(96),
            Gravity.BOTTOM
        ))

        // Foreground lockup anchored in the darkened lower third
        val stack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), 0, dp(28), dp(46))
        }

        eqView = SplashEqualizerView(this)
        stack.addView(eqView, LinearLayout.LayoutParams(dp(58), dp(40)).apply {
            bottomMargin = dp(8)
        })

        val brand = TextView(this).apply {
            text = "Lizmo"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            letterSpacing = -0.02f
            setShadowLayer(18f, 0f, 3f, Color.parseColor("#7018E08F"))
            gravity = Gravity.CENTER
        }
        stack.addView(brand)

        val subtitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(28))
        }
        fun lineRule() = View(this).apply {
            setBackgroundColor(Color.parseColor("#78B7C8BF"))
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(1).coerceAtLeast(1))
        }
        val subtitle = TextView(this).apply {
            text = "MUSIC APP"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#C7D7CF"))
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.28f
            setPadding(dp(12), 0, dp(12), 0)
        }
        subtitleRow.addView(lineRule())
        subtitleRow.addView(subtitle)
        subtitleRow.addView(lineRule())
        stack.addView(subtitleRow)

        val loadingLabel = TextView(this).apply {
            text = "Loading your music..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Color.parseColor("#E3EDE8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }
        stack.addView(loadingLabel)

        val barWidth = (resources.displayMetrics.widthPixels * 0.72f).toInt().coerceAtMost(dp(290))
        progressView = DoomsdayProgressBar(this)
        stack.addView(progressView, LinearLayout.LayoutParams(barWidth, dp(14)))

        root.addView(stack, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ))

        setContentView(root)

        eqView.start()
        waveView.start()
        progressAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1750L
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { progressView.setProgress(it.animatedValue as Float) }
            start()
        }
        h.postDelayed(launchMainTask, 1950L)
    }

    private fun proceedToMain() {
        if (navigated) return
        navigated = true
        h.removeCallbacks(launchMainTask)
        startActivity(Intent(this, MainActivity::class.java))
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, android.R.anim.fade_in, android.R.anim.fade_out)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
        finish()
    }

    override fun onDestroy() {
        h.removeCallbacks(launchMainTask)
        if (::progressAnimator.isInitialized) progressAnimator.cancel()
        if (::eqView.isInitialized) eqView.stop()
        if (::waveView.isInitialized) waveView.stop()
        super.onDestroy()
    }
}

/**
 * Scales the Doomsday artwork edge-to-edge while preserving top alignment so tall screens never crop the hood.
 */
private class TopCropImageView(ctx: Context) : ImageView(ctx) {
    init {
        scaleType = ScaleType.MATRIX
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyTopCrop()
    }

    override fun setFrame(l: Int, t: Int, r: Int, b: Int): Boolean {
        val changed = super.setFrame(l, t, r, b)
        applyTopCrop()
        return changed
    }

    private fun applyTopCrop() {
        val d = drawable ?: return
        val vw = width - paddingLeft - paddingRight
        val vh = height - paddingTop - paddingBottom
        if (vw <= 0 || vh <= 0 || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) return

        val scale = max(vw.toFloat() / d.intrinsicWidth, vh.toFloat() / d.intrinsicHeight)
        val dx = (vw - d.intrinsicWidth * scale) * 0.5f
        imageMatrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, 0f)
        }
    }
}

/**
 * Animated 5-bar glowing emerald equalizer centered above the Lizmo wordmark.
 */
private class SplashEqualizerView(ctx: Context) : View(ctx) {
    private val density = ctx.resources.displayMetrics.density
    private val baseRatios = floatArrayOf(0.36f, 0.72f, 1.0f, 0.74f, 0.38f)
    private val phases = floatArrayOf(0.0f, 1.1f, 2.3f, 0.7f, 1.8f)
    private var tick = 0f

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3B18E08F")
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val glowRect = RectF()

    private val anim = ValueAnimator.ofFloat(0f, (2f * PI).toFloat()).apply {
        duration = 1100L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            tick = it.animatedValue as Float
            invalidate()
        }
    }

    fun start() { if (!anim.isRunning) anim.start() }
    fun stop() { anim.cancel() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        barPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.parseColor("#88FFB9"),
            Color.parseColor("#18E08F"),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val barW = 4.6f * density
        val gap = (width - barW * 5f) / 4f
        val cy = height * 0.5f
        val maxH = height * 0.92f
        val glowPad = 2.6f * density

        for (i in 0 until 5) {
            val wave = 0.76f + 0.24f * sin((tick + phases[i]).toDouble()).toFloat()
            val bh = maxH * baseRatios[i] * wave
            val left = i * (barW + gap)
            val top = cy - bh * 0.5f
            val r = barW * 0.5f

            glowRect.set(left - glowPad, top - glowPad, left + barW + glowPad, top + bh + glowPad)
            canvas.drawRoundRect(glowRect, r + glowPad, r + glowPad, glowPaint)

            rect.set(left, top, left + barW, top + bh)
            canvas.drawRoundRect(rect, r, r, barPaint)
        }
    }
}

/**
 * Glowing emerald capsule progress bar matching the Doomsday splash aesthetic.
 */
private class DoomsdayProgressBar(ctx: Context) : View(ctx) {
    private val density = ctx.resources.displayMetrics.density
    private var progress = 0f

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8C050B08")
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7896CEB2")
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4218E08F")
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val trackRect = RectF()
    private val fillRect = RectF()
    private val glowRect = RectF()

    fun setProgress(value: Float) {
        progress = value.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fillPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(
                Color.parseColor("#10B981"),
                Color.parseColor("#18E08F"),
                Color.parseColor("#92FFC0")
            ),
            null,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val pad = 2f * density
        val radius = (height - pad * 2f) * 0.5f
        trackRect.set(pad, pad, width - pad, height - pad)
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)
        canvas.drawRoundRect(trackRect, radius, radius, strokePaint)

        val innerPad = 1.5f * density
        val avail = (trackRect.width() - innerPad * 2f).coerceAtLeast(0f)
        val fillW = (avail * progress).coerceAtLeast(if (progress > 0.02f) radius * 1.4f else 0f)
        if (fillW > 0f) {
            fillRect.set(
                trackRect.left + innerPad,
                trackRect.top + innerPad,
                (trackRect.left + innerPad + fillW).coerceAtMost(trackRect.right - innerPad),
                trackRect.bottom - innerPad
            )
            glowRect.set(fillRect.left - pad, fillRect.top - pad, fillRect.right + pad, fillRect.bottom + pad)
            canvas.drawRoundRect(glowRect, radius, radius, glowPaint)
            canvas.drawRoundRect(fillRect, radius, radius, fillPaint)
        }
    }
}

/**
 * Dual glowing emerald sine ribbons drifting softly across the bottom edge of the splash screen.
 */
private class EnergyWaveView(ctx: Context) : View(ctx) {
    private val density = ctx.resources.displayMetrics.density
    private var phase = 0f

    private val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        color = Color.parseColor("#6E18E08F")
    }
    private val p1Glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 8f * density
        color = Color.parseColor("#2418E08F")
    }
    private val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.parseColor("#4810B981")
    }
    private val path1 = Path()
    private val path2 = Path()

    private val anim = ValueAnimator.ofFloat(0f, (2f * PI).toFloat()).apply {
        duration = 2800L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun start() { if (!anim.isRunning) anim.start() }
    fun stop() { anim.cancel() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val yBase1 = h * 0.62f
        val yBase2 = h * 0.72f
        val amp = 14f * density

        path1.reset()
        path2.reset()
        val steps = 28
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val x = w * t
            val y1 = yBase1 + sin(t * 2.2f * PI + phase).toFloat() * amp
            val y2 = yBase2 + sin(t * 2.6f * PI - phase * 0.9f + 1.1f).toFloat() * (amp * 0.85f)
            if (i == 0) {
                path1.moveTo(x, y1)
                path2.moveTo(x, y2)
            } else {
                path1.lineTo(x, y1)
                path2.lineTo(x, y2)
            }
        }
        canvas.drawPath(path1, p1Glow)
        canvas.drawPath(path1, p1)
        canvas.drawPath(path2, p2)
    }
}
