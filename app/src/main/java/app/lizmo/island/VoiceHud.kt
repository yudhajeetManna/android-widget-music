package app.lizmo.island

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Clean Fluent-style floating HUD pill for voice status and command feedback.
 */
object VoiceHud {
    private val h = Handler(Looper.getMainLooper())
    private var container: LinearLayout? = null
    private var dotView: View? = null
    private var labelTv: TextView? = null
    private var wm: WindowManager? = null
    private val hideRun = Runnable { dismiss() }

    fun show(ctx: Context, msg: String, ms: Long = 2500): Boolean {
        val app = ctx.applicationContext
        if (!Settings.canDrawOverlays(app)) return false
        val d = app.resources.displayMetrics.density
        if (container == null) {
            val w = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dot = View(app).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(LizmoUi.ACCENT)
                }
            }
            val tv = TextView(app).apply {
                setTextColor(LizmoUi.TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
            }
            val row = LinearLayout(app).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((14 * d).toInt(), (9 * d).toInt(), (16 * d).toInt(), (9 * d).toInt())
                elevation = 8 * d
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F014171E"))
                    cornerRadius = 24 * d
                    setStroke((1 * d).toInt().coerceAtLeast(1), Color.parseColor("#2AFFFFFF"))
                }
                addView(dot, LinearLayout.LayoutParams((7 * d).toInt(), (7 * d).toInt()).apply {
                    marginEnd = (9 * d).toInt()
                })
                addView(tv)
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (14 * d).toInt()
            }
            try {
                w.addView(row, lp)
            } catch (e: Exception) {
                return false
            }
            wm = w
            container = row
            dotView = dot
            labelTv = tv
            row.alpha = 0f
            row.scaleX = 0.85f
            row.scaleY = 0.85f
            row.post {
                row.pivotX = row.width / 2f
                row.pivotY = 0f
            }
            row.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240)
                .setInterpolator(OvershootInterpolator(1.1f)).start()
        }

        val dotColor = when {
            msg.contains("Listening", ignoreCase = true) -> LizmoUi.GREEN
            msg.contains("sleep", ignoreCase = true) || msg.contains("Standby", ignoreCase = true) -> LizmoUi.TEXT_TERTIARY
            msg.contains("fail", ignoreCase = true) || msg.contains("error", ignoreCase = true) ||
                msg.contains("not recognised", ignoreCase = true) -> LizmoUi.RED
            else -> LizmoUi.ACCENT
        }
        (dotView?.background as? GradientDrawable)?.setColor(dotColor)
        labelTv?.let { if (it.text.toString() != msg) it.text = msg }
        h.removeCallbacks(hideRun)
        h.postDelayed(hideRun, ms)
        return true
    }

    fun dismiss() {
        h.removeCallbacks(hideRun)
        val row = container ?: return
        container = null
        dotView = null
        labelTv = null
        row.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(180).withEndAction {
            try { wm?.removeView(row) } catch (e: Exception) {}
        }.start()
    }
}
