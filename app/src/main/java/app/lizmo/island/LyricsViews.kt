package app.lizmo.island

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.Bidi
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val LINE_LEAD_MS = 120L
private const val WORD_LEAD_MS = 60L
private const val MANUAL_PAUSE_MS = 2600L

fun findActiveLineIdx(lines: List<Line>, posMs: Long): Int {
    val t = posMs + LINE_LEAD_MS
    var idx = -1
    for (i in lines.indices) {
        if (lines[i].t <= t) idx = i else break
    }
    return idx
}

private fun isRtlText(s: String): Boolean {
    if (s.isEmpty()) return false
    for (c in s) {
        if (c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\u0590'..'\u05FF') return true
    }
    return Bidi.requiresBidi(s.toCharArray(), 0, s.length)
}

private fun isCjkChar(s: String): Boolean {
    val c = s.firstOrNull() ?: return false
    return c in '\u3040'..'\u30FF' || c in '\u31F0'..'\u31FF' || c in '\u4E00'..'\u9FFF'
}

/**
 * Renders a single wrapped lyric line with 60fps word-by-word feathered gradient sweep.
 * Layout metrics remain identical across PAST, ACTIVE, and FUTURE states so scale animations
 * never trigger text reflow jitter.
 */
class WordLineView(ctx: Context) : View(ctx) {
    enum class State { PAST, ACTIVE, FUTURE }

    private data class PlacedWord(
        val word: Word,
        val x: Float,
        val baselineY: Float,
        val w: Float
    )

    private val density = resources.displayMetrics.density
    private fun dpF(v: Float) = v * density
    private fun spF(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = spF(15f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private var line: Line? = null
    private var displayWords: List<Word> = emptyList()
    private var fallbackText: String = ""
    private var rtl = false
    private var placed: List<PlacedWord> = emptyList()
    private var layoutWidth = -1
    private var measuredH = 0

    var lineState: State = State.FUTURE
        private set
    private var posMs: Long = 0L

    private var activeColor = Color.WHITE
    private var dimColor = Color.argb(88, 255, 255, 255)
    private var pastColor = Color.argb(112, 255, 255, 255)
    private var futureColor = Color.argb(96, 255, 255, 255)
    private var glowColor = Color.argb(140, 124, 92, 255)

    private val featherPx = dpF(10f)
    private var ltrShader = buildLtrShader()
    private var rtlShader = buildRtlShader()
    private val shaderMatrix = Matrix()

    init {
        setPadding(dpF(8f).toInt(), dpF(3f).toInt(), dpF(8f).toInt(), dpF(3f).toInt())
        scaleX = 0.90f
        scaleY = 0.90f
        alpha = 0.62f
    }

    private fun buildLtrShader() = LinearGradient(
        0f, 0f, featherPx, 0f, activeColor, dimColor, Shader.TileMode.CLAMP
    )

    private fun buildRtlShader() = LinearGradient(
        featherPx, 0f, 0f, 0f, activeColor, dimColor, Shader.TileMode.CLAMP
    )

    fun setThemeColors(active: Int, dim: Int, past: Int, future: Int, glow: Int) {
        if (active == activeColor && dim == dimColor && past == pastColor && future == futureColor && glow == glowColor) {
            return
        }
        activeColor = active
        dimColor = dim
        pastColor = past
        futureColor = future
        glowColor = glow
        ltrShader = buildLtrShader()
        rtlShader = buildRtlShader()
        invalidate()
    }

    fun setContent(l: Line, useEnglish: Boolean) {
        val text = if (useEnglish && l.en.isNotBlank()) l.en else l.text
        val words = if (useEnglish && l.en.isNotBlank()) {
            if (l.enWords.isNotEmpty()) l.enWords else LrcParser.buildEstimatedWords(text, l.t, l.end)
        } else l.words

        if (line === l && fallbackText == text && displayWords === words) return
        line = l
        fallbackText = text
        displayWords = words
        rtl = isRtlText(text)
        layoutWidth = -1
        requestLayout()
        invalidate()
    }

    fun setState(next: State, animate: Boolean) {
        if (lineState == next) return
        lineState = next
        val targetScale = if (next == State.ACTIVE) 1.0f else 0.90f
        val targetAlpha = when (next) {
            State.ACTIVE -> 1.0f
            State.PAST -> 0.45f
            State.FUTURE -> 0.62f
        }
        animate().cancel()
        if (animate && width > 0) {
            pivotX = width / 2f
            pivotY = height / 2f
            animate().scaleX(targetScale).scaleY(targetScale).alpha(targetAlpha).setDuration(260L).start()
        } else {
            scaleX = targetScale
            scaleY = targetScale
            alpha = targetAlpha
        }
        invalidate()
    }

    fun updatePos(ms: Long) {
        if (posMs != ms) {
            posMs = ms
            if (lineState == State.ACTIVE) invalidate()
        }
    }

    private data class UnitItem(val words: List<Word>, val widths: List<Float>, val totalW: Float, val spaceAfter: Boolean)

    private fun relayout(availW: Int) {
        layoutWidth = availW
        val innerW = max(1f, (availW - paddingLeft - paddingRight).toFloat())
        val fm = paint.fontMetrics
        val lineH = (fm.descent - fm.ascent) * 1.18f

        if (fallbackText.isEmpty()) {
            val w = paint.measureText("\u266A \u2022 \u266A")
            val x = paddingLeft + (innerW - w) / 2f
            val baseY = paddingTop - fm.ascent
            placed = listOf(PlacedWord(Word(0L, 100L, "\u266A \u2022 \u266A", false), x, baseY, w))
            measuredH = (paddingTop + paddingBottom + lineH).roundToInt()
            return
        }

        val words = if (displayWords.isNotEmpty()) displayWords else listOf(Word(line?.t ?: 0L, 1000L, fallbackText, false))
        val spaceW = paint.measureText(" ")

        // Group non-spaced non-CJK syllables so words never split mid-word across lines
        val units = ArrayList<UnitItem>()
        val buf = ArrayList<Word>()
        fun flush(spaceAfter: Boolean) {
            if (buf.isEmpty()) return
            val ws = buf.toList()
            val widths = ws.map { paint.measureText(it.text) }
            units.add(UnitItem(ws, widths, widths.sum(), spaceAfter))
            buf.clear()
        }
        for (i in words.indices) {
            val w = words[i]
            if (isCjkChar(w.text)) {
                flush(false)
                val ww = paint.measureText(w.text)
                units.add(UnitItem(listOf(w), listOf(ww), ww, w.space))
                continue
            }
            buf.add(w)
            if (w.space || i == words.lastIndex) flush(w.space)
        }

        // Greedy wrap into rows
        val rows = ArrayList<MutableList<UnitItem>>()
        val rowWidths = ArrayList<Float>()
        var curRow = ArrayList<UnitItem>()
        var curW = 0f

        for (u in units) {
            val addSpace = if (curRow.isEmpty()) 0f else if (curRow.last().spaceAfter) spaceW else 0f
            if (curRow.isNotEmpty() && curW + addSpace + u.totalW > innerW) {
                rows.add(curRow)
                rowWidths.add(curW)
                curRow = ArrayList()
                curW = 0f
            }
            val leadSpace = if (curRow.isEmpty()) 0f else if (curRow.last().spaceAfter) spaceW else 0f
            curRow.add(u)
            curW += leadSpace + u.totalW
        }
        if (curRow.isNotEmpty()) {
            rows.add(curRow)
            rowWidths.add(curW)
        }

        val out = ArrayList<PlacedWord>(words.size)
        for (ri in rows.indices) {
            val row = rows[ri]
            val rw = rowWidths[ri]
            val baseY = paddingTop - fm.ascent + ri * lineH
            if (!rtl) {
                var x = paddingLeft + (innerW - rw) / 2f
                for (ui in row.indices) {
                    val u = row[ui]
                    for (wi in u.words.indices) {
                        val ww = u.widths[wi]
                        out.add(PlacedWord(u.words[wi], x, baseY, ww))
                        x += ww
                    }
                    if (ui < row.lastIndex && u.spaceAfter) x += spaceW
                }
            } else {
                var xRight = paddingLeft + (innerW + rw) / 2f
                for (ui in row.indices) {
                    val u = row[ui]
                    for (wi in u.words.indices) {
                        val ww = u.widths[wi]
                        xRight -= ww
                        out.add(PlacedWord(u.words[wi], xRight, baseY, ww))
                    }
                    if (ui < row.lastIndex && u.spaceAfter) xRight -= spaceW
                }
            }
        }
        placed = out
        measuredH = (paddingTop + paddingBottom + max(1, rows.size) * lineH).roundToInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        if (w > 0 && w != layoutWidth) {
            relayout(w)
        }
        setMeasuredDimension(w, max(dpF(24f).roundToInt(), measuredH))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pivotX = w / 2f
        pivotY = h / 2f
    }

    override fun onDraw(canvas: Canvas) {
        if (placed.isEmpty()) return

        if (fallbackText.isEmpty()) {
            paint.shader = null
            paint.clearShadowLayer()
            paint.color = if (lineState == State.ACTIVE) activeColor else dimColor
            val pw = placed[0]
            canvas.drawText(pw.word.text, pw.x, pw.baselineY, paint)
            return
        }

        if (lineState != State.ACTIVE) {
            paint.shader = null
            paint.clearShadowLayer()
            paint.color = if (lineState == State.PAST) pastColor else futureColor
            for (pw in placed) {
                canvas.drawText(pw.word.text, pw.x, pw.baselineY, paint)
            }
            return
        }

        val glowR = dpF(6f)
        for (pw in placed) {
            val w = pw.word
            val raw = ((posMs - w.t).toFloat() / max(1L, w.d).toFloat())
            when {
                raw <= 0f -> {
                    paint.shader = null
                    paint.clearShadowLayer()
                    paint.color = dimColor
                    canvas.drawText(w.text, pw.x, pw.baselineY, paint)
                }
                raw >= 1f -> {
                    paint.shader = null
                    paint.setShadowLayer(glowR, 0f, 0f, glowColor)
                    paint.color = activeColor
                    canvas.drawText(w.text, pw.x, pw.baselineY, paint)
                }
                else -> {
                    val dx = if (!rtl) {
                        pw.x + (pw.w + featherPx) * raw - featherPx
                    } else {
                        pw.x + pw.w - (pw.w + featherPx) * raw
                    }
                    shaderMatrix.setTranslate(dx, 0f)
                    val sh = if (!rtl) ltrShader else rtlShader
                    sh.setLocalMatrix(shaderMatrix)
                    paint.shader = sh
                    paint.clearShadowLayer()
                    val liftY = -dpF(1.3f) * sin(raw * Math.PI).toFloat()
                    canvas.drawText(w.text, pw.x, pw.baselineY + liftY, paint)
                }
            }
        }
        paint.shader = null
        paint.clearShadowLayer()
    }
}

/**
 * Single-line word-synced lyric renderer for the collapsed Dynamic Island pill.
 */
class PillLyricView(ctx: Context) : View(ctx) {
    private val density = resources.displayMetrics.density
    private fun dpF(v: Float) = v * density
    private fun spF(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = spF(13f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private data class PlacedWord(val word: Word, val x: Float, val w: Float, val text: String)

    private var lines: List<Line> = emptyList()
    private var useEnglish = false
    private var posProvider: () -> Long = { 0L }
    private var curLineIdx = -2
    private var curText = ""
    private var rtl = false
    private var placed: List<PlacedWord> = emptyList()
    private var layoutW = -1

    private var activeColor = Color.WHITE
    private var dimColor = Color.argb(92, 255, 255, 255)
    private val featherPx = dpF(8f)
    private var ltrShader = LinearGradient(0f, 0f, featherPx, 0f, activeColor, dimColor, Shader.TileMode.CLAMP)
    private var rtlShader = LinearGradient(featherPx, 0f, 0f, 0f, activeColor, dimColor, Shader.TileMode.CLAMP)
    private val shaderMatrix = Matrix()

    private var activeRunning = false
    private var posMs = 0L

    private val frameTask = object : Runnable {
        override fun run() {
            if (!activeRunning) return
            step(posProvider())
            postOnAnimation(this)
        }
    }

    fun setPosProvider(p: () -> Long) {
        posProvider = p
    }

    fun setThemeColors(active: Int, dim: Int) {
        if (active == activeColor && dim == dimColor) return
        activeColor = active
        dimColor = dim
        ltrShader = LinearGradient(0f, 0f, featherPx, 0f, activeColor, dimColor, Shader.TileMode.CLAMP)
        rtlShader = LinearGradient(featherPx, 0f, 0f, 0f, activeColor, dimColor, Shader.TileMode.CLAMP)
        invalidate()
    }

    fun setLines(newLines: List<Line>, english: Boolean) {
        lines = newLines
        useEnglish = english
        curLineIdx = -2
        layoutW = -1
        step(posProvider())
    }

    fun setRunning(run: Boolean) {
        if (activeRunning == run) return
        activeRunning = run
        removeCallbacks(frameTask)
        if (run) {
            step(posProvider())
            postOnAnimation(frameTask)
        }
    }

    fun step(pos: Long) {
        posMs = pos + WORD_LEAD_MS
        val idx = findActiveLineIdx(lines, pos)
        val l = if (idx >= 0) lines[idx] else null
        val txt = if (l == null) "" else if (useEnglish && l.en.isNotBlank()) l.en else l.text
        if (idx != curLineIdx || txt != curText) {
            curLineIdx = idx
            curText = txt
            rtl = isRtlText(txt)
            layoutW = -1
            if (width > 0) relayout(width)
        }
        invalidate()
    }

    private fun relayout(w: Int) {
        layoutW = w
        val l = if (curLineIdx >= 0) lines.getOrNull(curLineIdx) else null
        if (l == null || curText.isBlank()) {
            placed = emptyList()
            return
        }
        val words = if (useEnglish && l.en.isNotBlank()) {
            if (l.enWords.isNotEmpty()) l.enWords else LrcParser.buildEstimatedWords(curText, l.t, l.end)
        } else if (l.words.isNotEmpty()) l.words else listOf(Word(l.t, 1000L, curText, false))

        val spaceW = paint.measureText(" ")
        val ellipsis = "\u2026"
        val ellW = paint.measureText(ellipsis)
        val maxW = max(1f, w.toFloat())
        val out = ArrayList<PlacedWord>(words.size)

        if (!rtl) {
            var x = 0f
            for (i in words.indices) {
                val wd = words[i]
                val ww = paint.measureText(wd.text)
                val needEll = i < words.lastIndex
                val limit = if (needEll) maxW - ellW else maxW
                if (x + ww > limit && out.isNotEmpty()) {
                    out.add(PlacedWord(Word(wd.t, 1L, ellipsis, false), x, ellW, ellipsis))
                    break
                }
                out.add(PlacedWord(wd, x, ww, wd.text))
                x += ww + if (wd.space) spaceW else 0f
            }
        } else {
            var xRight = maxW
            for (i in words.indices) {
                val wd = words[i]
                val ww = paint.measureText(wd.text)
                val needEll = i < words.lastIndex
                val limit = if (needEll) ellW else 0f
                if (xRight - ww < limit && out.isNotEmpty()) {
                    out.add(PlacedWord(Word(wd.t, 1L, ellipsis, false), xRight - ellW, ellW, ellipsis))
                    break
                }
                xRight -= ww
                out.add(PlacedWord(wd, xRight, ww, wd.text))
                if (wd.space) xRight -= spaceW
            }
        }
        placed = out
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val fm = paint.fontMetrics
        val h = (fm.descent - fm.ascent + dpF(2f)).roundToInt()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) relayout(w)
    }

    override fun onDraw(canvas: Canvas) {
        if (placed.isEmpty()) return
        val fm = paint.fontMetrics
        val baseY = (height - fm.ascent - fm.descent) / 2f
        for (pw in placed) {
            val w = pw.word
            val raw = (posMs - w.t).toFloat() / max(1L, w.d).toFloat()
            when {
                raw <= 0f -> {
                    paint.shader = null
                    paint.color = dimColor
                    canvas.drawText(pw.text, pw.x, baseY, paint)
                }
                raw >= 1f -> {
                    paint.shader = null
                    paint.color = activeColor
                    canvas.drawText(pw.text, pw.x, baseY, paint)
                }
                else -> {
                    val dx = if (!rtl) {
                        pw.x + (pw.w + featherPx) * raw - featherPx
                    } else {
                        pw.x + pw.w - (pw.w + featherPx) * raw
                    }
                    shaderMatrix.setTranslate(dx, 0f)
                    val sh = if (!rtl) ltrShader else rtlShader
                    sh.setLocalMatrix(shaderMatrix)
                    paint.shader = sh
                    canvas.drawText(pw.text, pw.x, baseY, paint)
                }
            }
        }
        paint.shader = null
    }
}

/**
 * Smooth auto-scrolling multi-line lyrics viewport with top/bottom gradient fade mask,
 * manual scroll pause/auto-resume, intro dot indicator, and 60fps word-by-word sync.
 */
class LyricsScrollView(ctx: Context) : FrameLayout(ctx) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).roundToInt()

    private val scrollView = object : ScrollView(ctx) {
        private var downX = 0f
        private var downY = 0f
        private var dragged = false
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            handleTouchTrack(ev)
            return super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            handleTouchTrack(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP && !dragged) {
                onTap?.invoke()
                return true
            }
            return super.onTouchEvent(ev)
        }

        private fun handleTouchTrack(ev: MotionEvent) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    dragged = false
                    markManualScroll()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(ev.x - downX) > slop || abs(ev.y - downY) > slop) {
                        dragged = true
                        markManualScroll()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragged) markManualScroll()
                }
            }
        }
    }.apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }

    private val track = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(42), 0, dp(42))
    }

    private val introRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(0, dp(6), 0, dp(8))
        visibility = View.GONE
    }
    private val dots = List(3) {
        View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }
    }

    private val statusTv = TextView(ctx).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(12), dp(8), dp(12), dp(8))
    }

    private val lineViews = ArrayList<WordLineView>()
    private var lines: List<Line> = emptyList()
    private var loaded = false
    private var useEnglish = false
    private var activeIdx = -1
    private var posProvider: () -> Long = { 0L }

    var onInteract: (() -> Unit)? = null
    var onTap: (() -> Unit)? = null

    private var activeColor = Color.WHITE
    private var dimColor = Color.argb(88, 255, 255, 255)
    private var pastColor = Color.argb(112, 255, 255, 255)
    private var futureColor = Color.argb(96, 255, 255, 255)
    private var glowColor = Color.argb(140, 124, 92, 255)
    private var accentColor = Color.parseColor("#7C5CFF")

    private var snapNextScroll = true
    private var scrollCurrentY = 0f
    private var manualUntilMs = 0L
    private var lastFrameMs = 0L
    private var running = false
    private var playing = false

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
    private var topMask: LinearGradient? = null
    private var botMask: LinearGradient? = null
    private var maskH = -1

    private val resumeRunnable = Runnable {
        scrollCurrentY = scrollView.scrollY.toFloat()
        startFrameLoop()
    }

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            val dt = if (lastFrameMs > 0L) ((now - lastFrameMs) / 1000f).coerceIn(0.001f, 0.05f) else 0.016f
            lastFrameMs = now

            val scrolling = stepFrame(now, dt)
            if (playing || scrolling) {
                postOnAnimation(this)
            } else {
                running = false
            }
        }
    }

    init {
        for (d in dots) {
            introRow.addView(d, LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                setMargins(dp(4), 0, dp(4), 0)
            })
        }
        track.addView(introRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        scrollView.addView(track, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(statusTv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        statusTv.setOnClickListener { onTap?.invoke() }

        scrollView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if ((bottom - top) != (oldBottom - oldTop) && SystemClock.uptimeMillis() >= manualUntilMs) {
                syncOnce()
            }
        }
    }

    fun setPosProvider(p: () -> Long) {
        posProvider = p
    }

    fun setThemeColors(active: Int, dim: Int, past: Int, future: Int, glow: Int, accent: Int) {
        activeColor = active
        dimColor = dim
        pastColor = past
        futureColor = future
        glowColor = glow
        accentColor = accent
        statusTv.setTextColor(active)
        for (d in dots) (d.background as? GradientDrawable)?.setColor(accent)
        for (lv in lineViews) lv.setThemeColors(active, dim, past, future, glow)
    }

    private fun isSameBaseLyrics(a: List<Line>, b: List<Line>): Boolean {
        if (a === b) return true
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (a[i].t != b[i].t || a[i].text != b[i].text) return false
        }
        return true
    }

    fun updateState(newLines: List<Line>, isLoaded: Boolean, english: Boolean) {
        val sameBase = isSameBaseLyrics(lines, newLines)
        val modeChanged = useEnglish != english
        lines = newLines
        loaded = isLoaded
        useEnglish = english

        if (lines.isEmpty()) {
            scrollView.visibility = View.GONE
            statusTv.visibility = View.VISIBLE
            statusTv.text = if (loaded) "No lyrics found \u00B7 tap to retry" else "Searching lyrics\u2026"
            activeIdx = -1
            return
        }

        statusTv.visibility = View.GONE
        scrollView.visibility = View.VISIBLE

        if (!sameBase) {
            // Rebuild line views only when the track's lyrics list changes
            while (track.childCount > 1) track.removeViewAt(track.childCount - 1)
            lineViews.clear()
            for (l in lines) {
                val lv = WordLineView(context).apply {
                    setThemeColors(activeColor, dimColor, pastColor, futureColor, glowColor)
                    setContent(l, english)
                }
                lineViews.add(lv)
                track.addView(lv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) })
            }
            snapNextScroll = true
            manualUntilMs = 0L
            activeIdx = -2
        } else if (modeChanged || lines !== newLines) {
            for (i in lines.indices) {
                lineViews[i].setContent(lines[i], english)
            }
        }
        syncOnce()
    }

    fun setPlayback(isVisible: Boolean, isPlaying: Boolean) {
        playing = isPlaying
        if (isVisible && lines.isNotEmpty()) {
            if (snapNextScroll) {
                syncOnce()
            }
            if (isPlaying) startFrameLoop() else syncOnce()
        } else {
            stopFrameLoop()
            if (!isVisible) snapNextScroll = true
        }
    }

    fun syncOnce() {
        if (lines.isEmpty()) return
        val scrolling = stepFrame(SystemClock.uptimeMillis(), 0.016f)
        if (playing || scrolling) startFrameLoop()
    }

    private fun startFrameLoop() {
        if (running) return
        running = true
        lastFrameMs = SystemClock.uptimeMillis()
        removeCallbacks(frameRunnable)
        postOnAnimation(frameRunnable)
    }

    private fun stopFrameLoop() {
        running = false
        removeCallbacks(frameRunnable)
    }

    private fun markManualScroll() {
        manualUntilMs = SystemClock.uptimeMillis() + MANUAL_PAUSE_MS
        scrollCurrentY = scrollView.scrollY.toFloat()
        onInteract?.invoke()
        removeCallbacks(resumeRunnable)
        postDelayed(resumeRunnable, MANUAL_PAUSE_MS + 40L)
    }

    private fun computeTargetY(idx: Int): Int {
        val vpH = scrollView.height
        if (vpH <= 0) return 0
        val targetView: View = when {
            idx in lineViews.indices -> lineViews[idx]
            idx == -1 && introRow.visibility == View.VISIBLE -> introRow
            else -> lineViews.firstOrNull() ?: return 0
        }
        val maxScroll = max(0, track.height - vpH)
        val raw = targetView.top + targetView.height / 2 - vpH / 2
        return raw.coerceIn(0, maxScroll)
    }

    private fun stepFrame(now: Long, dt: Float): Boolean {
        if (lines.isEmpty()) return false
        val pos = posProvider()
        val nextIdx = findActiveLineIdx(lines, pos)

        if (nextIdx != activeIdx) {
            activeIdx = nextIdx
            introRow.visibility = if (nextIdx == -1) View.VISIBLE else View.GONE
            val animateTransition = !snapNextScroll
            for (i in lineViews.indices) {
                val st = when {
                    i < nextIdx -> WordLineView.State.PAST
                    i == nextIdx -> WordLineView.State.ACTIVE
                    else -> WordLineView.State.FUTURE
                }
                lineViews[i].setState(st, animateTransition)
            }
        }

        if (nextIdx == -1 && introRow.visibility == View.VISIBLE) {
            val t = now / 1000.0
            for (i in dots.indices) {
                val wave = ((sin(t * 4.5 + i * 1.1) + 1.0) / 2.0).toFloat()
                dots[i].alpha = 0.35f + 0.65f * wave
                val sc = 0.8f + 0.45f * wave
                dots[i].scaleX = sc
                dots[i].scaleY = sc
            }
        }

        if (nextIdx in lineViews.indices) {
            lineViews[nextIdx].updatePos(pos + WORD_LEAD_MS)
        }

        if (now < manualUntilMs || scrollView.height <= 0 || track.height <= 0) {
            return (nextIdx == -1 && playing) || (snapNextScroll && (scrollView.height <= 0 || track.height <= 0))
        }

        val targetY = computeTargetY(nextIdx)
        return if (snapNextScroll) {
            scrollView.scrollTo(0, targetY)
            scrollCurrentY = targetY.toFloat()
            snapNextScroll = false
            false
        } else {
            val diff = targetY - scrollCurrentY
            if (abs(diff) > 0.5f) {
                val alpha = 1f - exp(-9f * dt)
                scrollCurrentY += diff * alpha
                scrollView.scrollTo(0, scrollCurrentY.roundToInt())
                true
            } else {
                if (abs(scrollView.scrollY - targetY) > 1) {
                    scrollCurrentY = targetY.toFloat()
                    scrollView.scrollTo(0, targetY)
                }
                false
            }
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (scrollView.visibility != View.VISIBLE || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }
        val hF = height.toFloat()
        if (maskH != height) {
            maskH = height
            val fade = hF * 0.18f
            topMask = LinearGradient(0f, 0f, 0f, fade, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            botMask = LinearGradient(0f, hF - fade, 0f, hF, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
        }
        val save = canvas.saveLayer(0f, 0f, width.toFloat(), hF, null)
        super.dispatchDraw(canvas)
        val fade = hF * 0.18f
        maskPaint.shader = topMask
        canvas.drawRect(0f, 0f, width.toFloat(), fade, maskPaint)
        maskPaint.shader = botMask
        canvas.drawRect(0f, hF - fade, width.toFloat(), hF, maskPaint)
        maskPaint.shader = null
        canvas.restoreToCount(save)
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        removeCallbacks(resumeRunnable)
        super.onDetachedFromWindow()
    }
}
