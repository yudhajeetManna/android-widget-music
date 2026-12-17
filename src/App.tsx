import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { useMedia } from "./hooks/useMedia";
import { useVoice, VoiceAction } from "./hooks/useVoice";
import { ACTIVE_WINDOW_MS } from "./lib/voiceLogic";
import { getLyrics, Line } from "./lib/lyrics";
import LyricsView, { findActiveLineIdx, PillLyric } from "./LyricsView";
import Search from "./Search";
import DoomsdaySplash from "./DoomsdaySplash";
import VoiceCalibrate from "./VoiceCalibrate";
import "./island.css";

const THEMES = ["doomsday", "glass", "neon", "minimal", "sunset", "mono"];

function accentFrom(src: string): Promise<string> {
  return new Promise((res) => {
    const img = new Image();
    img.onload = () => {
      const c = document.createElement("canvas");
      c.width = c.height = 8;
      const x = c.getContext("2d")!;
      x.drawImage(img, 0, 0, 8, 8);
      const d = x.getImageData(0, 0, 8, 8).data;
      let r = 0, g = 0, b = 0;
      for (let i = 0; i < d.length; i += 4) { r += d[i]; g += d[i + 1]; b += d[i + 2]; }
      const n = d.length / 4;
      const lift = (v: number) => Math.min(255, Math.round(v / n) + 60);
      res(`rgb(${lift(r)},${lift(g)},${lift(b)})`);
    };
    img.onerror = () => res("#18e08f");
    img.src = src;
  });
}

export default function App() {
  const { track, pos, getPos, refreshMedia } = useMedia();
  const [open, setOpen] = useState(false);
  const [searching, setSearching] = useState(false);
  const [calibrating, setCalibrating] = useState(false);
  const [searchQuery, setSearchQuery] = useState("");
  const [theme, setTheme] = useState<string>(localStorage.getItem("theme") ?? "doomsday");
  const [lines, setLines] = useState<Line[]>([]);
  const [source, setSource] = useState("");
  const [loaded, setLoaded] = useState(false);
  const [booting, setBooting] = useState(true);
  const [accent, setAccent] = useState("#18e08f");
  const hover = useRef(false);
  const loadGen = useRef(0);

  const trackKey = track ? `${track.title}|${track.artist}` : "";
  const durBucket = track?.duration_ms ? Math.round(track.duration_ms / 15000) : 0;
  const playing = !!track?.playing;

  const [syncOffsetMs, setSyncOffsetMs] = useState(0);
  useEffect(() => {
    if (!trackKey) { setSyncOffsetMs(0); return; }
    const saved = Number(localStorage.getItem(`sync_off:${trackKey}`) || "0");
    setSyncOffsetMs(Number.isFinite(saved) ? saved : 0);
  }, [trackKey]);

  const nudgeSync = useCallback((deltaMs: number | null) => {
    if (!trackKey) return;
    setSyncOffsetMs((prev) => {
      const next = deltaMs === null ? 0 : Math.max(-15000, Math.min(15000, prev + deltaMs));
      if (next === 0) localStorage.removeItem(`sync_off:${trackKey}`);
      else localStorage.setItem(`sync_off:${trackKey}`, String(next));
      return next;
    });
  }, [trackKey]);

  const getSyncedPos = useCallback(() => Math.max(0, getPos() + syncOffsetMs), [getPos, syncOffsetMs]);
  const syncedPos = Math.max(0, pos + syncOffsetMs);

  const load = (force: boolean) => {
    if (!track) return;
    const gen = ++loadGen.current;
    setLines([]); setSource(""); setLoaded(false);
    getLyrics(track.title, track.artist, track.album, track.duration_ms, force).then((r) => {
      if (loadGen.current !== gen) return;
      setLines(r.lines); setSource(r.source); setLoaded(true);
    });
  };

  const nextTheme = useCallback(() => {
    setTheme((prev) => THEMES[(THEMES.indexOf(prev) + 1) % THEMES.length]);
  }, []);

  const showToastRef = useRef<(msg: string, dur?: number) => void>(() => {});

  const handleVoiceAction = useCallback((action: VoiceAction) => {
    switch (action.type) {
      case "media":
        invoke<string>("media_cmd", { action: action.action, value: action.value ?? null })
          .then((res) => {
            if (res && (action.action === "vol_get" || action.action === "vol_up" || action.action === "vol_down")) {
              showToastRef.current(res, 2600);
            }
            window.setTimeout(refreshMedia, 160);
          })
          .catch(() => {});
        break;
      case "theme":
        setTheme(action.theme);
        break;
      case "theme_next":
        nextTheme();
        break;
      case "lyrics_reload":
        load(true);
        break;
      case "expand":
        setOpen(true);
        break;
      case "collapse":
        setOpen(false);
        break;
      case "track_info":
        showToastRef.current(
          track?.title ? `${track.title}${track.artist ? ` — ${track.artist}` : ""}` : "Nothing playing",
          3200
        );
        break;
      case "open_calibration":
        setSearching(false);
        setCalibrating(true);
        setOpen(true);
        break;
      case "search":
        if (action.platform === "spotify") {
          invoke("open_uri", { uri: `spotify:search:${encodeURIComponent(action.query)}` });
          break;
        }
        if (action.platform === "ytm") {
          invoke("open_uri", { uri: `https://music.youtube.com/search?q=${encodeURIComponent(action.query)}` });
          break;
        }
        setCalibrating(false);
        setSearchQuery(action.query);
        setSearching(true);
        setOpen(true);
        break;
    }
  }, [track, nextTheme]);

  const {
    listening,
    armed,
    armedRemainMs,
    standbyOn,
    standbyStatus,
    calibrated,
    feedback,
    sensitivity,
    audioLevel,
    thresholdPct,
    cycleSensitivity,
    toggleStandby,
    recordCalibrationSample,
    finishCalibration,
    resetCalibration,
    start,
    stop,
    showFeedback,
  } = useVoice({ onAction: handleVoiceAction, calibrating });

  showToastRef.current = showFeedback;

  // window size follows open/collapsed, expanded panels, or startup splash
  useEffect(() => {
    if (searching || calibrating) invoke("set_search", { on: true });
    else invoke("set_open", { open: open || booting });
  }, [open, searching, calibrating, booting]);
  useEffect(() => { localStorage.setItem("theme", theme); }, [theme]);

  // pop up during startup splash, music playback, or active/calibration voice sessions
  useEffect(() => {
    if (booting || listening || calibrating || searching) {
      invoke("set_visible", { visible: true });
      return;
    }
    if (!track) { invoke("set_visible", { visible: false }); return; }
    if (playing) { invoke("set_visible", { visible: true }); return; }
    const id = setTimeout(() => invoke("set_visible", { visible: false }), 30_000);
    return () => clearTimeout(id);
  }, [trackKey, playing, listening, calibrating, searching, booting]);

  // Allow opening calibration from the system tray menu
  useEffect(() => {
    const un = listen("ui://open-calibration", () => {
      setBooting(false);
      setSearching(false);
      setCalibrating(true);
      setOpen(true);
    });
    return () => { un.then((f) => f()); };
  }, []);

  // Global hotkey: Alt+V or V to toggle voice control (unless typing in an input)
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      const isInput = target && (target.tagName === "INPUT" || target.tagName === "TEXTAREA");
      if (
        (e.altKey && (e.key === "v" || e.key === "V")) ||
        (!isInput && (e.key === "v" || e.key === "V") && !e.ctrlKey && !e.metaKey)
      ) {
        e.preventDefault();
        start();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [start]);

  // on a new song (or resume) show expanded for 5s, then collapse to the pill
  useEffect(() => {
    if (!playing || !trackKey) return;
    setOpen(true);
    const id = setTimeout(() => { if (!hover.current && !listening) setOpen(false); }, 5000);
    return () => clearTimeout(id);
  }, [trackKey, playing, listening]);

  useEffect(() => {
    if (!track) return;
    if (track.art) accentFrom(track.art).then(setAccent);
    load(false);
  }, [trackKey, durBucket]);

  const dismissBoot = useCallback(() => setBooting(false), []);

  const idx = useMemo(() => findActiveLineIdx(lines, syncedPos), [lines, syncedPos]);

  if (booting) {
    return <DoomsdaySplash onDone={dismissBoot} />;
  }

  if (!track && !listening && !searching && !calibrating) {
    return (
      <div
        className="island idle"
        data-theme={theme}
        onClick={() => { setSearching(true); setOpen(true); }}
        title="Lizmo idle · Click to search or press Alt+V for voice control"
      >
        ♪
      </div>
    );
  }

  const pillHasLyric = idx >= 0 && !!lines[idx]?.text;
  const status = !loaded ? "searching lyrics…" : lines.length ? source : "no lyrics found";
  const pct = track?.duration_ms ? Math.min(100, (pos / track.duration_ms) * 100) : 0;
  const effectiveAccent = theme === "doomsday" ? "#18e08f" : accent;

  return (
    <div
      className={`island ${open ? "open" : ""}`}
      data-theme={theme}
      style={{ ["--accent" as any]: effectiveAccent }}
      onMouseEnter={() => { hover.current = true; setOpen(true); }}
      onMouseLeave={() => { hover.current = false; if (!searching && !calibrating && !listening) setOpen(false); }}
    >
      {feedback && <div className="voice-toast">{feedback}</div>}

      {searching ? (
        <Search
          initialQuery={searchQuery}
          onClose={() => { setSearching(false); setOpen(false); setSearchQuery(""); }}
          onVoiceSearch={start}
          onOpenCalibration={() => { setSearching(false); setCalibrating(true); setOpen(true); }}
        />
      ) : calibrating ? (
        <VoiceCalibrate
          calibrated={calibrated}
          standbyOn={standbyOn}
          standbyStatus={standbyStatus}
          audioLevel={audioLevel}
          thresholdPct={thresholdPct}
          onToggleStandby={toggleStandby}
          onRecordSample={recordCalibrationSample}
          onFinishCalibration={finishCalibration}
          onResetCalibration={resetCalibration}
          onClose={() => { setCalibrating(false); if (!track) setOpen(false); }}
        />
      ) : (<>
      <div className="row">
        {track?.art && <img className="art" src={track.art} />}
        <div className="meta">
          {listening && !open ? (
            <div className="voice-pill">
              <span className="voice-dot" />{" "}
              {armed
                ? `Listening (${Math.ceil(armedRemainMs / 1000)}s)… Speak command`
                : `Listening… (${audioLevel}%)`}
            </div>
          ) : open ? (
            <>
              <b>{track?.title ?? "Lizmo"}</b>
              <span className="meta-sub">
                {track?.artist ?? ""} ·{" "}
                <button
                  type="button"
                  className="src-btn"
                  title="Click to reload lyrics"
                  onClick={() => load(true)}
                >
                  {status}
                </button>
                {lines.length > 0 && (
                  <span className="sync-nudge" title="Adjust lyrics alignment with music">
                    <button type="button" title="Delay lyrics (-0.25s)" onClick={() => nudgeSync(-250)}>−</button>
                    <button
                      type="button"
                      className="sync-val"
                      title="Click to reset sync offset"
                      onClick={() => nudgeSync(null)}
                    >
                      {syncOffsetMs === 0 ? "0s" : `${syncOffsetMs > 0 ? "+" : ""}${(syncOffsetMs / 1000).toFixed(2).replace(/\.?0+$/, "")}s`}
                    </button>
                    <button type="button" title="Advance lyrics (+0.25s)" onClick={() => nudgeSync(250)}>+</button>
                  </span>
                )}
              </span>
            </>
          ) : (
            <>
              <PillLyric
                lines={lines}
                getPos={getSyncedPos}
                playing={playing}
                pos={syncedPos}
                fallback={track?.title ?? "Lizmo"}
              />
              {!pillHasLyric && <span>{track?.artist ?? ""}</span>}
            </>
          )}
        </div>
        {!open && track && (
          <div className={`bars ${track.playing ? "on" : ""}`}><i /><i /><i /><i /></div>
        )}
      </div>

      {open && (
        <>
          <LyricsView
            lines={lines}
            getPos={getSyncedPos}
            playing={playing}
            pos={syncedPos}
            loaded={loaded}
            onRetry={() => load(true)}
            onSeek={(ms) => {
              invoke("media_cmd", { action: "seek_abs", value: Math.max(0, Math.round(ms - syncOffsetMs)) })
                .then(() => window.setTimeout(refreshMedia, 160))
                .catch(() => {});
            }}
          />
          <div className="bar"><div style={{ width: `${pct}%` }} /></div>
          {armed && (
            <div className="wake-countdown-bar" title="Active wake window">
              <div
                className="wake-countdown-fill"
                style={{ width: `${Math.max(0, Math.min(100, (armedRemainMs / ACTIVE_WINDOW_MS) * 100))}%` }}
              />
            </div>
          )}
          {listening && (
            <div
              className="audio-meter-bar"
              title={`Live Mic Level: ${audioLevel}% (Threshold: ${thresholdPct}%)`}
            >
              <div
                className="audio-meter-fill"
                style={{ width: `${Math.min(100, audioLevel)}%` }}
              />
              <div className="audio-meter-marker" style={{ left: `${thresholdPct}%` }} />
            </div>
          )}
          <div className="ctrl">
            <button title="Previous track (or say 'previous')" onClick={() => invoke("media_cmd", { action: "prev" }).then(() => window.setTimeout(refreshMedia, 160)).catch(() => {})}>⏮</button>
            <button title="Play/Pause (or say 'pause'/'play')" onClick={() => invoke("media_cmd", { action: "toggle" }).then(() => window.setTimeout(refreshMedia, 160)).catch(() => {})}>
              {track?.playing ? "⏸" : "▶"}
            </button>
            <button title="Next track (or say 'skip')" onClick={() => invoke("media_cmd", { action: "next" }).then(() => window.setTimeout(refreshMedia, 160)).catch(() => {})}>⏭</button>
            <button
              className={`mic-btn ${listening ? "listening" : ""}`}
              title={listening ? "Listening… Click to cancel" : "Push-to-talk (Click or Alt+V)"}
              onClick={listening ? stop : start}
            >
              🎙️
            </button>
            <button
              className={`chip ${standbyOn ? "wake-on" : ""}`}
              title={standbyOn ? standbyStatus : 'Turn on hands-free "Hello Lizmo" standby wake'}
              onClick={toggleStandby}
            >
              {standbyOn ? "Wake:ON" : "Wake"}
            </button>
            <button
              className="chip"
              title={calibrated ? "3-phrase calibrated · Click to recalibrate" : "Calibrate 3 voice phrases"}
              onClick={() => { setSearching(false); setCalibrating(true); setOpen(true); }}
            >
              {calibrated ? "Voice ✓" : "Voice"}
            </button>
            <button
              className="chip sens-btn"
              title={`Mic Sensitivity: ${sensitivity.toUpperCase()} (${thresholdPct}% threshold) · Click to switch`}
              onClick={cycleSensitivity}
            >
              {sensitivity.toUpperCase()}
            </button>
            <button title="Search catalog" onClick={() => { setCalibrating(false); setSearching(true); setOpen(true); }}>🔍</button>
            <button className="chip theme-chip" onClick={nextTheme}>◐ {theme}</button>
          </div>
        </>
      )}
      </>)}
    </div>
  );
}
