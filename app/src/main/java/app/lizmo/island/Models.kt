package app.lizmo.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color

data class Track(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val art: Bitmap?
)

data class Word(
    val t: Long,
    val d: Long,
    val text: String,
    val space: Boolean,
    val exact: Boolean = false
)

data class Line(
    val t: Long,
    val text: String,
    val en: String = "",
    val end: Long = t,
    val words: List<Word> = emptyList(),
    val enWords: List<Word> = emptyList(),
    val exactWords: Boolean = false
)

enum class IslandTheme(
    val bg1: Int,
    val bg2: Int,
    val fg: Int,
    val stroke: Int,
    val accentStroke: Boolean = false,
    val light: Boolean = false
) {
    DOOMSDAY(Color.parseColor("#F0070B09"), Color.parseColor("#F0141F1B"), Color.parseColor("#ECF3EF"), Color.parseColor("#44A4BAB0")),
    GLASS(Color.parseColor("#EB111318"), Color.parseColor("#EB171B24"), Color.parseColor("#F4F5F7"), Color.parseColor("#24FFFFFF")),
    NEON(Color.parseColor("#FF080810"), Color.parseColor("#FF080810"), Color.parseColor("#FFE8E0FF"), 0, accentStroke = true),
    MINIMAL(Color.BLACK, Color.BLACK, Color.WHITE, Color.parseColor("#18FFFFFF")),
    SUNSET(Color.parseColor("#FFE14D5C"), Color.parseColor("#FF5B1B88"), Color.WHITE, Color.parseColor("#1FFFFFFF")),
    MONO(Color.parseColor("#FFF6F7F9"), Color.parseColor("#FFE9ECF1"), Color.parseColor("#FF111318"), Color.parseColor("#1F000000"), light = true);

    fun next(): IslandTheme = values()[(ordinal + 1) % values().size]
}

/**
 * Voice sensitivity: controls the minimum RMS dB level the microphone must register
 * before a partial result triggers the wake-word scan. Low = whisper-sensitive,
 * High = only loud/clear speech triggers (useful in noisy environments).
 */
enum class MicSensitivity(val label: String, val rmsThresholdDb: Float) {
    LOW("Low (whisper friendly)", -2.5f),     // fires on quiet speech; may pick up background noise
    MEDIUM("Medium (recommended)", 0.2f),     // balanced: normal speaking distance
    HIGH("High (loud/noisy room)", 3.0f);     // only fires on clear, loud speech

    fun next(): MicSensitivity = values()[(ordinal + 1) % values().size]
}

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("island", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = sp(c).getBoolean("enabled", true)
    fun setEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("enabled", v).apply()

    fun theme(c: Context): IslandTheme =
        try { IslandTheme.valueOf(sp(c).getString("theme", "DOOMSDAY") ?: "DOOMSDAY") }
        catch (e: Exception) { IslandTheme.DOOMSDAY }

    fun setTheme(c: Context, t: IslandTheme) = sp(c).edit().putString("theme", t.name).apply()

    /** Comma-separated names; add the spellings your phone mishears (e.g. "hello lizmo, lizmo, lismo"). */
    const val DEFAULT_WAKE = "hello lizmo, hey lizmo, lizmo, lismo, lizma, limo"
    fun wake(c: Context): String = sp(c).getString("wake", DEFAULT_WAKE) ?: DEFAULT_WAKE
    fun setWake(c: Context, v: String) = sp(c).edit().putString("wake", v).apply()

    /** 3-phrase Google-Assistant-style voice calibration values (SpeechRecognizer RMS dB scale). */
    fun voiceCalibrated(c: Context): Boolean = sp(c).getBoolean("voice_calibrated", false)
    fun setVoiceCalibrated(c: Context, v: Boolean) = sp(c).edit().putBoolean("voice_calibrated", v).apply()

    fun calibratedNoiseDb(c: Context): Float = sp(c).getFloat("cal_noise_db", -2.0f)
    fun setCalibratedNoiseDb(c: Context, v: Float) = sp(c).edit().putFloat("cal_noise_db", v).apply()

    fun calibratedSpeechDb(c: Context): Float = sp(c).getFloat("cal_speech_db", 4.0f)
    fun setCalibratedSpeechDb(c: Context, v: Float) = sp(c).edit().putFloat("cal_speech_db", v).apply()

    fun calibratedThresholdDb(c: Context): Float = sp(c).getFloat("cal_thresh_db", 0.2f)
    fun setCalibratedThresholdDb(c: Context, v: Float) = sp(c).edit().putFloat("cal_thresh_db", v).apply()

    fun useCalibratedGate(c: Context): Boolean = sp(c).getBoolean("use_cal_gate", true)
    fun setUseCalibratedGate(c: Context, v: Boolean) = sp(c).edit().putBoolean("use_cal_gate", v).apply()

    fun effectiveRmsThresholdDb(c: Context): Float =
        if (voiceCalibrated(c) && useCalibratedGate(c)) calibratedThresholdDb(c)
        else micSensitivity(c).rmsThresholdDb

    fun voiceLang(c: Context): String = sp(c).getString("vlang", "en-IN") ?: "en-IN"
    fun setVoiceLang(c: Context, v: String) = sp(c).edit().putString("vlang", v).apply()

    /** "orig" or "en" */
    fun lyricMode(c: Context): String = sp(c).getString("lmode", "orig") ?: "orig"
    fun setLyricMode(c: Context, v: String) = sp(c).edit().putString("lmode", v).apply()

    /** Per-song override of the lyric language ("auto" = detect). */
    fun songLang(c: Context, key: String): String = sp(c).getString("sl:" + key.hashCode(), "auto") ?: "auto"
    fun setSongLang(c: Context, key: String, v: String) = sp(c).edit().putString("sl:" + key.hashCode(), v).apply()

    /** Defaults to true — always-on listening is enabled out of the box. */
    fun voiceOn(c: Context): Boolean = sp(c).getBoolean("voice", true)
    fun setVoiceOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("voice", v).apply()

    /** True the very first time Lizmo runs (used to auto-request mic permission). */
    fun isFirstLaunch(c: Context): Boolean = sp(c).getBoolean("first_launch", true)
    fun setFirstLaunchDone(c: Context) = sp(c).edit().putBoolean("first_launch", false).apply()

    /** Microphone sensitivity: LOW / MEDIUM / HIGH */
    fun micSensitivity(c: Context): MicSensitivity =
        try { MicSensitivity.valueOf(sp(c).getString("mic_sens", "MEDIUM") ?: "MEDIUM") }
        catch (e: Exception) { MicSensitivity.MEDIUM }

    fun setMicSensitivity(c: Context, v: MicSensitivity) = sp(c).edit().putString("mic_sens", v.name).apply()

    /** Picovoice AccessKey (free from console.picovoice.ai) */
    fun picoKey(c: Context): String = sp(c).getString("pico", "") ?: ""
    fun setPicoKey(c: Context, v: String) = sp(c).edit().putString("pico", v).apply()

    /** Built-in wake word used when no custom .ppn file is imported (e.g. "JARVIS", "PICOVOICE", "COMPUTER"). */
    fun builtin(c: Context): String = sp(c).getString("builtin", "JARVIS") ?: "JARVIS"
    fun setBuiltin(c: Context, v: String) = sp(c).edit().putString("builtin", v).apply()

    /** "Only respond to my voice" (speaker lock) and how strict it is: 0 relaxed (0.30), 1 balanced (0.45), 2 strict (0.60). */
    fun lock(c: Context): Boolean = sp(c).getBoolean("lock", false)
    fun setLock(c: Context, v: Boolean) = sp(c).edit().putBoolean("lock", v).apply()
    fun lockLevel(c: Context): Int = sp(c).getInt("lockLevel", 1)
    fun setLockLevel(c: Context, v: Int) = sp(c).edit().putInt("lockLevel", v).apply()

    /** "always" = mic ready for wake word at all times; "music" = mic only while music is playing. */
    fun micMode(c: Context): String = sp(c).getString("micMode", "always") ?: "always"
    fun setMicMode(c: Context, v: String) = sp(c).edit().putString("micMode", v).apply()
}
