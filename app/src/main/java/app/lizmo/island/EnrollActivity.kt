package app.lizmo.island

import ai.picovoice.eagle.EagleProfiler
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max

/**
 * Fluent / Material Clean 3-phrase voice setup and calibration:
 *  1) "Hello Lizmo"
 *  2) "Lizmo play song"
 *  3) "Lizmo pause music"
 * Works 100% on-device using Android's SpeechRecognizer + RMS profiling (no API key needed),
 * learning personalized wake aliases and calibrating the ambient-noise / voice threshold.
 */
class EnrollActivity : Activity() {

    private val h = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var recording = false
    private var step = 0
    private var calibrated = false

    private val quietRmsSamples = ArrayList<Float>()
    private val speechRmsSamples = ArrayList<Float>()
    private val learnedAliases = LinkedHashSet<String>()
    private var stepHeardSpeech = false
    private var stepRmsAll = ArrayList<Float>()

    private var profiler: EagleProfiler? = null
    private var eagleRecording = false
    private var eagleTakes = 0
    private var eaglePct = 0f

    private val stepNodes = ArrayList<TextView>()
    private val stepConnectors = ArrayList<View>()
    private lateinit var micCircle: LinearLayout
    private lateinit var micIcon: ImageView
    private lateinit var stepTv: TextView
    private lateinit var promptTv: TextView
    private lateinit var hintTv: TextView
    private lateinit var vuContainer: FrameLayout
    private lateinit var vuBar: FrameLayout
    private lateinit var progressTv: TextView
    private lateinit var progressBar: FrameLayout
    private lateinit var progressFill: FrameLayout
    private lateinit var statusTv: TextView
    private lateinit var recordBtn: LinearLayout
    private lateinit var recordBtnLabel: TextView
    private lateinit var retryBtn: LinearLayout
    private lateinit var deleteBtn: LinearLayout
    private lateinit var eagleBtn: LinearLayout
    private lateinit var strictnessContainer: LinearLayout

    private val prompts = listOf(
        "\u201CHello Lizmo\u201D",
        "\u201CLizmo play song\u201D",
        "\u201CLizmo pause music\u201D"
    )

    private val hints = listOf(
        "Speak in your normal conversational tone",
        "Speak naturally as if starting playback",
        "Final sample to lock in your voice gate"
    )

    private fun dp(v: Int): Int = LizmoUi.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LizmoUi.applySystemBars(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LizmoUi.BG)
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(LizmoUi.BG)
            addView(root)
        }

        // Top app bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(16))
        }
        val backBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(LizmoUi.TEXT_PRIMARY)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = LizmoUi.rippleSurface(this@EnrollActivity, LizmoUi.SURFACE, 10, LizmoUi.STROKE_SUBTLE)
            setOnClickListener { finish() }
        }
        topBar.addView(backBtn, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(12) })
        topBar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LizmoUi.tv(this@EnrollActivity, "Voice Calibration", 19f, LizmoUi.TEXT_PRIMARY, bold = true))
            addView(LizmoUi.tv(this@EnrollActivity, "3-phrase wake match & noise gate", 12f, LizmoUi.TEXT_SECONDARY))
        })
        root.addView(topBar)

        // 3-step stepper bar
        val stepper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(18))
        }
        for (i in 0 until prompts.size) {
            val node = TextView(this).apply {
                text = "${i + 1}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
            }
            stepNodes.add(node)
            stepper.addView(node, LinearLayout.LayoutParams(dp(28), dp(28)))
            if (i < prompts.lastIndex) {
                val line = View(this)
                stepConnectors.add(line)
                stepper.addView(line, LinearLayout.LayoutParams(0, dp(2), 1f).apply {
                    setMargins(dp(8), 0, dp(8), 0)
                })
            }
        }
        root.addView(stepper)

        // Elevated prompt card
        val promptCard = LizmoUi.card(this, 20) {
            gravity = Gravity.CENTER_HORIZONTAL

            micCircle = LinearLayout(this@EnrollActivity).apply {
                gravity = Gravity.CENTER
                background = LizmoUi.roundedBg(LizmoUi.ACCENT_SOFT, 26, LizmoUi.ACCENT_STROKE, 1, this@EnrollActivity)
                micIcon = LizmoUi.icon(this@EnrollActivity, R.drawable.ic_mic, 22, LizmoUi.ACCENT)
                addView(micIcon)
            }
            addView(micCircle, LinearLayout.LayoutParams(dp(52), dp(52)).apply { bottomMargin = dp(14) })

            stepTv = LizmoUi.tv(this@EnrollActivity, "", 11f, LizmoUi.TEXT_TERTIARY, bold = true, gravity = Gravity.CENTER).apply {
                letterSpacing = 0.08f
                setPadding(0, 0, 0, dp(6))
            }
            addView(stepTv)

            promptTv = LizmoUi.tv(this@EnrollActivity, "", 22f, LizmoUi.TEXT_PRIMARY, bold = true, gravity = Gravity.CENTER).apply {
                setPadding(0, 0, 0, dp(6))
            }
            addView(promptTv)

            hintTv = LizmoUi.tv(this@EnrollActivity, "", 13f, LizmoUi.TEXT_SECONDARY, gravity = Gravity.CENTER)
            addView(hintTv)
        }
        root.addView(promptCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) })

        // Telemetry & meters card
        val meterCard = LizmoUi.card(this, 16) {
            addView(LizmoUi.tv(this@EnrollActivity, "Input Level", 12f, LizmoUi.TEXT_SECONDARY, bold = true).apply {
                setPadding(0, 0, 0, dp(6))
            })
            vuContainer = FrameLayout(this@EnrollActivity).apply {
                background = LizmoUi.roundedBg(LizmoUi.SURFACE_ELEVATED, 4, 0, 0, this@EnrollActivity)
            }
            vuBar = FrameLayout(this@EnrollActivity).apply {
                background = LizmoUi.roundedBg(LizmoUi.GREEN, 4, 0, 0, this@EnrollActivity)
            }
            vuContainer.addView(vuBar, FrameLayout.LayoutParams(dp(4), FrameLayout.LayoutParams.MATCH_PARENT))
            addView(vuContainer, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6)
            ).apply { bottomMargin = dp(14) })

            progressTv = LizmoUi.tv(this@EnrollActivity, "Calibration: 0%", 12f, LizmoUi.TEXT_SECONDARY, bold = true).apply {
                setPadding(0, 0, 0, dp(6))
            }
            addView(progressTv)

            progressBar = FrameLayout(this@EnrollActivity).apply {
                background = LizmoUi.roundedBg(LizmoUi.SURFACE_ELEVATED, 4, 0, 0, this@EnrollActivity)
            }
            progressFill = FrameLayout(this@EnrollActivity).apply {
                background = LizmoUi.roundedBg(LizmoUi.ACCENT, 4, 0, 0, this@EnrollActivity)
            }
            progressBar.addView(progressFill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(progressBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6)
            ).apply { bottomMargin = dp(12) })

            statusTv = LizmoUi.tv(
                this@EnrollActivity,
                "Say \"Hello Lizmo\" anytime once calibrated. Lizmo listens for 6.5s, then returns to standby.",
                12f,
                LizmoUi.TEXT_SECONDARY
            )
            addView(statusTv)
        }
        root.addView(meterCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) })

        // Primary CTA button
        recordBtnLabel = LizmoUi.tv(this, "Start Voice Setup", 14f, Color.WHITE, bold = true, gravity = Gravity.CENTER)
        recordBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = LizmoUi.rippleSurface(this@EnrollActivity, LizmoUi.ACCENT, 12)
            addView(LizmoUi.icon(this@EnrollActivity, R.drawable.ic_mic, 18, Color.WHITE).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8)
            })
            addView(recordBtnLabel)
            setOnClickListener { if (calibrated) finish() else startStep() }
        }
        root.addView(recordBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        retryBtn = LizmoUi.secondaryButton(this, "Restart Calibration", R.drawable.ic_sliders) {
            resetCalibrationSession()
            startStep()
        }.apply { visibility = View.GONE }
        root.addView(retryBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        // Optional Picovoice Eagle speaker lock
        val hasPicoKey = Prefs.picoKey(this).isNotBlank()
        eagleBtn = LizmoUi.secondaryButton(
            this,
            "Train Eagle Speaker Lock (Optional)",
            R.drawable.ic_shield,
            LizmoUi.INFO,
            LizmoUi.SURFACE,
            LizmoUi.STROKE
        ) { recordEagleTake() }.apply {
            visibility = if (hasPicoKey) View.VISIBLE else View.GONE
        }
        root.addView(eagleBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        strictnessContainer = LizmoUi.card(this, 14) {
            visibility = if (hasPicoKey) View.VISIBLE else View.GONE
            addView(LizmoUi.tv(this@EnrollActivity, "Speaker Lock Strictness", 12f, LizmoUi.TEXT_SECONDARY, bold = true).apply {
                setPadding(0, 0, 0, dp(8))
            })
            val strictRow = LinearLayout(this@EnrollActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            listOf("Relaxed", "Balanced", "Strict").forEachIndexed { idx, name ->
                val cur = Prefs.lockLevel(this@EnrollActivity)
                val sel = cur == idx
                val b = TextView(this@EnrollActivity).apply {
                    text = name
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    gravity = Gravity.CENTER
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    setTextColor(if (sel) LizmoUi.TEXT_PRIMARY else LizmoUi.TEXT_SECONDARY)
                    background = LizmoUi.roundedBg(
                        if (sel) LizmoUi.ACCENT_SOFT else LizmoUi.SURFACE_ELEVATED,
                        8,
                        if (sel) LizmoUi.ACCENT_STROKE else LizmoUi.STROKE_SUBTLE,
                        1,
                        this@EnrollActivity
                    )
                    setOnClickListener {
                        Prefs.setLockLevel(this@EnrollActivity, idx)
                        refreshStrictness(strictRow)
                    }
                }
                strictRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                })
            }
            addView(strictRow)
        }
        root.addView(strictnessContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        val hasSaved = Prefs.voiceCalibrated(this) || VoiceService.voiceProfileFile(this).exists()
        deleteBtn = LizmoUi.secondaryButton(
            this,
            "Reset Saved Calibration",
            null,
            LizmoUi.RED,
            LizmoUi.RED_SOFT,
            Color.parseColor("#33F87171")
        ) { resetSavedCalibration() }.apply {
            visibility = if (hasSaved) View.VISIBLE else View.GONE
        }
        root.addView(deleteBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        setContentView(scroll)
        refreshStepUi()
    }

    private fun refreshStepper() {
        for (i in stepNodes.indices) {
            val node = stepNodes[i]
            when {
                calibrated || i < step -> {
                    node.setTextColor(Color.BLACK)
                    node.background = LizmoUi.roundedBg(LizmoUi.GREEN, 14, 0, 0, this)
                }
                i == step -> {
                    node.setTextColor(Color.WHITE)
                    node.background = LizmoUi.roundedBg(LizmoUi.ACCENT, 14, 0, 0, this)
                }
                else -> {
                    node.setTextColor(LizmoUi.TEXT_TERTIARY)
                    node.background = LizmoUi.roundedBg(LizmoUi.SURFACE_ELEVATED, 14, LizmoUi.STROKE, 1, this)
                }
            }
        }
        for (i in stepConnectors.indices) {
            val done = calibrated || i < step
            stepConnectors[i].setBackgroundColor(if (done) LizmoUi.GREEN else LizmoUi.STROKE)
        }
    }

    private fun refreshStrictness(row: LinearLayout) {
        val cur = Prefs.lockLevel(this)
        for (i in 0 until row.childCount) {
            val b = row.getChildAt(i) as? TextView ?: continue
            val sel = (i == cur)
            b.setTextColor(if (sel) LizmoUi.TEXT_PRIMARY else LizmoUi.TEXT_SECONDARY)
            b.background = LizmoUi.roundedBg(
                if (sel) LizmoUi.ACCENT_SOFT else LizmoUi.SURFACE_ELEVATED,
                8,
                if (sel) LizmoUi.ACCENT_STROKE else LizmoUi.STROKE_SUBTLE,
                1,
                this
            )
        }
    }

    private fun updateProgress(percent: Int, label: String? = null) {
        val clamped = percent.coerceIn(0, 100)
        progressTv.text = label ?: "Calibration: $clamped%"
        progressBar.post {
            val totalW = progressBar.width
            val fillW = (totalW * (clamped / 100f)).toInt()
            progressFill.layoutParams = FrameLayout.LayoutParams(fillW, FrameLayout.LayoutParams.MATCH_PARENT)
        }
    }

    private fun updateVu(rmsdB: Float) {
        runOnUiThread {
            val pct = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            val color = when {
                pct < 0.45f -> LizmoUi.GREEN
                pct < 0.78f -> LizmoUi.AMBER
                else -> LizmoUi.RED
            }
            vuBar.background = LizmoUi.roundedBg(color, 4, 0, 0, this)
            val w = (vuContainer.width * pct).toInt().coerceAtLeast(dp(4))
            vuBar.layoutParams = FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.MATCH_PARENT)
        }
    }

    private fun setMicActiveStyle(active: Boolean) {
        micCircle.background = LizmoUi.roundedBg(
            if (active) LizmoUi.GREEN_SOFT else LizmoUi.ACCENT_SOFT,
            26,
            if (active) LizmoUi.GREEN else LizmoUi.ACCENT_STROKE,
            1,
            this
        )
        micIcon.setColorFilter(if (active) LizmoUi.GREEN else LizmoUi.ACCENT)
    }

    private fun refreshStepUi() {
        val idx = step.coerceIn(0, prompts.lastIndex)
        stepTv.text = "PHRASE ${idx + 1} OF ${prompts.size}"
        promptTv.text = prompts[idx]
        hintTv.text = hints[idx]
        updateProgress((step * 100) / prompts.size)
        recordBtnLabel.text = if (step == 0) "Start Voice Setup" else "Record Phrase ${step + 1}"
        recordBtn.isEnabled = !recording
        recordBtn.alpha = if (!recording) 1f else 0.6f
        setMicActiveStyle(recording)
        refreshStepper()
    }

    private fun resetCalibrationSession() {
        h.removeCallbacksAndMessages(null)
        destroyRecognizer()
        recording = false
        calibrated = false
        step = 0
        quietRmsSamples.clear()
        speechRmsSamples.clear()
        learnedAliases.clear()
        updateVu(-2f)
        statusTv.text = "Tap Start Voice Setup to speak the 3 calibration phrases."
        refreshStepUi()
    }

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 21 && hasMic()) {
            startStep()
        } else if (requestCode == 21) {
            statusTv.text = "Microphone permission is required to calibrate your voice."
        }
    }

    private fun destroyRecognizer() {
        try { rec?.destroy() } catch (e: Exception) {}
        rec = null
    }

    private fun startStep() {
        if (recording || eagleRecording || calibrated || step >= prompts.size) return
        if (!hasMic()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 21)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusTv.text = "No Android speech recognizer is available on this device."
            return
        }

        VoiceService.stop(this)
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ beginListeningStep() }, 200L)
    }

    private fun beginListeningStep() {
        if (isFinishing || isDestroyed) return
        destroyRecognizer()
        stepHeardSpeech = false
        stepRmsAll.clear()
        recording = true
        recordBtn.isEnabled = false
        recordBtn.alpha = 0.6f
        setMicActiveStyle(true)
        retryBtn.visibility = View.VISIBLE
        statusTv.text = "Listening — speak ${prompts[step]} clearly"

        try {
            val r = SpeechRecognizer.createSpeechRecognizer(this)
            rec = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    statusTv.text = "Microphone active — say ${prompts[step]}"
                }

                override fun onBeginningOfSpeech() {
                    stepHeardSpeech = true
                }

                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onRmsChanged(rmsdB: Float) {
                    updateVu(rmsdB)
                    stepRmsAll.add(rmsdB)
                    if (!stepHeardSpeech) quietRmsSamples.add(rmsdB) else speechRmsSamples.add(rmsdB)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!p.isNullOrBlank()) statusTv.text = "Hearing: \"$p\""
                }

                override fun onError(error: Int) {
                    recording = false
                    updateVu(-2f)
                    val msg = if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) {
                        "Didn't catch that — tap Record to retry phrase ${step + 1}."
                    } else {
                        "Mic issue (${speechErrorName(error)}) — tap Record to retry."
                    }
                    statusTv.text = msg
                    refreshStepUi()
                }

                override fun onResults(results: Bundle?) {
                    recording = false
                    updateVu(-2f)
                    val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                    handleStepResult(candidates)
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Prefs.voiceLang(this@EnrollActivity))
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            r.startListening(intent)
        } catch (e: Exception) {
            recording = false
            refreshStepUi()
            statusTv.text = "Couldn't start speech recognizer: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun handleStepResult(candidates: List<String>) {
        if (candidates.isEmpty()) {
            statusTv.text = "Nothing heard — tap Record to try phrase ${step + 1} again."
            refreshStepUi()
            return
        }

        if (stepRmsAll.isNotEmpty() && speechRmsSamples.isEmpty()) {
            val sorted = stepRmsAll.sorted()
            val split = (sorted.size * 0.35).toInt().coerceAtLeast(1)
            quietRmsSamples.addAll(sorted.take(split))
            speechRmsSamples.addAll(sorted.drop(split))
        }

        val wakeCsv = Prefs.wake(this)
        if (!WakeWord.isCalibrationAcceptable(candidates, step, wakeCsv)) {
            statusTv.text = "Heard \"${candidates[0]}\" — please say ${prompts[step]} clearly."
            refreshStepUi()
            return
        }

        val trailing = when (step) {
            0 -> emptySet()
            1 -> setOf("play", "song", "music", "some", "track")
            else -> setOf("pause", "music", "stop", "next", "skip", "song")
        }
        learnedAliases.addAll(WakeWord.extractLearnedAliases(candidates, trailing))

        val heard = candidates[0]
        step++
        if (step < prompts.size) {
            updateProgress((step * 100) / prompts.size)
            statusTv.text = "Captured \"$heard\" — preparing phrase ${step + 1}"
            refreshStepUi()
            recordBtn.isEnabled = false
            recordBtn.alpha = 0.6f
            h.postDelayed({ startStep() }, 1050L)
        } else {
            runCalibrationAnimation()
        }
    }

    private fun runCalibrationAnimation() {
        stepTv.text = "CALIBRATING"
        promptTv.text = "Building Voice Profile"
        hintTv.text = "Computing noise floor, speech gate, and personal wake aliases"
        statusTv.text = "Finishing calibration…"
        recordBtn.isEnabled = false
        recordBtn.alpha = 0.6f
        setMicActiveStyle(false)
        refreshStepper()
        updateProgress(84, "Calibration: 84%")
        h.postDelayed({
            updateProgress(95, "Calibration: 95%")
            h.postDelayed({ saveCalibratedProfile() }, 400L)
        }, 400L)
    }

    private fun saveCalibratedProfile() {
        val noiseDb = if (quietRmsSamples.isNotEmpty()) {
            val s = quietRmsSamples.sorted()
            s[(s.size * 0.35).toInt().coerceIn(0, s.lastIndex)]
        } else -2.0f

        val speechDb = if (speechRmsSamples.isNotEmpty()) {
            speechRmsSamples.average().toFloat()
        } else 4.0f

        val spread = (speechDb - noiseDb).coerceAtLeast(1.0f)
        val thresholdDb = (noiseDb + spread * 0.35f).coerceIn(-2.5f, 3.5f)

        val mergedAliases = LinkedHashSet<String>()
        mergedAliases.addAll(listOf("hello lizmo", "hey lizmo", "lizmo"))
        mergedAliases.addAll(learnedAliases)
        for (existing in Prefs.wake(this).split(",")) {
            val t = existing.trim().lowercase()
            if (t.isNotEmpty()) mergedAliases.add(t)
        }
        val finalWake = mergedAliases.take(12).joinToString(", ")

        Prefs.setWake(this, finalWake)
        Prefs.setCalibratedNoiseDb(this, noiseDb)
        Prefs.setCalibratedSpeechDb(this, speechDb)
        Prefs.setCalibratedThresholdDb(this, thresholdDb)
        Prefs.setUseCalibratedGate(this, true)
        Prefs.setVoiceCalibrated(this, true)
        Prefs.setVoiceOn(this, true)

        calibrated = true
        stepTv.text = "CALIBRATION COMPLETE"
        promptTv.text = "Ready for \"Hello Lizmo\""
        hintTv.text = "Wakes for 6.5 seconds on command, then returns to standby automatically."
        updateProgress(100, "Calibration: 100%")
        statusTv.text = "Noise %.1f dB  •  Voice %.1f dB  •  Gate %.1f dB\nAliases: %s"
            .format(noiseDb, speechDb, thresholdDb, finalWake)
        recordBtnLabel.text = "Done"
        recordBtn.isEnabled = true
        recordBtn.alpha = 1f
        recordBtn.background = LizmoUi.rippleSurface(this, LizmoUi.GREEN, 12)
        micCircle.background = LizmoUi.roundedBg(LizmoUi.GREEN_SOFT, 26, LizmoUi.GREEN, 1, this)
        micIcon.setImageResource(R.drawable.ic_check)
        micIcon.setColorFilter(LizmoUi.GREEN)
        retryBtn.visibility = View.VISIBLE
        deleteBtn.visibility = View.VISIBLE
        refreshStepper()
    }

    private fun resetCurrentProfiler() {
        try { profiler?.delete() } catch (e: Exception) {}
        profiler = null
    }

    private fun recordEagleTake() {
        if (recording || eagleRecording) return
        if (!hasMic()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 21)
            return
        }
        val key = Prefs.picoKey(this).trim()
        if (key.isEmpty()) {
            statusTv.text = "Add a Picovoice AccessKey in Settings to use Eagle speaker lock."
            return
        }

        VoiceService.stop(this)
        try {
            if (profiler == null) {
                profiler = EagleProfiler.Builder().setAccessKey(key).build(applicationContext)
            }
        } catch (e: Exception) {
            statusTv.text = "Eagle engine error: " + (e.message ?: e.javaClass.simpleName)
            return
        }

        val prof = profiler ?: return
        eagleRecording = true
        eagleBtn.isEnabled = false
        eagleBtn.alpha = 0.6f
        statusTv.text = "Eagle sample ${eagleTakes + 1} — speak naturally for ~6s…"

        Thread {
            var result = eaglePct
            var err: String? = null
            var recAudio: AudioRecord? = null
            try {
                val sr = prof.sampleRate
                val fl = prof.frameLength
                val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                recAudio = AudioRecord(
                    MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, max(minBuf, fl * 8)
                )
                if (recAudio.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("Microphone is busy. Wait a second and retry.")
                }
                recAudio.startRecording()
                val frame = ShortArray(fl)
                val end = SystemClock.elapsedRealtime() + 6500L
                while (SystemClock.elapsedRealtime() < end) {
                    var got = 0
                    while (got < fl) {
                        val n = recAudio.read(frame, got, fl - got)
                        if (n <= 0) break
                        got += n
                    }
                    if (got < fl) break
                    result = prof.enroll(frame)
                    h.post { updateProgress(result.toInt(), "Eagle Speaker Lock: ${result.toInt()}%") }
                }
            } catch (e: Exception) {
                err = e.message ?: e.javaClass.simpleName
            } finally {
                try { recAudio?.stop() } catch (e: Exception) {}
                try { recAudio?.release() } catch (e: Exception) {}
            }

            h.post {
                eagleRecording = false
                eagleBtn.isEnabled = true
                eagleBtn.alpha = 1f
                if (err != null) {
                    statusTv.text = "Eagle recording failed: $err"
                } else {
                    eagleTakes++
                    eaglePct = result
                    if (eagleTakes >= 3 && result >= 100f) {
                        try {
                            val p = profiler?.export() ?: throw IllegalStateException("No voice profile exported")
                            VoiceService.voiceProfileFile(this).writeBytes(p.bytes)
                            Prefs.setLock(this, true)
                            deleteBtn.visibility = View.VISIBLE
                            statusTv.text = "Eagle Speaker Lock saved. Lizmo will only respond to your voice."
                        } catch (e: Exception) {
                            statusTv.text = "Couldn't save Eagle profile: " + (e.message ?: e.javaClass.simpleName)
                        }
                    } else {
                        statusTv.text = "Eagle progress ${result.toInt()}% — tap Eagle button again for another sample."
                    }
                }
            }
        }.start()
    }

    private fun resetSavedCalibration() {
        try {
            val file = VoiceService.voiceProfileFile(this)
            if (file.exists()) file.delete()
            Prefs.setLock(this, false)
            Prefs.setVoiceCalibrated(this, false)
            Prefs.setWake(this, Prefs.DEFAULT_WAKE)
            resetCurrentProfiler()
            eagleTakes = 0
            eaglePct = 0f
            deleteBtn.visibility = View.GONE
            micIcon.setImageResource(R.drawable.ic_mic)
            recordBtn.background = LizmoUi.rippleSurface(this, LizmoUi.ACCENT, 12)
            resetCalibrationSession()
            statusTv.text = "Saved voice calibration reset to defaults."
        } catch (e: Exception) {
            statusTv.text = "Failed to reset calibration: ${e.message}"
        }
    }

    override fun onPause() {
        h.removeCallbacksAndMessages(null)
        recording = false
        destroyRecognizer()
        if (isFinishing && Prefs.voiceOn(this) && hasMic() && !VoiceService.running) {
            try { VoiceService.start(this) } catch (e: Exception) {}
        }
        super.onPause()
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        destroyRecognizer()
        resetCurrentProfiler()
        super.onDestroy()
    }
}
