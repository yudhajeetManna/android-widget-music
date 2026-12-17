package app.lizmo.island

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var headerBadge: TextView
    private lateinit var s1Chip: TextView
    private lateinit var s2Chip: TextView
    private lateinit var s3Chip: TextView
    private lateinit var voiceSw: Switch
    private lateinit var voiceStatus: TextView
    private lateinit var vuBar: FrameLayout
    private lateinit var vuContainer: FrameLayout
    private lateinit var platformTv: TextView
    private lateinit var voiceLockSw: Switch
    private lateinit var enrollStatusTv: TextView
    private lateinit var deleteVoiceBtn: LinearLayout
    private val sensButtons = ArrayList<TextView>()

    private var testRec: SpeechRecognizer? = null
    private var syncing = false
    private val h = Handler(Looper.getMainLooper())
    private val langs = listOf("en-IN", "en-US", "en-GB", "hi-IN")
    private val builtins = listOf("JARVIS", "PICOVOICE", "COMPUTER", "BUMBLEBEE")

    private fun dp(v: Int): Int = LizmoUi.dp(this, v)
    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun cardLp(topDp: Int = 0, bottomDp: Int = 12) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(16), dp(topDp), dp(16), dp(bottomDp))
        }

    private fun commandRow(say: String, action: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
            addView(TextView(context).apply {
                text = say
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(LizmoUi.TEXT_PRIMARY)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(9), dp(4), dp(9), dp(4))
                background = LizmoUi.roundedBg(LizmoUi.SURFACE_ELEVATED, 8, LizmoUi.STROKE_SUBTLE, 1, context)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(10) }
            })
            addView(LizmoUi.tv(context, action, 12f, LizmoUi.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LizmoUi.applySystemBars(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, dp(40))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(LizmoUi.BG)
            addView(root)
        }

        // ── COMPACT PRO HEADER ────────────────────────────────────────────────
        val topHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(16))
        }
        val appIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher_brand)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, out: Outline) {
                    out.setRoundRect(0, 0, view.width, view.height, dp(10).toFloat())
                }
            }
        }
        topHeader.addView(appIcon, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
        topHeader.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(LizmoUi.tv(this@MainActivity, "Lizmo", 20f, LizmoUi.TEXT_PRIMARY, bold = true))
            addView(LizmoUi.tv(this@MainActivity, "Music Overlay & Voice", 12f, LizmoUi.TEXT_SECONDARY))
        })
        headerBadge = LizmoUi.statusPill(this, "Standby", LizmoUi.TEXT_SECONDARY, LizmoUi.SURFACE, LizmoUi.STROKE)
        topHeader.addView(headerBadge)
        root.addView(topHeader)

        // ── QUICK ACTIONS ─────────────────────────────────────────────────────
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(12))
            addView(LizmoUi.secondaryButton(
                this@MainActivity,
                "Search Catalog",
                R.drawable.ic_search,
                LizmoUi.TEXT_PRIMARY,
                LizmoUi.SURFACE,
                LizmoUi.STROKE
            ) {
                startActivity(Intent(this@MainActivity, SearchActivity::class.java))
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            })
            addView(LizmoUi.primaryButton(
                this@MainActivity,
                "Voice Search",
                R.drawable.ic_mic,
                LizmoUi.ACCENT
            ) {
                startActivity(Intent(this@MainActivity, SearchActivity::class.java).putExtra(SearchActivity.EXTRA_VOICE, true))
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
            })
        })

        // ── PERMISSIONS ───────────────────────────────────────────────────────
        root.addView(LizmoUi.sectionLabel(this, "Permissions"))
        val setupCard = LizmoUi.card(this, 16) {
            fun permRow(iconRes: Int, title: String, sub: String, chipRef: (TextView) -> Unit, onClick: () -> Unit): LinearLayout =
                LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                    addView(LizmoUi.icon(this@MainActivity, iconRes, 18, LizmoUi.TEXT_SECONDARY).apply {
                        (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12)
                    })
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(LizmoUi.tv(this@MainActivity, title, 14f, LizmoUi.TEXT_PRIMARY, bold = true))
                        addView(LizmoUi.tv(this@MainActivity, sub, 11f, LizmoUi.TEXT_TERTIARY))
                    })
                    val c = LizmoUi.statusPill(this@MainActivity, "Checking", LizmoUi.TEXT_SECONDARY, LizmoUi.SURFACE_ELEVATED)
                    chipRef(c)
                    c.setOnClickListener { onClick() }
                    addView(c)
                }

            addView(permRow(R.drawable.ic_bell, "Notification Access", "Track info & media controls", { s1Chip = it }) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            })
            addView(LizmoUi.divider(this@MainActivity))
            addView(permRow(R.drawable.ic_layers, "Display Over Apps", "Floating dynamic island overlay", { s2Chip = it }) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
            addView(LizmoUi.divider(this@MainActivity))
            addView(permRow(R.drawable.ic_mic, "Microphone", "Standby wake & voice calibration", { s3Chip = it }) {
                if (!hasMic()) askMic(7) else Toast.makeText(this@MainActivity, "Microphone already granted", Toast.LENGTH_SHORT).show()
            })
        }
        root.addView(setupCard, cardLp())

        // ── VOICE ASSISTANT & CALIBRATION ─────────────────────────────────────
        root.addView(LizmoUi.sectionLabel(this, "Voice Assistant"))
        val voiceCard = LizmoUi.card(this, 16) {
            addView(LizmoUi.cardHeader(
                this@MainActivity,
                R.drawable.ic_wave,
                "Hands-Free Wake Control",
                "Say \"Hello Lizmo\" to wake for 6.5s, then auto-sleep if quiet",
                LizmoUi.ACCENT
            ))

            voiceSw = LizmoUi.proSwitch(this@MainActivity, "Enable Standby Wake Listening", Prefs.voiceOn(this@MainActivity)) { on ->
                if (syncing) return@proSwitch
                if (on) {
                    if (hasMic()) enableVoice() else askMic(7)
                } else {
                    Prefs.setVoiceOn(this@MainActivity, false)
                    VoiceService.stop(this@MainActivity)
                    VoiceBus.log("Voice control is off")
                    refreshHeaderBadge()
                }
            }
            addView(voiceSw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })

            addView(LizmoUi.divider(this@MainActivity))

            // 3-Phrase Calibration Status & CTA
            addView(LizmoUi.tv(this@MainActivity, "Voice Match & Noise Calibration", 13f, LizmoUi.TEXT_PRIMARY, bold = true))
            enrollStatusTv = LizmoUi.tv(this@MainActivity, "Checking calibration…", 12f, LizmoUi.TEXT_SECONDARY).apply {
                setPadding(0, dp(3), 0, dp(10))
            }
            addView(enrollStatusTv)

            addView(LizmoUi.primaryButton(this@MainActivity, "Calibrate Voice (3 Phrases)", R.drawable.ic_sliders, LizmoUi.ACCENT) {
                startActivity(Intent(this@MainActivity, EnrollActivity::class.java))
            })

            deleteVoiceBtn = LizmoUi.secondaryButton(
                this@MainActivity,
                "Reset Voice Calibration",
                null,
                LizmoUi.RED,
                LizmoUi.RED_SOFT,
                Color.parseColor("#33F87171")
            ) {
                val f = VoiceService.voiceProfileFile(this@MainActivity)
                if (f.exists()) f.delete()
                Prefs.setLock(this@MainActivity, false)
                Prefs.setVoiceCalibrated(this@MainActivity, false)
                Prefs.setWake(this@MainActivity, Prefs.DEFAULT_WAKE)
                voiceLockSw.isChecked = false
                refreshEnrollStatus()
                refreshHeaderBadge()
                Toast.makeText(this@MainActivity, "Voice calibration reset", Toast.LENGTH_SHORT).show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                }
            }
            addView(deleteVoiceBtn)

            addView(LizmoUi.divider(this@MainActivity))

            // Mic Active Window
            addView(LizmoUi.tv(this@MainActivity, "Microphone Active Window", 13f, LizmoUi.TEXT_PRIMARY, bold = true))
            val modeRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, dp(10))
            }
            val isMusicOnly = Prefs.micMode(this@MainActivity) == "music"
            val btnAlways = TextView(this@MainActivity).apply {
                text = "Always Ready"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(9), dp(10), dp(9))
            }
            val btnMusic = TextView(this@MainActivity).apply {
                text = "While Music Plays"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(9), dp(10), dp(9))
            }
            fun updateModeButtons(musicOnly: Boolean) {
                btnAlways.setTextColor(if (!musicOnly) LizmoUi.TEXT_PRIMARY else LizmoUi.TEXT_SECONDARY)
                btnAlways.background = LizmoUi.roundedBg(
                    if (!musicOnly) LizmoUi.ACCENT_SOFT else LizmoUi.SURFACE_ELEVATED,
                    10,
                    if (!musicOnly) LizmoUi.ACCENT_STROKE else LizmoUi.STROKE_SUBTLE,
                    1,
                    this@MainActivity
                )
                btnMusic.setTextColor(if (musicOnly) LizmoUi.TEXT_PRIMARY else LizmoUi.TEXT_SECONDARY)
                btnMusic.background = LizmoUi.roundedBg(
                    if (musicOnly) LizmoUi.ACCENT_SOFT else LizmoUi.SURFACE_ELEVATED,
                    10,
                    if (musicOnly) LizmoUi.ACCENT_STROKE else LizmoUi.STROKE_SUBTLE,
                    1,
                    this@MainActivity
                )
            }
            updateModeButtons(isMusicOnly)
            btnAlways.setOnClickListener {
                Prefs.setMicMode(this@MainActivity, "always")
                updateModeButtons(false)
            }
            btnMusic.setOnClickListener {
                Prefs.setMicMode(this@MainActivity, "music")
                updateModeButtons(true)
            }
            modeRow.addView(btnAlways, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
            modeRow.addView(btnMusic, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) })
            addView(modeRow)

            // Noise Gate Sensitivity
            addView(LizmoUi.tv(this@MainActivity, "Noise Gate Sensitivity", 13f, LizmoUi.TEXT_PRIMARY, bold = true))
            val sensRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, dp(10))
            }
            val sensOptions = listOf("Auto", "Low", "Med", "High")
            sensButtons.clear()
            sensOptions.forEachIndexed { idx, label ->
                val b = TextView(this@MainActivity).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                    setOnClickListener {
                        if (idx == 0) {
                            if (!Prefs.voiceCalibrated(this@MainActivity)) {
                                Toast.makeText(this@MainActivity, "Complete 3-Phrase Calibration first for Auto gate.", Toast.LENGTH_SHORT).show()
                                return@setOnClickListener
                            }
                            Prefs.setUseCalibratedGate(this@MainActivity, true)
                        } else {
                            Prefs.setUseCalibratedGate(this@MainActivity, false)
                            Prefs.setMicSensitivity(
                                this@MainActivity,
                                when (idx) {
                                    1 -> MicSensitivity.LOW
                                    2 -> MicSensitivity.MEDIUM
                                    else -> MicSensitivity.HIGH
                                }
                            )
                        }
                        refreshSensButtons()
                        refreshEnrollStatus()
                    }
                }
                sensButtons.add(b)
                sensRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                })
            }
            refreshSensButtons()
            addView(sensRow)

            // Live VU & Diagnostics
            addView(LizmoUi.tv(this@MainActivity, "Live Input Level", 12f, LizmoUi.TEXT_SECONDARY, bold = true).apply {
                setPadding(0, dp(2), 0, dp(6))
            })
            vuContainer = FrameLayout(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)).apply {
                    bottomMargin = dp(8)
                }
                background = LizmoUi.roundedBg(LizmoUi.SURFACE_ELEVATED, 4, 0, 0, this@MainActivity)
            }
            vuBar = FrameLayout(this@MainActivity).apply {
                layoutParams = FrameLayout.LayoutParams(dp(4), FrameLayout.LayoutParams.MATCH_PARENT).apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }
                background = LizmoUi.roundedBg(LizmoUi.GREEN, 4, 0, 0, this@MainActivity)
            }
            vuContainer.addView(vuBar)
            addView(vuContainer)

            voiceStatus = LizmoUi.tv(this@MainActivity, VoiceBus.lastLog, 12f, LizmoUi.TEXT_SECONDARY).apply {
                setPadding(0, dp(2), 0, dp(12))
            }
            addView(voiceStatus)

            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(LizmoUi.secondaryButton(this@MainActivity, "Test Mic", R.drawable.ic_mic) { testMic() }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
                })
                addView(LizmoUi.secondaryButton(this@MainActivity, "Battery Mode") {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
                })
            })
        }
        root.addView(voiceCard, cardLp())

        // ── WAKE ENGINE & ADVANCED SETTINGS ───────────────────────────────────
        root.addView(LizmoUi.sectionLabel(this, "Wake & Engine"))
        val engineCard = LizmoUi.card(this, 16) {
            addView(LizmoUi.cardHeader(
                this@MainActivity,
                R.drawable.ic_bolt,
                "Recognition & Aliases",
                "Fine-tune language, wake aliases, or optional Picovoice engine",
                LizmoUi.INFO
            ))

            // Voice language
            val langRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            langRow.addView(LizmoUi.tv(this@MainActivity, "Recognition Language", 13f, LizmoUi.TEXT_PRIMARY, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val langChip = LizmoUi.statusPill(this@MainActivity, Prefs.voiceLang(this@MainActivity), LizmoUi.INFO, LizmoUi.SURFACE_ELEVATED, LizmoUi.STROKE)
            langChip.setOnClickListener {
                val next = langs[(langs.indexOf(Prefs.voiceLang(this@MainActivity)) + 1) % langs.size]
                Prefs.setVoiceLang(this@MainActivity, next)
                langChip.text = next
            }
            langRow.addView(langChip)
            addView(langRow)

            addView(LizmoUi.divider(this@MainActivity))

            // Wake word aliases
            addView(LizmoUi.tv(this@MainActivity, "Wake Phrases & Aliases", 13f, LizmoUi.TEXT_PRIMARY, bold = true))
            val wakeInput = LizmoUi.inputField(this@MainActivity, "hello lizmo, hey lizmo, lizmo", Prefs.wake(this@MainActivity)).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6); bottomMargin = dp(8)
                }
            }
            addView(wakeInput)
            addView(LizmoUi.secondaryButton(this@MainActivity, "Save Wake Aliases") {
                val list = wakeInput.text.toString().split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                if (list.isNotEmpty()) {
                    Prefs.setWake(this@MainActivity, list.joinToString(", "))
                    Toast.makeText(this@MainActivity, "Wake aliases saved", Toast.LENGTH_SHORT).show()
                }
            })

            addView(LizmoUi.divider(this@MainActivity))

            // Optional Picovoice key + Eagle Speaker Lock
            addView(LizmoUi.tv(this@MainActivity, "Picovoice AccessKey (Optional)", 13f, LizmoUi.TEXT_PRIMARY, bold = true))
            addView(LizmoUi.tv(this@MainActivity, "Only needed for Porcupine offline acoustic wake word or Eagle voice lock.", 11f, LizmoUi.TEXT_TERTIARY).apply {
                setPadding(0, dp(2), 0, dp(6))
            })
            val keyInput = LizmoUi.inputField(this@MainActivity, "Optional key from console.picovoice.ai", Prefs.picoKey(this@MainActivity)).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            }
            addView(keyInput)
            addView(LizmoUi.secondaryButton(this@MainActivity, "Save AccessKey") {
                val key = keyInput.text.toString().trim()
                Prefs.setPicoKey(this@MainActivity, key)
                refreshHeaderBadge()
                Toast.makeText(this@MainActivity, if (key.isNotEmpty()) "Key saved" else "Key cleared", Toast.LENGTH_SHORT).show()
                if (Prefs.voiceOn(this@MainActivity) && hasMic()) {
                    VoiceService.stop(this@MainActivity)
                    h.postDelayed({ VoiceService.start(this@MainActivity) }, 400)
                }
            })

            val ppn = VoiceService.customKeywordFile(this@MainActivity)
            if (!ppn.exists()) {
                val builtinRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(10), 0, dp(2))
                }
                builtinRow.addView(LizmoUi.tv(this@MainActivity, "Built-in Porcupine Word", 12f, LizmoUi.TEXT_SECONDARY).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                val builtinChip = LizmoUi.statusPill(this@MainActivity, Prefs.builtin(this@MainActivity), LizmoUi.TEXT_PRIMARY, LizmoUi.SURFACE_ELEVATED, LizmoUi.STROKE)
                builtinChip.setOnClickListener {
                    val next = builtins[(builtins.indexOf(Prefs.builtin(this@MainActivity)) + 1) % builtins.size]
                    Prefs.setBuiltin(this@MainActivity, next)
                    builtinChip.text = next
                    if (Prefs.voiceOn(this@MainActivity) && hasMic()) {
                        VoiceService.stop(this@MainActivity)
                        h.postDelayed({ VoiceService.start(this@MainActivity) }, 400)
                    }
                }
                builtinRow.addView(builtinChip)
                addView(builtinRow)
            }

            voiceLockSw = LizmoUi.proSwitch(this@MainActivity, "Eagle Speaker Lock (Requires Key)", Prefs.lock(this@MainActivity)) { on ->
                val profileExists = VoiceService.voiceProfileFile(this@MainActivity).exists()
                if (on && !profileExists) {
                    Toast.makeText(this@MainActivity, "Train Eagle Lock inside Calibrate Voice first.", Toast.LENGTH_SHORT).show()
                    voiceLockSw.isChecked = false
                } else {
                    Prefs.setLock(this@MainActivity, on)
                    if (VoiceService.running) {
                        VoiceService.stop(this@MainActivity)
                        h.postDelayed({ VoiceService.start(this@MainActivity) }, 300)
                    }
                }
            }
            addView(voiceLockSw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
        }
        root.addView(engineCard, cardLp())

        // ── ACTIVE MUSIC PLATFORM ─────────────────────────────────────────────
        root.addView(LizmoUi.sectionLabel(this, "Music Platform"))
        val platformCard = LizmoUi.card(this, 16) {
            addView(LizmoUi.cardHeader(
                this@MainActivity,
                R.drawable.ic_music,
                "Active Media Session",
                "Voice search commands target your currently active player",
                LizmoUi.GREEN
            ))
            platformTv = LizmoUi.tv(this@MainActivity, "No active session checked yet.", 12f, LizmoUi.TEXT_SECONDARY).apply {
                setPadding(0, dp(2), 0, dp(10))
            }
            addView(platformTv)
            addView(LizmoUi.secondaryButton(this@MainActivity, "Detect Active Player", R.drawable.ic_music) {
                val pkg = Playback.activeMusicPackage(this@MainActivity)
                platformTv.setTextColor(if (pkg != null) LizmoUi.GREEN else LizmoUi.AMBER)
                platformTv.text = if (pkg != null) {
                    val name = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
                               catch (e: Exception) { pkg }
                    "Active: $name ($pkg)"
                } else {
                    "No active media session — start playback in your music app first."
                }
            })
        }
        root.addView(platformCard, cardLp())

        // ── VOICE COMMANDS REFERENCE ──────────────────────────────────────────
        root.addView(LizmoUi.sectionLabel(this, "Voice Commands"))
        val cmdCard = LizmoUi.card(this, 16) {
            addView(LizmoUi.tv(this@MainActivity, "Playback & Search", 12f, LizmoUi.TEXT_TERTIARY, bold = true).apply {
                setPadding(0, 0, 0, dp(4))
            })
            addView(commandRow("pause / resume", "Pause or resume playback"))
            addView(commandRow("next / go back", "Skip or previous track"))
            addView(commandRow("restart", "Replay current track"))
            addView(commandRow("play Starboy", "Search and play in active app"))
            addView(LizmoUi.divider(this@MainActivity))
            addView(LizmoUi.tv(this@MainActivity, "Volume & Seeking", 12f, LizmoUi.TEXT_TERTIARY, bold = true).apply {
                setPadding(0, 0, 0, dp(4))
            })
            addView(commandRow("louder / quieter", "Step volume up or down"))
            addView(commandRow("volume 60%", "Set exact media volume"))
            addView(commandRow("forward 30s / rewind", "Seek within current track"))
            addView(LizmoUi.divider(this@MainActivity))
            addView(LizmoUi.tv(this@MainActivity, "Modes & Info", 12f, LizmoUi.TEXT_TERTIARY, bold = true).apply {
                setPadding(0, 0, 0, dp(4))
            })
            addView(commandRow("shuffle on / off", "Toggle shuffle mode"))
            addView(commandRow("repeat one / all / off", "Change repeat mode"))
            addView(commandRow("what's playing", "Show current track & artist"))
        }
        root.addView(cmdCard, cardLp())

        setContentView(scroll)

        if (Prefs.isFirstLaunch(this)) {
            Prefs.setFirstLaunchDone(this)
            if (!hasMic()) askMic(7) else { if (!VoiceService.running) enableVoice() }
        }
    }

    private fun refreshHeaderBadge() {
        val voiceEnabled = Prefs.voiceOn(this)
        val keyPresent = Prefs.picoKey(this).isNotBlank()
        val cal = Prefs.voiceCalibrated(this)
        when {
            !voiceEnabled -> {
                headerBadge.text = "Voice Off"
                headerBadge.setTextColor(LizmoUi.TEXT_TERTIARY)
                headerBadge.background = LizmoUi.roundedBg(LizmoUi.SURFACE, 20, LizmoUi.STROKE, 1, this)
            }
            keyPresent -> {
                headerBadge.text = "Porcupine Active"
                headerBadge.setTextColor(LizmoUi.GREEN)
                headerBadge.background = LizmoUi.roundedBg(LizmoUi.GREEN_SOFT, 20, Color.parseColor("#4434D399"), 1, this)
            }
            cal -> {
                headerBadge.text = "Calibrated"
                headerBadge.setTextColor(LizmoUi.GREEN)
                headerBadge.background = LizmoUi.roundedBg(LizmoUi.GREEN_SOFT, 20, Color.parseColor("#4434D399"), 1, this)
            }
            else -> {
                headerBadge.text = "Standby"
                headerBadge.setTextColor(LizmoUi.INFO)
                headerBadge.background = LizmoUi.roundedBg(LizmoUi.ACCENT_SOFT, 20, LizmoUi.ACCENT_STROKE, 1, this)
            }
        }
    }

    private fun refreshEnrollStatus() {
        val cal = Prefs.voiceCalibrated(this)
        val eagleEnrolled = VoiceService.voiceProfileFile(this).exists()
        val locked = Prefs.lock(this)
        val gateDb = Prefs.effectiveRmsThresholdDb(this)
        enrollStatusTv.text = when {
            cal && eagleEnrolled && locked -> "Calibrated (Gate %.1f dB) + Eagle Lock active".format(gateDb)
            cal -> "Calibrated (Gate %.1f dB) — ready for \"Hello Lizmo\"".format(gateDb)
            eagleEnrolled && locked -> "Eagle Speaker Lock active"
            else -> "Not calibrated yet — record 3 phrases to tune your voice gate"
        }
        enrollStatusTv.setTextColor(if (cal || eagleEnrolled) LizmoUi.GREEN else LizmoUi.TEXT_SECONDARY)
        deleteVoiceBtn.visibility = if (cal || eagleEnrolled) View.VISIBLE else View.GONE
        voiceLockSw.isChecked = locked
    }

    private fun askMic(code: Int) {
        val perms = if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        else arrayOf(Manifest.permission.RECORD_AUDIO)
        requestPermissions(perms, code)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 7 && requestCode != 8) return
        if (hasMic()) {
            if (requestCode == 7) enableVoice() else testMic()
        } else {
            if (requestCode == 7) { syncing = true; voiceSw.isChecked = false; syncing = false }
            voiceStatus.text = "Microphone permission denied."
        }
        updatePermChips()
        refreshHeaderBadge()
    }

    private fun enableVoice() {
        Prefs.setVoiceOn(this, true)
        VoiceService.start(this)
        refreshHeaderBadge()
    }

    private fun testMic() {
        if (!hasMic()) { askMic(8); return }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceStatus.text = "No speech recognizer found on device."
            return
        }

        VoiceService.stop(this)
        voiceStatus.text = "Listening — say \"Hello Lizmo\" or a command…"
        updateVu(-2f)

        try {
            testRec?.destroy()
            val r = SpeechRecognizer.createSpeechRecognizer(this)
            testRec = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { voiceStatus.text = "Mic open — speak now…" }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    updateVu(rmsdB)
                    runOnUiThread { voiceStatus.text = "Input Level: %.1f dB".format(rmsdB) }
                }
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(t: Int, p: Bundle?) {}
                override fun onPartialResults(pr: Bundle?) {
                    val p = pr?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!p.isNullOrBlank()) voiceStatus.text = "Hearing: \"$p\""
                }
                override fun onError(error: Int) {
                    voiceStatus.text = "Test error: " + speechErrorName(error)
                    updateVu(-2f)
                    resumeVoiceIfOn()
                }
                override fun onResults(results: Bundle?) {
                    val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                    val isCtrl = VoiceCommands.isControl(said)
                    val rest = WakeWord.extract(said, Prefs.wake(this@MainActivity))
                    val keyActive = Prefs.picoKey(this@MainActivity).isNotBlank()

                    val report = StringBuilder()
                    report.append("Heard: \"$said\"\n")
                    if (isCtrl) {
                        report.append("Matched Control: \"${VoiceCommands.normalize(said)}\"\n")
                    } else if (rest != null) {
                        report.append("Matched Wake Word (Command: \"$rest\")\n")
                    } else {
                        report.append("No control or wake word matched.\n")
                    }
                    report.append(
                        if (keyActive) "Engine: Porcupine acoustic wake word"
                        else "Engine: Standby Wake Mode (Gate: %.1f dB)".format(Prefs.effectiveRmsThresholdDb(this@MainActivity))
                    )

                    voiceStatus.text = report.toString()
                    updateVu(-2f)
                    resumeVoiceIfOn()
                }
            })
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Prefs.voiceLang(this@MainActivity))
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            })
        } catch (e: Exception) {
            voiceStatus.text = "Test failed: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    private fun resumeVoiceIfOn() {
        try { testRec?.destroy() } catch (e: Exception) {}
        testRec = null
        if (Prefs.voiceOn(this) && hasMic()) VoiceService.start(this)
    }

    private fun updateVu(rmsdB: Float) {
        runOnUiThread {
            val pct = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            val color = when {
                pct < 0.45f -> LizmoUi.GREEN
                pct < 0.78f -> LizmoUi.AMBER
                else        -> LizmoUi.RED
            }
            val lp = FrameLayout.LayoutParams(
                (vuContainer.width * pct).toInt().coerceAtLeast(dp(4)),
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            lp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            vuBar.background = LizmoUi.roundedBg(color, 4, 0, 0, this)
            vuBar.layoutParams = lp
        }
    }

    private fun updatePermChips() {
        val n = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        val o = Settings.canDrawOverlays(this)
        val m = hasMic()

        fun setChip(chip: TextView, ok: Boolean) {
            chip.text = if (ok) "Active" else "Grant"
            chip.background = LizmoUi.roundedBg(
                if (ok) LizmoUi.GREEN_SOFT else LizmoUi.RED_SOFT,
                20,
                if (ok) Color.parseColor("#4434D399") else Color.parseColor("#44F87171"),
                1,
                this
            )
            chip.setTextColor(if (ok) LizmoUi.GREEN else LizmoUi.RED)
        }

        setChip(s1Chip, n)
        setChip(s2Chip, o)
        setChip(s3Chip, m)
    }

    private fun refreshSensButtons() {
        val cur = if (Prefs.voiceCalibrated(this) && Prefs.useCalibratedGate(this)) 0
        else when (Prefs.micSensitivity(this)) {
            MicSensitivity.LOW -> 1
            MicSensitivity.MEDIUM -> 2
            MicSensitivity.HIGH -> 3
        }
        sensButtons.forEachIndexed { idx, b ->
            val sel = idx == cur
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

    override fun onResume() {
        super.onResume()
        updatePermChips()
        refreshEnrollStatus()
        refreshSensButtons()
        refreshHeaderBadge()
        MediaListener.instance?.applyPrefs()
        syncing = true
        voiceSw.isChecked = Prefs.voiceOn(this)
        syncing = false
        voiceStatus.text = VoiceBus.lastLog
        VoiceBus.logListener = { msg -> runOnUiThread { voiceStatus.text = msg } }
        VoiceBus.rmsListener = { db -> updateVu(db) }
        if (Prefs.voiceOn(this) && !VoiceService.running && hasMic()) VoiceService.start(this)
    }

    override fun onPause() {
        VoiceBus.logListener = null
        VoiceBus.rmsListener = null
        super.onPause()
    }

    override fun onDestroy() {
        try { testRec?.destroy() } catch (e: Exception) {}
        super.onDestroy()
    }
}
