package app.lizmo.island

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Outline
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

/** Search any song (typed or spoken), scroll results, tap to play or hold to preview. */
class SearchActivity : Activity() {
    companion object {
        const val EXTRA_VOICE = "voice"
        private const val REQ_VOICE = 42
    }

    private val h = Handler(Looper.getMainLooper())
    private val songs = ArrayList<Song>()
    private lateinit var input: EditText
    private lateinit var clearBtn: ImageView
    private lateinit var status: TextView
    private lateinit var adapter: ResultAdapter
    private var searchId = 0
    private var silent = false
    private var preview: MediaPlayer? = null
    private val debounce = Runnable { runSearch(input.text.toString(), false) }

    private fun dp(v: Int): Int = LizmoUi.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LizmoUi.applySystemBars(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LizmoUi.BG)
            setPadding(dp(16), dp(20), dp(16), dp(8))
        }

        // Pro search bar container
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
            background = LizmoUi.roundedBg(LizmoUi.SURFACE, 14, LizmoUi.STROKE, 1, this@SearchActivity)
        }

        val backBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(LizmoUi.TEXT_SECONDARY)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = LizmoUi.rippleSurface(this@SearchActivity, 0, 10)
            setOnClickListener { finish() }
        }
        bar.addView(backBtn, LinearLayout.LayoutParams(dp(40), dp(40)))

        clearBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(LizmoUi.TEXT_TERTIARY)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            visibility = View.GONE
            setOnClickListener {
                input.setText("")
                songs.clear()
                adapter.notifyDataSetChanged()
                status.text = "Type a song or artist, or tap the mic to speak"
            }
        }

        input = EditText(this).apply {
            hint = "Search songs, artists, albums"
            setHintTextColor(LizmoUi.TEXT_TERTIARY)
            setTextColor(LizmoUi.TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = null
            isSingleLine = true
            setPadding(dp(6), dp(8), dp(6), dp(8))
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, id, _ ->
                if (id == EditorInfo.IME_ACTION_SEARCH) {
                    h.removeCallbacks(debounce)
                    runSearch(text.toString(), false)
                    true
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    clearBtn.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    if (silent) return
                    h.removeCallbacks(debounce)
                    h.postDelayed(debounce, 420)
                }
            })
        }
        bar.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(clearBtn, LinearLayout.LayoutParams(dp(38), dp(38)))

        val micBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_mic)
            setColorFilter(LizmoUi.ACCENT)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = LizmoUi.rippleSurface(this@SearchActivity, LizmoUi.ACCENT_SOFT, 10)
            setOnClickListener { startVoice() }
        }
        bar.addView(micBtn, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(4) })

        root.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        status = LizmoUi.tv(this, "Type a song or artist, or tap the mic to speak", 12f, LizmoUi.TEXT_SECONDARY).apply {
            setPadding(dp(4), dp(12), dp(4), dp(8))
        }
        root.addView(status)

        adapter = ResultAdapter(this, songs)
        val list = ListView(this).apply {
            divider = null
            dividerHeight = 0
            this.adapter = this@SearchActivity.adapter
            setOnItemClickListener { _, _, p, _ -> play(songs[p]) }
            setOnItemLongClickListener { _, _, p, _ -> preview(songs[p]); true }
        }
        root.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        if (intent.getBooleanExtra(EXTRA_VOICE, false)) h.postDelayed({ startVoice() }, 250)
    }

    // ---------- search ----------
    private fun runSearch(q: String, auto: Boolean) {
        val query = q.trim()
        if (query.length < 2) return
        val id = ++searchId
        status.text = "Searching\u2026"
        Catalog.search(query) { res ->
            if (id != searchId) return@search
            if (res == null) {
                status.text = "Couldn't reach catalog — check internet connection."
                return@search
            }
            songs.clear()
            songs.addAll(res)
            adapter.notifyDataSetChanged()
            status.text = if (res.isEmpty()) "No matching tracks" else "${res.size} results  •  Tap to play  •  Hold for preview"
            if (auto && res.isNotEmpty()) play(res[0])
        }
    }

    // ---------- voice ----------
    private fun startVoice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Prefs.voiceLang(this@SearchActivity))
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Say a song or command")
        }
        try {
            startActivityForResult(i, REQ_VOICE)
        } catch (e: Exception) {
            status.text = "Voice search unavailable on this device."
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VOICE || resultCode != RESULT_OK) return
        val said = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        if (VoiceCommands.isControl(said)) {
            Toast.makeText(this, VoiceCommands.run(this, said), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val q = Catalog.cleanVoice(said)
        h.removeCallbacks(debounce)
        silent = true
        input.setText(q)
        input.setSelection(q.length)
        silent = false
        status.text = "Heard \"$said\""
        runSearch(q, true)
    }

    // ---------- play ----------
    private fun play(s: Song) {
        stopPreview()
        val q = (s.title + " " + s.artist).trim()
        if (Playback.play(this, s)) {
            Toast.makeText(this, "Playing $q", Toast.LENGTH_SHORT).show()
            finish()
        } else {
            status.text = "No player available — long-press a result for a 30s preview."
        }
    }

    // ---------- 30s preview ----------
    private fun preview(s: Song) {
        if (s.preview.isBlank()) return
        stopPreview()
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            mp.setDataSource(s.preview)
            mp.setOnPreparedListener { it.start() }
            mp.setOnCompletionListener { stopPreview() }
            mp.prepareAsync()
            preview = mp
            status.text = "Previewing ${s.title}"
        } catch (e: Exception) {
            preview = null
        }
    }

    private fun stopPreview() {
        try { preview?.release() } catch (e: Exception) {}
        preview = null
    }

    override fun onDestroy() {
        stopPreview()
        h.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}

class ResultAdapter(private val ctx: Context, private val items: List<Song>) : BaseAdapter() {
    private class Holder(val art: ImageView, val title: TextView, val sub: TextView)

    private fun dp(v: Int): Int = LizmoUi.dp(ctx, v)

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): Any = items[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val holder: Holder
        val v: View
        if (convertView == null) {
            val art = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(LizmoUi.SURFACE_ELEVATED)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, out: Outline) {
                        out.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
                    }
                }
            }
            val title = LizmoUi.tv(ctx, "", 14f, LizmoUi.TEXT_PRIMARY, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val sub = LizmoUi.tv(ctx, "", 12f, LizmoUi.TEXT_SECONDARY).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            }
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(sub)
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(9), dp(4), dp(9))
                addView(art, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                })
            }
            holder = Holder(art, title, sub)
            row.tag = holder
            v = row
        } else {
            v = convertView
            holder = convertView.tag as Holder
        }
        val s = items[position]
        holder.title.text = s.title
        holder.sub.text = if (s.album.isNotBlank()) s.artist + " \u00B7 " + s.album else s.artist
        ImageLoader.load(s.art, holder.art)
        return v
    }
}
