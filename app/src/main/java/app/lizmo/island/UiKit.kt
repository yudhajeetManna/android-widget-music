package app.lizmo.island

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Shared Fluent / Material Clean Pro design tokens & reusable UI builders.
 */
object LizmoUi {
    val BG = Color.parseColor("#0B0D11")
    val SURFACE = Color.parseColor("#14171E")
    val SURFACE_ELEVATED = Color.parseColor("#1B1F28")
    val STROKE = Color.parseColor("#1FFFFFFF")
    val STROKE_SUBTLE = Color.parseColor("#14FFFFFF")
    val DIVIDER = Color.parseColor("#12FFFFFF")

    val ACCENT = Color.parseColor("#6D5DF6")
    val ACCENT_SOFT = Color.parseColor("#246D5DF6")
    val ACCENT_STROKE = Color.parseColor("#666D5DF6")
    val INFO = Color.parseColor("#60A5FA")
    val GREEN = Color.parseColor("#34D399")
    val GREEN_SOFT = Color.parseColor("#1C34D399")
    val AMBER = Color.parseColor("#FBBF24")
    val AMBER_SOFT = Color.parseColor("#1CFBBF24")
    val RED = Color.parseColor("#F87171")
    val RED_SOFT = Color.parseColor("#1CF87171")

    val TEXT_PRIMARY = Color.parseColor("#F4F5F7")
    val TEXT_SECONDARY = Color.parseColor("#9CA3AF")
    val TEXT_TERTIARY = Color.parseColor("#6B7280")

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).roundToInt()

    fun applySystemBars(activity: Activity) {
        activity.window.statusBarColor = BG
        activity.window.navigationBarColor = BG
    }

    fun roundedBg(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 1, ctx: Context): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (strokeColor != 0) setStroke(dp(ctx, strokeDp).coerceAtLeast(1), strokeColor)
        }

    fun rippleSurface(ctx: Context, baseColor: Int, radiusDp: Int, strokeColor: Int = 0): RippleDrawable {
        val content = roundedBg(baseColor, radiusDp, strokeColor, 1, ctx)
        val mask = roundedBg(Color.WHITE, radiusDp, 0, 0, ctx)
        return RippleDrawable(ColorStateList.valueOf(Color.parseColor("#24FFFFFF")), content, mask)
    }

    fun card(ctx: Context, padDp: Int = 16, content: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(ctx, padDp)
            setPadding(p, p, p, p)
            background = roundedBg(SURFACE, 16, STROKE_SUBTLE, 1, ctx)
            elevation = dp(ctx, 2).toFloat()
            content()
        }

    fun tv(
        ctx: Context,
        text: String,
        sizeSp: Float = 14f,
        color: Int = TEXT_PRIMARY,
        bold: Boolean = false,
        gravity: Int = Gravity.START
    ): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        this.gravity = gravity
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    fun sectionLabel(ctx: Context, title: String): TextView =
        tv(ctx, title.uppercase(), 11f, TEXT_TERTIARY, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(dp(ctx, 20), dp(ctx, 8), dp(ctx, 20), dp(ctx, 8))
        }

    fun icon(ctx: Context, resId: Int, sizeDp: Int = 18, tint: Int = TEXT_SECONDARY): ImageView =
        ImageView(ctx).apply {
            setImageResource(resId)
            setColorFilter(tint)
            val s = dp(ctx, sizeDp)
            layoutParams = LinearLayout.LayoutParams(s, s)
        }

    fun cardHeader(
        ctx: Context,
        iconRes: Int,
        title: String,
        subtitle: String? = null,
        tint: Int = ACCENT
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(ctx, 6))

        val badge = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            background = roundedBg(SURFACE_ELEVATED, 10, STROKE_SUBTLE, 1, ctx)
            addView(icon(ctx, iconRes, 18, tint))
        }
        addView(badge, LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)).apply { marginEnd = dp(ctx, 12) })

        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(tv(ctx, title, 15f, TEXT_PRIMARY, bold = true))
            if (!subtitle.isNullOrBlank()) {
                addView(tv(ctx, subtitle, 12f, TEXT_SECONDARY).apply { setPadding(0, dp(ctx, 2), 0, 0) })
            }
        })
    }

    fun statusPill(
        ctx: Context,
        text: String,
        textColor: Int,
        bgColor: Int,
        strokeColor: Int = 0
    ): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(textColor)
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
        background = roundedBg(bgColor, 20, strokeColor, 1, ctx)
    }

    fun primaryButton(
        ctx: Context,
        text: String,
        iconRes: Int? = null,
        bg: Int = ACCENT,
        onClick: () -> Unit
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
        background = rippleSurface(ctx, bg, 12)
        if (iconRes != null) {
            addView(icon(ctx, iconRes, 17, Color.WHITE).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(ctx, 8)
            })
        }
        addView(tv(ctx, text, 14f, Color.WHITE, bold = true, gravity = Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    fun secondaryButton(
        ctx: Context,
        text: String,
        iconRes: Int? = null,
        textColor: Int = TEXT_PRIMARY,
        bg: Int = SURFACE_ELEVATED,
        strokeColor: Int = STROKE,
        onClick: () -> Unit
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setPadding(dp(ctx, 14), dp(ctx, 11), dp(ctx, 14), dp(ctx, 11))
        background = rippleSurface(ctx, bg, 12, strokeColor)
        if (iconRes != null) {
            addView(icon(ctx, iconRes, 16, textColor).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(ctx, 8)
            })
        }
        addView(tv(ctx, text, 13f, textColor, bold = true, gravity = Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    fun divider(ctx: Context): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 1).coerceAtLeast(1)).apply {
            setMargins(0, dp(ctx, 10), 0, dp(ctx, 10))
        }
        setBackgroundColor(DIVIDER)
    }

    fun inputField(ctx: Context, hint: String, initial: String = ""): EditText = EditText(ctx).apply {
        setText(initial)
        this.hint = hint
        setTextColor(TEXT_PRIMARY)
        setHintTextColor(TEXT_TERTIARY)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        inputType = InputType.TYPE_CLASS_TEXT
        setPadding(dp(ctx, 12), dp(ctx, 11), dp(ctx, 12), dp(ctx, 11))
        background = roundedBg(SURFACE_ELEVATED, 10, STROKE, 1, ctx)
    }

    fun proSwitch(ctx: Context, label: String, checked: Boolean, onToggle: (Boolean) -> Unit): Switch =
        Switch(ctx).apply {
            text = label
            setTextColor(TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isChecked = checked
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, TEXT_SECONDARY))
            trackTintList = ColorStateList(states, intArrayOf(ACCENT, Color.parseColor("#33FFFFFF")))
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
}
