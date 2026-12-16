package app.lizmo.island

import kotlin.math.max
import kotlin.math.min

/**
 * Parses LRC, Enhanced LRC (<mm:ss.xx>), and NetEase YRC ([start,dur](wStart,wDur,0)word) lyrics,
 * and synthesizes weighted word-by-word timings for line-synced / plain / translated lyrics.
 */
object LrcParser {
    private val stamp = Regex("""\[(\d+):(\d+(?:\.\d+)?)]""")
    private val stampPrefix = Regex("""^(?:\[\d+:\d+(?:\.\d+)?])+""")
    private val wordTag = Regex("""<(\d+):(\d+(?:\.\d+)?)>""")
    private val yrcLine = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val yrcWord = Regex("""\((\d+),(\d+),\d+\)([^(]*)""")
    private val credit = Regex(
        """^(\u4F5C\u8BCD|\u4F5C\u66F2|\u7F16\u66F2|\u5236\u4F5C\u4EBA|lyrics?|music|composer|arranger|producer|written)\s*(by)?\s*[:\uFF1A].*""",
        RegexOption.IGNORE_CASE
    )
    private val cjkCharRe = Regex("""[\u3040-\u30FF\u31F0-\u31FF\u4E00-\u9FFF]""")
    private val cjkSplitRe = Regex(
        """[\u3040-\u30FF\u31F0-\u31FF\u4E00-\u9FFF][\u3001\u3002\uFF01\uFF1F\u2026\u300D\u300F\u3011.,!?]*|[^\u3040-\u30FF\u31F0-\u31FF\u4E00-\u9FFF]+"""
    )

    private data class Tok(val text: String, var space: Boolean)
    data class RawRow(val t: Long, val rawBody: String)

    private fun tokenizeCore(trimmed: String, trailingSpace: Boolean): List<Tok> {
        if (trimmed.isEmpty()) return emptyList()
        val chunks = trimmed.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val out = ArrayList<Tok>(chunks.size)
        for (ci in chunks.indices) {
            val chunk = chunks[ci]
            val endSpace = if (ci < chunks.size - 1) true else trailingSpace
            if (cjkCharRe.containsMatchIn(chunk)) {
                val parts = cjkSplitRe.findAll(chunk).map { it.value }.toList()
                if (parts.isEmpty()) {
                    out.add(Tok(chunk, endSpace))
                } else {
                    for (pi in parts.indices) {
                        out.add(Tok(parts[pi], if (pi == parts.size - 1) endSpace else false))
                    }
                }
            } else {
                out.add(Tok(chunk, endSpace))
            }
        }
        return out
    }

    private fun tokenWeight(text: String): Double {
        val cleanLen = text.count { it.isLetterOrDigit() }.coerceAtLeast(1)
        val last = text.lastOrNull()
        val pause = when (last) {
            ',', ';', ':' -> 0.7
            '.', '!', '?', '\u2026' -> 1.2
            else -> 0.0
        }
        return 1.3 + cleanLen * 0.8 + pause
    }

    private fun distributeTokens(
        tokens: List<Tok>,
        startMs: Long,
        durMs: Long,
        exact: Boolean,
        fillRatio: Double = 1.0
    ): List<Word> {
        if (tokens.isEmpty()) return emptyList()
        val totalWeight = tokens.sumOf { tokenWeight(it.text) }.coerceAtLeast(1.0)
        val span = max(80.0 * tokens.size, durMs * fillRatio)
        var cursor = startMs.toDouble()
        return tokens.map { tok ->
            val d = max(60.0, span * tokenWeight(tok.text) / totalWeight)
            val w = Word(cursor.toLong(), d.toLong(), tok.text, tok.space, exact)
            cursor += d
            w
        }
    }

    fun buildEstimatedWords(text: String, startMs: Long, endMs: Long): List<Word> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val tokens = tokenizeCore(trimmed, false)
        return distributeTokens(tokens, startMs, max(250L, endMs - startMs), exact = false, fillRatio = 0.95)
    }

    fun computeLineEnd(t: Long, nextT: Long?, textLen: Int, durMs: Long): Long {
        val estDur = (textLen * 95L + 750L).coerceIn(1500L, 6500L)
        if (nextT != null && nextT > t) {
            val rawGap = nextT - t
            return if (rawGap <= 7000L) {
                max(t + 250L, min(nextT - 40L, t + max(estDur, (rawGap * 0.92).toLong())))
            } else {
                min(nextT - 100L, t + estDur)
            }
        }
        if (durMs > t + 300L) {
            return min(durMs, t + max(estDur, 2500L))
        }
        return t + estDur
    }

    private fun appendSegmentWords(
        out: MutableList<Word>,
        rawSeg: String,
        segStart: Long,
        segDur: Long,
        exact: Boolean
    ) {
        val leadingSpace = rawSeg.firstOrNull()?.isWhitespace() == true
        val trailingSpace = rawSeg.lastOrNull()?.isWhitespace() == true
        val trimmed = rawSeg.trim()
        if (leadingSpace && out.isNotEmpty()) {
            val prev = out.last()
            out[out.lastIndex] = prev.copy(space = true)
        }
        if (trimmed.isEmpty()) return
        val tokens = tokenizeCore(trimmed, trailingSpace)
        out.addAll(distributeTokens(tokens, segStart, segDur, exact, 1.0))
    }

    private fun wordsToText(words: List<Word>): String =
        buildString {
            for (w in words) {
                append(w.text)
                if (w.space) append(' ')
            }
        }.trim()

    private fun parseEnhancedLine(rawBody: String, lineStart: Long, lineEnd: Long): Triple<String, List<Word>, Boolean> {
        val matches = wordTag.findAll(rawBody).toList()
        if (matches.isEmpty()) {
            val clean = rawBody.trim()
            val words = buildEstimatedWords(clean, lineStart, lineEnd)
            return Triple(clean, words, false)
        }

        val segs = ArrayList<Pair<Long, String>>(matches.size + 1)
        val firstRange = matches[0].range
        if (firstRange.first > 0) {
            segs.add(lineStart to rawBody.substring(0, firstRange.first))
        }
        for (i in matches.indices) {
            val m = matches[i]
            val t = ((m.groupValues[1].toLong() * 60.0 + m.groupValues[2].toDouble()) * 1000.0).toLong()
            val startIdx = m.range.last + 1
            val endIdx = if (i + 1 < matches.size) matches[i + 1].range.first else rawBody.length
            segs.add(t to rawBody.substring(startIdx, endIdx))
        }

        val words = ArrayList<Word>()
        for (i in segs.indices) {
            val (segT, raw) = segs[i]
            if (raw.isBlank()) {
                if (raw.firstOrNull()?.isWhitespace() == true && words.isNotEmpty()) {
                    words[words.lastIndex] = words.last().copy(space = true)
                }
                continue
            }
            val nextT = if (i + 1 < segs.size) segs[i + 1].first else lineEnd
            val segDur = max(80L, if (nextT > segT) nextT - segT else 320L)
            appendSegmentWords(words, raw, segT, segDur, exact = true)
        }
        if (words.isNotEmpty()) {
            words[words.lastIndex] = words.last().copy(space = false)
        }
        return Triple(wordsToText(words), words, words.isNotEmpty())
    }

    fun finalizeRawRows(rows: List<RawRow>, durMs: Long): List<Line> {
        val sorted = rows.sortedBy { it.t }
        val compact = ArrayList<RawRow>(sorted.size)
        for (r in sorted) {
            val cleanPreview = r.rawBody.replace(wordTag, "").trim()
            if (cleanPreview.isEmpty()) {
                if (compact.isEmpty() || compact.last().rawBody.isEmpty()) continue
                compact.add(RawRow(r.t, ""))
            } else {
                compact.add(r)
            }
        }

        return compact.mapIndexed { i, r ->
            val nextT = compact.getOrNull(i + 1)?.t
            val preview = r.rawBody.replace(wordTag, "").trim()
            if (preview.isEmpty()) {
                val end = nextT ?: (r.t + 3000L)
                Line(t = r.t, text = "", end = end)
            } else {
                val estEnd = computeLineEnd(r.t, nextT, preview.length, durMs)
                val (cleanText, words, exact) = parseEnhancedLine(r.rawBody, r.t, estEnd)
                val finalEnd = if (words.isNotEmpty()) {
                    max(estEnd, words.last().t + words.last().d)
                } else estEnd
                Line(
                    t = r.t,
                    text = cleanText,
                    end = finalEnd,
                    words = words,
                    exactWords = exact
                )
            }
        }
    }

    fun parse(lrc: String, durMs: Long = 0L): List<Line> {
        val rows = ArrayList<RawRow>()
        for (row in lrc.lineSequence()) {
            val r = row.trim()
            if (!r.startsWith("[")) continue
            val pre = stampPrefix.find(r) ?: continue
            val rawBody = r.substring(pre.value.length)
            val plain = rawBody.replace(wordTag, "").trim()
            if (credit.matches(plain)) continue
            for (m in stamp.findAll(pre.value)) {
                val secs = m.groupValues[1].toLong() * 60 + m.groupValues[2].toDouble()
                rows.add(RawRow((secs * 1000).toLong(), rawBody))
            }
        }
        return finalizeRawRows(rows, durMs)
    }

    fun parseYrc(yrc: String, durMs: Long = 0L): List<Line> {
        val out = ArrayList<Line>()
        for (rawRow in yrc.lineSequence()) {
            val r = rawRow.trim()
            if (r.isEmpty() || r.startsWith("{")) continue
            val m = yrcLine.matchEntire(r) ?: continue
            val lineStart = m.groupValues[1].toLong()
            val lineDur = m.groupValues[2].toLong()
            val body = m.groupValues[3]
            val words = ArrayList<Word>()
            for (wm in yrcWord.findAll(body)) {
                val wt = wm.groupValues[1].toLong()
                val wd = max(60L, wm.groupValues[2].toLong())
                appendSegmentWords(words, wm.groupValues[3], wt, wd, exact = true)
            }
            if (words.isNotEmpty()) {
                words[words.lastIndex] = words.last().copy(space = false)
            }
            val text = wordsToText(words)
            if (text.isEmpty() || credit.matches(text)) continue
            val end = when {
                lineDur > 0L -> lineStart + lineDur
                words.isNotEmpty() -> words.last().t + words.last().d
                else -> computeLineEnd(lineStart, null, text.length, durMs)
            }
            out.add(Line(t = lineStart, text = text, end = end, words = words, exactWords = words.isNotEmpty()))
        }
        return out.sortedBy { it.t }
    }
}
