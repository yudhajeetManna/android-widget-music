import { fetch } from "@tauri-apps/plugin-http";

export type ScriptClass =
  | ""
  | "devanagari"
  | "bengali"
  | "gurmukhi"
  | "japanese"
  | "korean"
  | "chinese"
  | "arabic";

export type Word = {
  t: number;
  d: number;
  text: string;
  space: boolean;
  exact?: boolean;
};

export type Line = {
  t: number;
  end: number;
  text: string;
  words: Word[];
  exactWords?: boolean;
  script: ScriptClass;
};

export type Result = { lines: Line[]; source: string };
type Found = { source: string; text: string; synced: boolean; format?: "lrc" | "yrc" };

/* Chain: LRCLIB (ELRC / synced) -> NetEase (YRC word-synced / LRC synced) -> LRCLIB plain text with estimated timing */

const noise =
  /[(\[【][^)\]】]*(official|video|audio|lyric|lyrics|mv|hd|4k|8k|remaster|remastered|live|visualizer|full\s*song|from|feat|ft\.|with)[^)\]】]*[)\]】]/gi;
const pipeTail = /\s+\|.*$/;
const dashTail = /\s+-\s+(remaster(ed)?|\d{4}|from\s|live|official|lyric|youtube|music).*$/i;
const topic = /\s*-\s*topic$/i;
const artistSplit = /\s*(,|&|;|\sfeat\.?\s|\sft\.?\s|\sx\s)\s*/i;

export const cleanTitle = (s: string) =>
  s.replace(noise, "").replace(pipeTail, "").replace(dashTail, "").replace(topic, "").trim();
export const firstArtist = (s: string) =>
  s.replace(topic, "").split(artistSplit)[0].trim();

const enc = encodeURIComponent;

function detectScript(text: string): ScriptClass {
  if (/[\u0900-\u097F]/.test(text)) return "devanagari";
  if (/[\u0980-\u09FF]/.test(text)) return "bengali";
  if (/[\u0A00-\u0A7F]/.test(text)) return "gurmukhi";
  if (/[\u3040-\u30FF\u31F0-\u31FF]/.test(text)) return "japanese";
  if (/[\uAC00-\uD7AF\u1100-\u11FF\u3130-\u318F]/.test(text)) return "korean";
  if (/[\u4E00-\u9FFF]/.test(text)) return "chinese";
  if (/[\u0600-\u06FF\u0750-\u077F]/.test(text)) return "arabic";
  return "";
}

const CJK_RE = /[\u3040-\u30FF\u31F0-\u31FF\u4E00-\u9FFF]/;
const CJK_SPLIT_RE =
  /[\u3040-\u30FF\u31F0-\u31FF\u4E00-\u9FFF][、。！？…」』）】.,!?]*|[^\u3040-\u30FF\u31F0-\u31FF\u4E00-\u9FFF]+/g;

function tokenizeCore(trimmed: string, trailingSpace: boolean): { text: string; space: boolean }[] {
  const chunks = trimmed.split(/\s+/).filter(Boolean);
  const tokens: { text: string; space: boolean }[] = [];
  chunks.forEach((chunk, ci) => {
    const endSpace = ci < chunks.length - 1 ? true : trailingSpace;
    if (CJK_RE.test(chunk)) {
      const parts = chunk.match(CJK_SPLIT_RE) ?? [chunk];
      parts.forEach((p, pi) => {
        tokens.push({ text: p, space: pi === parts.length - 1 ? endSpace : false });
      });
    } else {
      tokens.push({ text: chunk, space: endSpace });
    }
  });
  return tokens;
}

function syllableCount(word: string): number {
  const cjk = word.match(/[\u3040-\u30FF\u31F0-\u31FF\u4E00-\u9FFF\uAC00-\uD7AF\u0900-\u0DFF]/g);
  if (cjk) return cjk.length * 1.15;
  const vowels = word.match(/[aeiouyà-öø-ÿ]+/gi);
  if (vowels) return vowels.length;
  return Math.max(1, word.replace(/[^\p{L}\p{N}]/gu, "").length * 0.45);
}

function tokenWeight(text: string): number {
  const syllables = syllableCount(text);
  const pause = /[,;:]$/.test(text) ? 0.55 : /[.!?…]$/.test(text) ? 0.95 : 0;
  return 0.65 + syllables * 1.0 + pause;
}

function distributeTokens(
  tokens: { text: string; space: boolean }[],
  startMs: number,
  durMs: number,
  exact: boolean,
  fillRatio = 1
): Word[] {
  if (!tokens.length) return [];
  const totalWeight = tokens.reduce((acc, tok) => acc + tokenWeight(tok.text), 0) || 1;
  const span = Math.max(70 * tokens.length, durMs * fillRatio);
  let cursor = startMs;
  return tokens.map((tok) => {
    const d = Math.max(55, (span * tokenWeight(tok.text)) / totalWeight);
    const w: Word = { t: cursor, d, text: tok.text, space: tok.space, exact };
    cursor += d;
    return w;
  });
}

function computeLineEnd(t: number, nextT: number | undefined, textLen: number, durMs: number): number {
  const estDur = Math.max(1150, Math.min(5400, textLen * 78 + 600));
  if (nextT !== undefined && nextT > t) {
    const rawGap = nextT - t;
    if (rawGap <= 7000) {
      return Math.max(t + 250, Math.min(nextT - 55, t + Math.min(estDur * 1.25, rawGap * 0.88)));
    }
    return Math.min(nextT - 120, t + estDur);
  }
  if (durMs > t + 300) {
    return Math.min(durMs, t + Math.max(estDur, 2200));
  }
  return t + estDur;
}

function appendSegmentWords(
  out: Word[],
  rawSeg: string,
  segStart: number,
  segDur: number,
  exact: boolean
) {
  const leadingSpace = /^\s/.test(rawSeg);
  const trailingSpace = /\s$/.test(rawSeg);
  const trimmed = rawSeg.trim();
  if (leadingSpace && out.length > 0) {
    out[out.length - 1].space = true;
  }
  if (!trimmed) return;
  const tokens = tokenizeCore(trimmed, trailingSpace);
  out.push(...distributeTokens(tokens, segStart, segDur, exact, 1));
}

function wordsToText(words: Word[]): string {
  return words.map((w) => (w.space ? `${w.text} ` : w.text)).join("").trim();
}

function parseEnhancedLrcLine(
  rawBody: string,
  lineStart: number,
  lineEnd: number,
  offsetMs = 0
): { text: string; words: Word[]; exact: boolean } {
  const tagRe = /<(\d+):(\d+(?:\.\d+)?)>/g;
  const tags: { index: number; len: number; t: number }[] = [];
  let m: RegExpExecArray | null;
  while ((m = tagRe.exec(rawBody)) !== null) {
    tags.push({
      index: m.index,
      len: m[0].length,
      t: Math.max(0, (+m[1] * 60 + +m[2]) * 1000 - offsetMs),
    });
  }
  if (!tags.length) {
    const clean = rawBody.trim();
    const tokens = tokenizeCore(clean, false);
    const words = distributeTokens(tokens, lineStart, Math.max(250, lineEnd - lineStart), false, 0.95);
    return { text: clean, words, exact: false };
  }

  const segs: { t: number; raw: string }[] = [];
  if (tags[0].index > 0) {
    segs.push({ t: lineStart, raw: rawBody.slice(0, tags[0].index) });
  }
  for (let i = 0; i < tags.length; i++) {
    const startIdx = tags[i].index + tags[i].len;
    const endIdx = i + 1 < tags.length ? tags[i + 1].index : rawBody.length;
    segs.push({ t: tags[i].t, raw: rawBody.slice(startIdx, endIdx) });
  }

  const words: Word[] = [];
  for (let i = 0; i < segs.length; i++) {
    const seg = segs[i];
    if (!seg.raw.trim()) {
      if (/^\s/.test(seg.raw) && words.length > 0) words[words.length - 1].space = true;
      continue;
    }
    const nextT = i + 1 < segs.length ? segs[i + 1].t : lineEnd;
    const segDur = Math.max(80, nextT > seg.t ? nextT - seg.t : 320);
    appendSegmentWords(words, seg.raw, seg.t, segDur, true);
  }
  if (words.length > 0) words[words.length - 1].space = false;
  return {
    text: wordsToText(words),
    words,
    exact: words.length > 0,
  };
}

const INTRO_CREDIT_RE =
  /^(?:composer|lyricist|arranger|writer|producer|vocals|mixed\s*by|mastered\s*by|作词|作曲|编曲|制作人|演唱|词|曲)\s*[:：]/i;

function finalizeRawRows(
  rows: { t: number; rawBody: string }[],
  durMs: number,
  offsetMs = 0
): Line[] {
  const sorted = [...rows].sort((a, b) => a.t - b.t);
  const compact: { t: number; rawBody: string }[] = [];
  for (const r of sorted) {
    const plainCheck = r.rawBody.replace(/<\d+:\d+(?:\.\d+)?>/g, "").trim();
    if (r.t < 10_000 && plainCheck && INTRO_CREDIT_RE.test(plainCheck)) {
      continue;
    }
    const isEmpty = !plainCheck;
    if (isEmpty && (!compact.length || !compact[compact.length - 1].rawBody.trim())) {
      continue;
    }
    compact.push(isEmpty ? { t: r.t, rawBody: "" } : r);
  }

  return compact.map((r, i) => {
    const nextT = compact[i + 1]?.t;
    const plainPreview = r.rawBody.replace(/<\d+:\d+(?:\.\d+)?>/g, "").trim();
    const end = plainPreview
      ? computeLineEnd(r.t, nextT, plainPreview.length, durMs)
      : nextT ?? r.t + 3000;
    if (!plainPreview) {
      return { t: r.t, end, text: "", words: [], exactWords: false, script: "" };
    }
    const parsed = parseEnhancedLrcLine(r.rawBody, r.t, end, offsetMs);
    const finalEnd = parsed.words.length
      ? Math.max(end, parsed.words[parsed.words.length - 1].t + parsed.words[parsed.words.length - 1].d)
      : end;
    return {
      t: r.t,
      end: finalEnd,
      text: parsed.text,
      words: parsed.words,
      exactWords: parsed.exact,
      script: detectScript(parsed.text),
    };
  });
}

async function getJson(url: string): Promise<any | null> {
  try {
    const r = await fetch(url);
    return r.ok ? await r.json() : null;
  } catch {
    return null;
  }
}

export function parseLrc(lrc: string, durMs = 0): Line[] {
  let offsetMs = 0;
  for (const row of lrc.split("\n")) {
    const om = row.trim().match(/^\[offset\s*:\s*([+-]?\d+)\s*\]$/i);
    if (om) {
      offsetMs = Number(om[1]) || 0;
      break;
    }
  }
  const rows: { t: number; rawBody: string }[] = [];
  for (const row of lrc.split("\n")) {
    const m = row.trim().match(/^((?:\[\d+:\d+(?:\.\d+)?\])+)(.*)$/);
    if (!m) continue;
    const tagRe = /\[(\d+):(\d+(?:\.\d+)?)\]/g;
    let tm: RegExpExecArray | null;
    while ((tm = tagRe.exec(m[1])) !== null) {
      rows.push({
        t: Math.max(0, (+tm[1] * 60 + +tm[2]) * 1000 - offsetMs),
        rawBody: m[2],
      });
    }
  }
  return finalizeRawRows(rows, durMs, offsetMs);
}

export function parseYrc(yrc: string, durMs = 0): Line[] {
  const parsed: Line[] = [];
  for (const rawRow of yrc.split("\n")) {
    const row = rawRow.trim();
    if (!row || row.startsWith("{")) continue;
    const m = row.match(/^\[(\d+),(\d+)\](.*)$/);
    if (!m) continue;
    const lineStart = +m[1];
    const lineDur = +m[2];
    const body = m[3];
    const words: Word[] = [];
    const wordRe = /\((\d+),(\d+),\d+\)([^(]*)/g;
    let wm: RegExpExecArray | null;
    while ((wm = wordRe.exec(body)) !== null) {
      appendSegmentWords(words, wm[3], +wm[1], Math.max(60, +wm[2]), true);
    }
    if (words.length > 0) words[words.length - 1].space = false;
    const text = wordsToText(words);
    if (!text) continue;
    const end =
      lineDur > 0
        ? lineStart + lineDur
        : words.length
          ? words[words.length - 1].t + words[words.length - 1].d
          : computeLineEnd(lineStart, undefined, text.length, durMs);
    parsed.push({
      t: lineStart,
      end,
      text,
      words,
      exactWords: words.length > 0,
      script: detectScript(text),
    });
  }
  return parsed.sort((a, b) => a.t - b.t);
}

/** Plain lyrics have no timestamps: spread the lines evenly across the song. */
function estimate(plain: string, durMs: number): Line[] {
  const rows = plain
    .split("\n")
    .map((r) => r.trim())
    .filter((r) => r && !r.startsWith("["));
  if (!rows.length) return [];
  const total = durMs > 0 ? durMs : 200_000;
  const start = total * 0.06;
  const span = total * 0.88;
  return finalizeRawRows(
    rows.map((rawBody, i) => ({ t: start + (span * i) / rows.length, rawBody })),
    durMs
  );
}

function toResult(f: Found, durMs: number): Result {
  if (f.format === "yrc") {
    const lines = parseYrc(f.text, durMs);
    if (lines.length) return { lines, source: f.source };
  }
  if (f.synced) {
    const lines = parseLrc(f.text, durMs);
    const hasExact = lines.some((l) => l.exactWords);
    return {
      lines,
      source: hasExact && !f.source.includes("word") ? `${f.source} · word` : f.source,
    };
  }
  return { lines: estimate(f.text, durMs), source: f.source + " est." };
}

const toFound = (o: any): Found | null => {
  if (!o) return null;
  if (o.syncedLyrics) return { source: "LRCLIB", text: o.syncedLyrics, synced: true };
  if (o.plainLyrics) return { source: "LRCLIB", text: o.plainLyrics, synced: false };
  return null;
};

const dist = (o: any, durSec: number) =>
  durSec > 0 && o.duration > 0 ? Math.abs(o.duration - durSec) : 5;

function pickBest(arr: any, durSec: number): Found | null {
  if (!Array.isArray(arr)) return null;
  let best: any = null;
  let bestScore = Infinity;
  for (const o of arr) {
    if (!o.syncedLyrics) continue;
    const s = dist(o, durSec);
    if (s <= 12 && s < bestScore) { best = o; bestScore = s; }
  }
  if (best) return { source: "LRCLIB", text: best.syncedLyrics, synced: true };
  for (const o of arr) {
    if (o.plainLyrics && dist(o, durSec) <= 15)
      return { source: "LRCLIB", text: o.plainLyrics, synced: false };
  }
  return null;
}

async function lrclib(title: string, artist: string, album: string, durMs: number) {
  const dur = Math.round(durMs / 1000);
  const base = `track_name=${enc(title)}&artist_name=${enc(artist)}`;
  const exact =
    base + (album ? `&album_name=${enc(album)}` : "") + (dur > 0 ? `&duration=${dur}` : "");
  const durationFits = (o: any) =>
    !(dur > 0 && o?.duration > 0) || Math.abs(o.duration - dur) <= 12;

  let mismatchedFallback: Found | null = null;
  let plain: Found | null = null;

  const exactRes = await getJson(`https://lrclib.net/api/get?${exact}`);
  const exactFound = toFound(exactRes);
  if (exactFound) {
    if (exactFound.synced && durationFits(exactRes)) return exactFound;
    if (exactFound.synced) mismatchedFallback ??= exactFound;
    else plain ??= exactFound;
  }

  const baseRes = await getJson(`https://lrclib.net/api/get?${base}`);
  const baseFound = toFound(baseRes);
  if (baseFound) {
    if (baseFound.synced && durationFits(baseRes)) return baseFound;
    if (baseFound.synced) mismatchedFallback ??= baseFound;
    else if (durationFits(baseRes)) plain ??= baseFound;
  }

  const searches = [
    () => getJson(`https://lrclib.net/api/search?${base}`),
    () => getJson(`https://lrclib.net/api/search?q=${enc(title)}`),
    () => getJson(`https://lrclib.net/api/search?q=${enc(artist + " " + title)}`),
  ];
  for (const run of searches) {
    const f = pickBest(await run(), dur);
    if (!f) continue;
    if (f.synced) return f;
    plain ??= f;
  }
  return mismatchedFallback ?? plain;
}

async function netease(title: string, artist: string, durMs: number, maxDiffMs = 12000): Promise<Found | null> {
  const s = await getJson(
    `https://music.163.com/api/search/get/web?csrf_token=&type=1&offset=0&limit=6&s=${enc(artist + " " + title)}`
  );
  const songs = s?.result?.songs;
  if (!Array.isArray(songs)) return null;
  let id = -1;
  let best = Infinity;
  songs.forEach((o: any, i: number) => {
    const d = o.duration ?? o.dt ?? 0;
    const score = durMs > 0 && d > 0 ? Math.abs(d - durMs) : 5000 + i;
    if (score < best) { best = score; id = o.id; }
  });
  if (id < 0 || best > maxDiffMs) return null;
  const l = await getJson(`https://music.163.com/api/song/lyric?id=${id}&lv=1&kv=1&tv=-1&yv=1`);
  const yrc = l?.yrc?.lyric;
  if (typeof yrc === "string" && parseYrc(yrc, durMs).length > 0) {
    return { source: "NetEase · word", text: yrc, synced: true, format: "yrc" };
  }
  const txt = l?.lrc?.lyric;
  return txt ? { source: "NetEase", text: txt, synced: true, format: "lrc" } : null;
}

function hasEnhancedWordTags(lrcText: string): boolean {
  return /<\d+:\d+(?:\.\d+)?>/.test(lrcText);
}

export async function getLyrics(
  rawTitle: string, rawArtist: string, album: string, durMs: number, force = false
): Promise<Result> {
  let title = cleanTitle(rawTitle);
  let artist = firstArtist(rawArtist);
  let splitCandidate: { title: string; artist: string } | null = null;
  if (title.includes(" - ")) {
    const left = title.split(" - ")[0].trim();
    const right = title.split(" - ").slice(1).join(" - ").trim();
    if (!artist) {
      artist = left;
      title = right;
    } else if (left && right) {
      splitCandidate = { artist: firstArtist(left), title: cleanTitle(right) };
    }
  }
  const durBucket = durMs > 0 ? Math.round(durMs / 15000) : 0;
  const key = `lyr4:${artist}|${title}|${durBucket}`;
  if (force) localStorage.removeItem(key);
  const cached = localStorage.getItem(key);
  if (cached) {
    try { return toResult(JSON.parse(cached), durMs); } catch { /* refetch */ }
  }
  let found: Found | null = null;
  try {
    let lrc = await lrclib(title, artist, album, durMs);
    if ((!lrc || !lrc.synced) && splitCandidate) {
      const alt = await lrclib(splitCandidate.title, splitCandidate.artist, "", durMs);
      if (alt && (alt.synced || !lrc)) {
        lrc = alt;
        title = splitCandidate.title;
        artist = splitCandidate.artist;
      }
    }
    if (lrc && lrc.synced && hasEnhancedWordTags(lrc.text)) {
      found = lrc;
    } else if (lrc && lrc.synced) {
      // Check NetEase for exact word-by-word YRC within tight duration match (±6s)
      const neYrc = await netease(title, artist, durMs, 6000);
      found = neYrc?.format === "yrc" ? neYrc : lrc;
    } else {
      found = (await netease(title, artist, durMs)) ?? lrc;
    }
  } catch { /* offline */ }
  if (!found) return { lines: [], source: "none" };
  localStorage.setItem(key, JSON.stringify(found));
  return toResult(found, durMs);
}
