/**
 * Pure wake-word matching, 3-phrase voice calibration helpers, and extended voice command parser.
 * Mirrors Lizmo Android VoiceCommands so Windows & Android share identical hands-free behavior.
 */

export const DEFAULT_WAKE_ALIASES =
  "hello lizmo,hey lizmo,hi lizmo,ok lizmo,okay lizmo,lizmo";

export const ACTIVE_WINDOW_MS = 6500;

export type VoiceAction =
  | {
      type: "media";
      action:
        | "play"
        | "pause"
        | "toggle"
        | "next"
        | "prev"
        | "stop"
        | "restart"
        | "seek_rel"
        | "seek_abs"
        | "shuffle_on"
        | "shuffle_off"
        | "shuffle_toggle"
        | "repeat_one"
        | "repeat_all"
        | "repeat_off"
        | "vol_up"
        | "vol_down"
        | "vol_set"
        | "vol_mute"
        | "vol_unmute"
        | "vol_get";
      value?: number;
      feedback: string;
    }
  | { type: "theme"; theme: string; feedback: string }
  | { type: "theme_next"; feedback: string }
  | { type: "lyrics_reload"; feedback: string }
  | { type: "expand"; feedback: string }
  | { type: "collapse"; feedback: string }
  | { type: "track_info"; feedback: string }
  | { type: "open_calibration"; feedback: string }
  | { type: "sleep"; feedback: string }
  | { type: "search"; query: string; platform?: "spotify" | "ytm"; feedback: string };

export const CALIBRATION_STEPS = [
  {
    prompt: '"Hello Lizmo"',
    hint: "Speak in your normal conversational tone",
    trailing: [] as string[],
  },
  {
    prompt: '"Lizmo play song"',
    hint: "Speak naturally as if starting playback",
    trailing: ["play", "song", "music"],
  },
  {
    prompt: '"Lizmo pause music"',
    hint: "Final sample to lock in your voice gate",
    trailing: ["pause", "music", "stop", "next", "skip"],
  },
] as const;

export function normText(s: string): string {
  return s
    .toLowerCase()
    .replace(/'/g, "")
    .replace(/[^\p{L}\p{N}\s%]/gu, " ")
    .replace(/\s+/g, " ")
    .trim();
}

export function levenshtein(a: string, b: string): number {
  if (a === b) return 0;
  if (!a.length) return b.length;
  if (!b.length) return a.length;
  const dp = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    let prev = dp[0];
    dp[0] = i;
    for (let j = 1; j <= b.length; j++) {
      const tmp = dp[j];
      dp[j] = Math.min(
        dp[j] + 1,
        dp[j - 1] + 1,
        prev + (a[i - 1] === b[j - 1] ? 0 : 1)
      );
      prev = tmp;
    }
  }
  return dp[b.length];
}

function closeWord(a: string, b: string): boolean {
  return a === b || (b.length >= 5 && levenshtein(a, b) <= 1);
}

function looksLikeLizmoToken(tok: string): boolean {
  return (
    tok.length >= 3 &&
    (levenshtein(tok, "lizmo") <= 2 ||
      tok.startsWith("liz") ||
      tok.startsWith("lis") ||
      tok.startsWith("les") ||
      tok === "gizmo")
  );
}

function extractOneWake(said: string, wake: string): string | null {
  const t = normText(said).split(" ").filter(Boolean);
  const w = normText(wake).split(" ").filter(Boolean);
  if (!w.length || t.length < w.length) return null;

  const maxStart = Math.min(3, t.length - w.length);
  for (let i = 0; i <= maxStart; i++) {
    let ok = true;
    for (let k = 0; k < w.length; k++) {
      if (!closeWord(t[i + k], w[k])) {
        ok = false;
        break;
      }
    }
    if (ok) return t.slice(i + w.length).join(" ");

    const splitIdx = i + w.length - 1;
    if (splitIdx + 1 < t.length) {
      let prefixOk = true;
      for (let k = 0; k < w.length - 1; k++) {
        if (!closeWord(t[i + k], w[k])) {
          prefixOk = false;
          break;
        }
      }
      if (prefixOk && closeWord(t[splitIdx] + t[splitIdx + 1], w[w.length - 1])) {
        return t.slice(splitIdx + 2).join(" ");
      }
    }
  }
  return null;
}

/**
 * Checks whether a spoken transcript starts with a recognized wake alias.
 * Returns empty string ("") if only the wake phrase was heard, remaining command text if spoken together,
 * or null if no wake phrase matched.
 */
export function extractWakeCommand(said: string, wakeCsv = DEFAULT_WAKE_ALIASES): string | null {
  const aliases = wakeCsv
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean)
    .sort((a, b) => b.length - a.length);
  for (const alias of aliases) {
    const res = extractOneWake(said, alias);
    if (res !== null) return res;
  }
  return null;
}

export function extractLearnedAliases(
  candidates: string[],
  trailingKeywords: readonly string[] = []
): string[] {
  const out = new Set<string>();
  const trailingSet = new Set(trailingKeywords);
  for (const raw of candidates) {
    const tokens = normText(raw).split(" ").filter(Boolean);
    if (!tokens.length) continue;
    if (!trailingSet.size) {
      if (tokens.length <= 3 && tokens.some(looksLikeLizmoToken)) {
        out.add(tokens.join(" "));
        const last = tokens[tokens.length - 1];
        if (looksLikeLizmoToken(last)) out.add(last);
      }
    } else {
      const kwIdx = tokens.findIndex((tok) => trailingSet.has(tok));
      if (kwIdx >= 1 && kwIdx <= 3) {
        const prefix = tokens.slice(0, kwIdx);
        if (prefix.some(looksLikeLizmoToken)) {
          out.add(prefix.join(" "));
          const last = prefix[prefix.length - 1];
          if (looksLikeLizmoToken(last)) out.add(last);
        }
      }
    }
  }
  return Array.from(out);
}

export function isCalibrationAcceptable(
  candidates: string[],
  step: number,
  wakeCsv = DEFAULT_WAKE_ALIASES
): boolean {
  const cleaned = candidates.map(normText).filter(Boolean);
  if (!cleaned.length) return false;
  if (step === 0) {
    return cleaned.some(
      (s) =>
        extractWakeCommand(s, wakeCsv) !== null ||
        extractLearnedAliases([s]).length > 0
    );
  }
  if (step === 1) {
    return cleaned.some(
      (s) =>
        extractWakeCommand(s, wakeCsv) !== null ||
        s.includes("play") ||
        s.includes("song") ||
        s.includes("music")
    );
  }
  return cleaned.some(
    (s) =>
      extractWakeCommand(s, wakeCsv) !== null ||
      s.includes("pause") ||
      s.includes("music") ||
      s.includes("stop") ||
      s.includes("next") ||
      s.includes("skip")
  );
}

const LEADING_FLUFF =
  /^(?:(?:hello|hey|hi|ok|okay)\s+lizmo|lizmo|can\s+you\s+please|could\s+you\s+please|can\s+you|could\s+you|would\s+you|please|kindly|just)\s+/i;
const TRAILING_FLUFF = /\s+(?:please|now|thanks|thank\s+you|for\s+me)$/i;

const WORD_NUMS: Array<[RegExp, string]> = [
  [/\bzero\b/gi, "0"],
  [/\bten\b/gi, "10"],
  [/\btwenty\b/gi, "20"],
  [/\bthirty\b/gi, "30"],
  [/\bforty\b/gi, "40"],
  [/\bfifty\b/gi, "50"],
  [/\bsixty\b/gi, "60"],
  [/\bseventy\b/gi, "70"],
  [/\beighty\b/gi, "80"],
  [/\bninety\b/gi, "90"],
  [/\bone\s+hundred\b/gi, "100"],
  [/\bhundred\b/gi, "100"],
  [/\bhalf\b/gi, "50"],
];

export function normalizeCommand(raw: string): string {
  let s = raw
    .toLowerCase()
    .replace(/'/g, "")
    .replace(/[^\p{L}\p{N}%:\s]/gu, " ")
    .replace(/\s+/g, " ")
    .trim();
  for (let i = 0; i < 2; i++) {
    s = s.replace(LEADING_FLUFF, "").replace(TRAILING_FLUFF, "").trim();
  }
  for (const [re, rep] of WORD_NUMS) {
    s = s.replace(re, rep);
  }
  return s.replace(/\s+/g, " ").trim();
}

function parseDurationMs(s: string): number | null {
  const mmss = s.match(/(\d{1,2})\s*:\s*(\d{2})/);
  if (mmss) {
    return (Number(mmss[1]) * 60 + Number(mmss[2])) * 1000;
  }
  const minMatch = s.match(/(\d+(?:\.\d+)?)\s*(?:minute|minutes|min|m)\b/);
  const secMatch = s.match(/(\d+(?:\.\d+)?)\s*(?:second|seconds|sec|s)\b/);
  let total = 0;
  if (minMatch) total += Number(minMatch[1]) * 60_000;
  if (secMatch) total += Number(secMatch[1]) * 1000;
  if (total > 0) return Math.round(total);
  const bare = s.match(/\b(\d+)\b/);
  return bare ? Number(bare[1]) * 1000 : null;
}

export function parseVoiceCommand(raw: string): VoiceAction | null {
  const text = normalizeCommand(raw);
  if (!text) return null;

  // Cancel / dismiss active listening
  if (/^(cancel|never\s*mind|nevermind|sleep|go to sleep|dismiss|nothing)$/.test(text)) {
    return { type: "sleep", feedback: "Standby" };
  }

  // Calibration / voice setup
  if (/^(calibrate|calibrate voice|voice calibration|voice setup|setup voice|recalibrate)$/.test(text)) {
    return { type: "open_calibration", feedback: "Opening voice calibration" };
  }

  // Track query
  if (/^(what song is this|whats playing|what is playing|current song|song info|who sings this)$/.test(text)) {
    return { type: "track_info", feedback: "Track info" };
  }

  // Playback
  if (/^(pause|pause (the )?(music|song|track|playback)|hold playback|freeze)$/.test(text)) {
    return { type: "media", action: "pause", feedback: "Paused" };
  }
  if (/^(play|resume|continue|unpause|(play|resume) (the )?(music|song|track|playback))$/.test(text)) {
    return { type: "media", action: "play", feedback: "Playing" };
  }
  if (/^(stop|stop (the )?(music|song|track|playback))$/.test(text)) {
    return { type: "media", action: "stop", feedback: "Stopped" };
  }
  if (/^(toggle|play pause)$/.test(text)) {
    return { type: "media", action: "toggle", feedback: "Toggled" };
  }
  if (/^(next|skip|next song|next track|skip song|skip track)$/.test(text)) {
    return { type: "media", action: "next", feedback: "Next" };
  }
  if (/^(previous|prev|back|last song|last track|go back|skip back)$/.test(text)) {
    return { type: "media", action: "prev", feedback: "Previous" };
  }
  if (/^(restart|restart song|replay|start over|from the beginning)$/.test(text)) {
    return { type: "media", action: "restart", feedback: "Restarting" };
  }

  // Seeking
  if (/^(fast\s*forward|forward|skip\s*ahead|seek\s*forward)(?:\s+.+)?$/.test(text)) {
    const ms = parseDurationMs(text) ?? 30_000;
    return {
      type: "media",
      action: "seek_rel",
      value: ms,
      feedback: `+${Math.round(ms / 1000)}s`,
    };
  }
  if (/^(rewind|seek\s*back|go\s*back)(?:\s+.+)?$/.test(text)) {
    const ms = parseDurationMs(text) ?? 15_000;
    return {
      type: "media",
      action: "seek_rel",
      value: -ms,
      feedback: `-${Math.round(ms / 1000)}s`,
    };
  }
  if (/^(jump|seek|skip)\s+to\s+.+$/.test(text)) {
    const ms = parseDurationMs(text) ?? 0;
    const secs = Math.round(ms / 1000);
    return {
      type: "media",
      action: "seek_abs",
      value: ms,
      feedback: `Seek ${Math.floor(secs / 60)}:${String(secs % 60).padStart(2, "0")}`,
    };
  }

  // Shuffle
  if (/^(shuffle off|turn off shuffle|disable shuffle)$/.test(text)) {
    return { type: "media", action: "shuffle_off", feedback: "Shuffle off" };
  }
  if (/^(shuffle on|shuffle|turn on shuffle|enable shuffle)$/.test(text)) {
    return { type: "media", action: "shuffle_on", feedback: "Shuffle on" };
  }
  if (/^toggle shuffle$/.test(text)) {
    return { type: "media", action: "shuffle_toggle", feedback: "Shuffle toggled" };
  }

  // Repeat
  if (/^(repeat one|repeat song|repeat this song|repeat track|loop song|loop track)$/.test(text)) {
    return { type: "media", action: "repeat_one", feedback: "Repeat track" };
  }
  if (/^(repeat all|repeat playlist|repeat on|loop all|loop)$/.test(text)) {
    return { type: "media", action: "repeat_all", feedback: "Repeat all" };
  }
  if (/^(repeat off|turn off repeat|disable repeat|stop repeating)$/.test(text)) {
    return { type: "media", action: "repeat_off", feedback: "Repeat off" };
  }

  // Volume
  if (/^(what is the volume|whats the volume|volume level|volume\??)$/.test(text)) {
    return { type: "media", action: "vol_get", feedback: "Checking volume" };
  }
  if (/^(mute|mute volume|mute sound|silence|quiet)$/.test(text)) {
    return { type: "media", action: "vol_mute", feedback: "Muted" };
  }
  if (/^(unmute|unmute volume|unmute sound)$/.test(text)) {
    return { type: "media", action: "vol_unmute", feedback: "Unmuted" };
  }
  if (/^(max volume|full volume|volume max|volume full)$/.test(text)) {
    return { type: "media", action: "vol_set", value: 100, feedback: "Volume 100%" };
  }
  if (/^(volume up|turn up|turn up volume|louder|increase volume|raise volume)$/.test(text)) {
    return { type: "media", action: "vol_up", feedback: "Volume +" };
  }
  if (/^(volume down|turn down|turn down volume|softer|lower volume|decrease volume)$/.test(text)) {
    return { type: "media", action: "vol_down", feedback: "Volume -" };
  }
  const volSetMatch = text.match(/^(?:set\s+)?volume(?:\s+to)?\s+(\d{1,3})\s*%?$/);
  if (volSetMatch) {
    const pct = Math.max(0, Math.min(100, Number(volSetMatch[1])));
    return { type: "media", action: "vol_set", value: pct, feedback: `Volume ${pct}%` };
  }

  // Theme Switching
  if (/^((theme\s+)?(doomsday|doom|avengers)(\s+theme)?)$/.test(text)) {
    return { type: "theme", theme: "doomsday", feedback: "Doomsday theme" };
  }
  if (/^(theme\s+)?glass(\s+theme)?$/.test(text)) {
    return { type: "theme", theme: "glass", feedback: "Glass theme" };
  }
  if (/^(theme\s+)?neon(\s+theme)?$/.test(text)) {
    return { type: "theme", theme: "neon", feedback: "Neon theme" };
  }
  if (/^((theme\s+)?(minimal|dark)(\s+theme)?)$/.test(text)) {
    return { type: "theme", theme: "minimal", feedback: "Minimal theme" };
  }
  if (/^(theme\s+)?sunset(\s+theme)?$/.test(text)) {
    return { type: "theme", theme: "sunset", feedback: "Sunset theme" };
  }
  if (/^((theme\s+)?(mono|light)(\s+theme)?)$/.test(text)) {
    return { type: "theme", theme: "mono", feedback: "Mono theme" };
  }
  if (/^(next theme|change theme|switch theme|cycle theme)$/.test(text)) {
    return { type: "theme_next", feedback: "Next theme" };
  }

  // Lyrics & Island
  if (/^(reload lyrics|refresh lyrics|fetch lyrics|get lyrics)$/.test(text)) {
    return { type: "lyrics_reload", feedback: "Reloading lyrics…" };
  }
  if (/^(lyrics|show lyrics)$/.test(text)) {
    return { type: "expand", feedback: "Showing lyrics" };
  }
  if (/^(expand|open|maximize|show)$/.test(text)) {
    return { type: "expand", feedback: "Expanded" };
  }
  if (/^(collapse|close|minimize|hide)$/.test(text)) {
    return { type: "collapse", feedback: "Collapsed" };
  }

  // Explicit platform playback/search ("play X on spotify" / "play X on youtube")
  const platMatch = text.match(/^(?:play|search(?:\s+for)?|find)\s+(.+?)\s+on\s+(spotify|youtube(?:\s+music)?|ytm)$/i);
  if (platMatch && platMatch[1].trim()) {
    const q = platMatch[1].trim();
    const platform = platMatch[2].toLowerCase().startsWith("spotify") ? "spotify" : "ytm";
    return {
      type: "search",
      query: q,
      platform,
      feedback: `Opening ${platform === "spotify" ? "Spotify" : "YouTube Music"}: ${q}`,
    };
  }

  // Search / Play song by name
  const searchMatch = text.match(/^(?:search for|search|find|lookup|play song|play)\s+(.+)$/i);
  if (searchMatch && searchMatch[1]?.trim()) {
    const q = searchMatch[1].trim();
    return { type: "search", query: q, feedback: `Searching: ${q}` };
  }

  // Fallback query when spoken during an active command window
  return { type: "search", query: text, feedback: `Searching: ${text}` };
}
