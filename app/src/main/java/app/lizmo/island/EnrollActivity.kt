package app.lizmo.island

import ai.picovoice.eagle.EagleProfiler
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max

/**
 * Google-Assistant-style 3-phrase voice setup and calibration:
 *  1) "Hello Lizmo"
 *  2) "Lizmo play song"
 *  3) "Lizmo pause music"
 * Works 100% on-device using Android's SpeechRecognizer + RMS profiling (no API key needed),
 * learning personalized wake aliases and calibrating the ambient-noise / voice threshold.
 * If a Picovoice AccessKey is also configured, optionally lets the user train Eagle speaker lock.
 */
class EnrollActivity : Activity() {

    private val h = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var recording = false
    private var step = 0
    private var calibrated = false

    // Calibration measurements collected across the 3 spoken samples
    private val quietRmsSamples = ArrayList<Float>()
    private val speechRmsSamples = ArrayList<Float>()
    private val learnedAliases = LinkedHashSet<String>()
    private var stepHeardSpeech = false
    private var stepRmsAll = ArrayList<Float>()

    // Optional Picovoice Eagle speaker lock state (only used when user has an AccessKey and taps it)
    private var profiler: EagleProfiler? = null
    private var eagleRecording = false
    private var eagleTakes = 0
    private var eaglePct = 0f

    private lateinit var stepTv: TextView
    private lateinit var promptTv: TextView
    private lateinit var vuContainer: FrameLayout
    private lateinit var vuBar: FrameLayout
    private lateinit var progressTv: TextView
    private lateinit var progressBar: FrameLayout
    private lateinit var progressFill: FrameLayout
    private lateinit var statusTv: TextView
    private lateinit var recordBtn: Button
    private lateinit var retryBtn: Button
    private lateinit var deleteBtn: Button
    private lateinit var eagleBtn: Button
    private lateinit var strictnessContainer: LinearLayout

    private val prompts = listOf(
        "\u201CHello Lizmo\u201D",
        "\u201CLizmo play song\u201D",
        "\u201CLizmo pause music\u201D"
    )

    private val hints = listOf(
        "Say it in your normal speaking voice",
        "Speak naturally as if playing music",
        "One final phrase to calibrate your voice"
    )

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0B0B0F"))
            setPadding(dp(20), dp(36), dp(20), dp(32))
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B0B0F"))
            addView(root)
        }

        fun tv(size: Float, bold: Boolean = false, a: Float = 1f, color: Int = Color.WHITE) = TextView(this).apply {
            setTextColor(color)
            textSize = size
            alpha = a
            gravity = Gravity.CENTER
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

        root.addView(tv(24f, bold = true).also {
            it.text = "\uD83C\uDFA4  Voice Match & Calibration"
            it.setPadding(0, 0, 0, dp(8))
        })

        root.addView(tv(13f, a = 0.72f).also {
            it.text = "Speak 3 quick phrases so Lizmo learns how you say \"Hello Lizmo\" and calibrates to your voice & room noise. Saying \"Hello Lizmo\" wakes Lizmo for ~6 seconds, then auto-sleeps if quiet."
            it.setPadding(0, 0, 0, dp(22))
        })

        stepTv = tv(13f, bold = true, color = Color.parseColor("#C4B5FD")).also {
            it.setPadding(0, 0, 0, dp(8))
        }
        root.addView(stepTv)

        promptTv = tv(21f, bold = true).also {
            it.setPadding(dp(16), dp(18), dp(16), dp(18))
            it.background = GradientDrawable().apply {
                setColor(Color.parseColor("#151522"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#337C5CFC"))
            }
        }
        root.addView(promptTv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) })

        // Live VU Meter
        vuContainer = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1AFFFFFF"))
                cornerRadius = dp(8).toFloat()
            }
        }
        vuBar = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#22C55E"))
                cornerRadius = dp(8).toFloat()
            }
        }
        vuContainer.addView(vuBar, FrameLayout.LayoutParams(dp(4), FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(vuContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(10)
        ).apply { bottomMargin = dp(14) })

        // Calibration Progress Bar
        progressBar = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1AFFFFFF"))
                cornerRadius = dp(8).toFloat()
            }
        }
        progressFill = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7C5CFC"))
                cornerRadius = dp(8).toFloat()
            }
        }
        progressBar.addView(progressFill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(progressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(12)
        ).apply { bottomMargin = dp(8) })

        progressTv = tv(14f, bold = true, a = 0.9f)
        root.addView(progressTv)

        statusTv = tv(13f, a = 0.85f, color = Color.parseColor("#E0E0E0")).also {
            it.setPadding(0, dp(10), 0, dp(18))
        }
        root.addView(statusTv)

        // Primary Record / Done Button
        recordBtn = Button(this).apply {
            isAllCaps = false
            textSize = 15f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7C5CFC"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setOnClickListener {
                if (calibrated) finish() else startStep()
            }
        }
        root.addView(recordBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        // Retry Current Step / Restart Button
        retryBtn = Button(this).apply {
            text = "\u21BA  Restart Calibration"
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.parseColor("#C4B5FD"))
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), Color.parseColor("#337C5CFC"))
                cornerRadius = dp(10).toFloat()
            }
            visibility = View.GONE
            setOnClickListener {
                resetCalibrationSession()
                startStep()
            }
        }
        root.addView(retryBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        // Optional Picovoice Eagle Speaker Lock (only shown when Picovoice key is configured)
        val hasPicoKey = Prefs.picoKey(this).isNotBlank()
        eagleBtn = Button(this).apply {
            text = "\u26A1  Also Train Eagle Speaker Lock (Picovoice)"
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.parseColor("#EC4899"))
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), Color.parseColor("#55EC4899"))
                cornerRadius = dp(10).toFloat()
            }
            visibility = if (hasPicoKey) View.VISIBLE else View.GONE
            setOnClickListener { recordEagleTake() }
        }
        root.addView(eagleBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        strictnessContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            visibility = if (hasPicoKey) View.VISIBLE else View.GONE
        }
        val strictTitle = tv(13f, bold = true).apply {
            text = "Speaker Lock Strictness:"
            gravity = Gravity.START
            setPadding(0, 0, 0, dp(6))
        }
        strictnessContainer.addView(strictTitle)
        val strictRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf("Relaxed", "Balanced", "Strict").forEachIndexed { idx, name ->
            val cur = Prefs.lockLevel(this)
            val btn = Button(this).apply {
                text = name
                isAllCaps = false
                textSize = 12f
                setTextColor(if (cur == idx) Color.WHITE else Color.parseColor("#99FFFFFF"))
                background = GradientDrawable().apply {
                    setColor(if (cur == idx) Color.parseColor("#337C5CFC") else Color.parseColor("#0DFFFFFF"))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), if (cur == idx) Color.parseColor("#7C5CFC") else Color.parseColor("#22FFFFFF"))
                }
                setOnClickListener {
                    Prefs.setLockLevel(this@EnrollActivity, idx)
                    refreshStrictness(strictRow)
                }
            }
            strictRow.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), 0)
            })
        }
        strictnessContainer.addView(strictRow)
        root.addView(strictnessContainer)

        // Delete / Reset Calibration button
        val hasSaved = Prefs.voiceCalibrated(this) || VoiceService.voiceProfileFile(this).exists()
        deleteBtn = Button(this).apply {
            text = "\uD83D\uDDD1\uFE0F  Reset Saved Voice Calibration"
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.parseColor("#EF4444"))
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), Color.parseColor("#44EF4444"))
                cornerRadius = dp(10).toFloat()
            }
            visibility = if (hasSaved) View.VISIBLE else View.GONE
            setOnClickListener { resetSavedCalibration() }
        }
        root.addView(deleteBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        val closeBtn = Button(this).apply {
            text = "Close"
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.parseColor("#99FFFFFF"))
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener { finish() }
        }
        root.addView(closeBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        setContentView(scroll)
        refreshStepUi()
    }

    private fun refreshStrictness(row: LinearLayout) {
        val cur = Prefs.lockLevel(this)
        for (i in 0 until row.childCount) {
            val b = row.getChildAt(i) as? Button ?: continue
            val sel = (i == cur)
            b.setTextColor(if (sel) Color.WHITE else Color.parseColor("#99FFFFFF"))
            (b.background as? GradientDrawable)?.apply {
                setColor(if (sel) Color.parseColor("#337C5CFC") else Color.parseColor("#0DFFFFFF"))
                setStroke(dp(1), if (sel) Color.parseColor("#7C5CFC") else Color.parseColor("#22FFFFFF"))
            }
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
                pct < 0.4f -> Color.parseColor("#22C55E")
                pct < 0.75f -> Color.parseColor("#F59E0B")
                else -> Color.parseColor("#EF4444")
            }
            (vuBar.background as? GradientDrawable)?.setColor(color)
            val w = (vuContainer.width * pct).toInt().coerceAtLeast(dp(4))
            vuBar.layoutParams = FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.MATCH_PARENT)
        }
    }

    private fun refreshStepUi() {
        val idx = step.coerceIn(0, prompts.lastIndex)
        stepTv.text = "Phrase ${idx + 1} of ${prompts.size}"
        promptTv.text = "Say clearly:\n${prompts[idx]}\n\n${hints[idx]}"
        updateProgress((step * 100) / prompts.size)
        recordBtn.text = if (step == 0) "\uD83C\uDFA4  Start Voice Setup" else "\uD83C\uDFA4  Record Phrase ${step + 1}"
        recordBtn.isEnabled = !recording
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
        statusTv.text = "Tap Start to speak the 3 calibration phrases."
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
            statusTv.text = "\u26A0 No Android speech recognizer is available on this device."
            return
        }

        // Release mic from background VoiceService cleanly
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
        retryBtn.visibility = View.VISIBLE
        statusTv.text = "\uD83C\uDF99\uFE0F Listening\u2026 speak ${prompts[step]} now"

        try {
            val r = SpeechRecognizer.createSpeechRecognizer(this)
            rec = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    statusTv.text = "\uD83C\uDF99\uFE0F Mic open — say ${prompts[step]}"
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
                    if (!stepHeardSpeech) {
                        quietRmsSamples.add(rmsdB)
                    } else {
                        speechRmsSamples.add(rmsdB)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!p.isNullOrBlank()) {
                        statusTv.text = "Hearing: \"$p\""
                    }
                }

                override fun onError(error: Int) {
                    recording = false
                    recordBtn.isEnabled = true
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
            recordBtn.isEnabled = true
            statusTv.text = "Couldn't start speech recognizer: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun handleStepResult(candidates: List<String>) {
        if (candidates.isEmpty()) {
            recordBtn.isEnabled = true
            statusTv.text = "Nothing heard — tap Record to try phrase ${step + 1} again."
            refreshStepUi()
            return
        }

        // If onBeginningOfSpeech never fired, infer quiet vs speech split from sorted RMS readings
        if (stepRmsAll.isNotEmpty() && speechRmsSamples.isEmpty()) {
            val sorted = stepRmsAll.sorted()
            val split = (sorted.size * 0.35).toInt().coerceAtLeast(1)
            quietRmsSamples.addAll(sorted.take(split))
            speechRmsSamples.addAll(sorted.drop(split))
        }

        val wakeCsv = Prefs.wake(this)
        if (!WakeWord.isCalibrationAcceptable(candidates, step, wakeCsv)) {
            recordBtn.isEnabled = true
            statusTv.text = "Heard \"${candidates[0]}\" — please say ${prompts[step]} clearly and tap Record."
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
            statusTv.text = "\u2713 Captured \"$heard\"! Preparing phrase ${step + 1}\u2026"
            refreshStepUi()
            recordBtn.isEnabled = false
            h.postDelayed({ startStep() }, 1100L)
        } else {
            runCalibrationAnimation()
        }
    }

    private fun runCalibrationAnimation() {
        stepTv.text = "Calibrating Your Voice\u2026"
        promptTv.text = "Analyzing ambient noise floor, speaking volume, and your \"Hello Lizmo\" profile\u2026"
        statusTv.text = "Almost ready\u2026"
        recordBtn.isEnabled = false
        updateProgress(82, "Calibrating: 82%")
        h.postDelayed({
            updateProgress(94, "Calibrating: 94%")
            h.postDelayed({ saveCalibratedProfile() }, 450L)
        }, 450L)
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
        stepTv.text = "\u2705 Voice Calibration Complete"
        promptTv.text = "Say \"Hello Lizmo\" anytime!\n\nLizmo wakes for ~6 seconds to hear your command, then auto-sleeps if you stay quiet."
        updateProgress(100, "Voice Profile: 100% Calibrated")
        statusTv.text = "Noise: %.1f dB  •  Voice: %.1f dB  •  Gate: %.1f dB\nAliases: %s"
            .format(noiseDb, speechDb, thresholdDb, finalWake)
        recordBtn.text = "\u2713 Done — Start Listening"
        recordBtn.isEnabled = true
        retryBtn.visibility = View.VISIBLE
        deleteBtn.visibility = View.VISIBLE
    }

    // ── Optional Picovoice Eagle Speaker Lock ──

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
            statusTv.text = "\u26A0 Add a Picovoice AccessKey in Settings to use Eagle speaker lock."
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
        statusTv.text = "\uD83C\uDF99\uFE0F Eagle Speaker Sample ${eagleTakes + 1} — speak naturally for ~6s\u2026"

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
                            statusTv.text = "\u2705 Eagle Speaker Lock saved! Lizmo will only respond to your voice."
                        } catch (e: Exception) {
                            statusTv.text = "Couldn't save Eagle profile: " + (e.message ?: e.javaClass.simpleName)
                        }
                    } else {
                        statusTv.text = "Eagle progress ${result.toInt()}% — tap Eagle button again to add another sample."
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
