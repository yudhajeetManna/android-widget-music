import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { Line, Word } from "./lib/lyrics";

const LINE_LEAD_MS = 120;
const WORD_LEAD_MS = 60;
const MANUAL_SCROLL_PAUSE_MS = 2600;

export function findActiveLineIdx(lines: Line[], posMs: number): number {
  const t = posMs + LINE_LEAD_MS;
  let idx = -1;
  for (let i = 0; i < lines.length; i++) {
    if (lines[i].t <= t) idx = i;
    else break;
  }
  return idx;
}

function applyWordSync(el: HTMLElement | null, line: Line | undefined, posMs: number) {
  if (!el || !line || !line.words.length) return;
  const spans = el.querySelectorAll<HTMLElement>("[data-widx]");
  for (let i = 0; i < spans.length; i++) {
    const span = spans[i];
    const wi = Number(span.dataset.widx);
    const w = line.words[wi];
    if (!w) continue;
    const raw = (posMs - w.t) / Math.max(1, w.d);
    if (raw <= 0) {
      if (span.dataset.state !== "future") {
        span.dataset.state = "future";
        span.style.removeProperty("--p");
        span.style.removeProperty("--p2");
      }
    } else if (raw >= 1) {
      if (span.dataset.state !== "past") {
        span.dataset.state = "past";
        span.style.removeProperty("--p");
        span.style.removeProperty("--p2");
      }
    } else {
      if (span.dataset.state !== "active") {
        span.dataset.state = "active";
      }
      const pct = raw * 100;
      span.style.setProperty("--p", `${pct.toFixed(1)}%`);
      span.style.setProperty("--p2", `${Math.min(100, pct + 7).toFixed(1)}%`);
    }
  }
}

type TokenGroup =
  | { kind: "group"; items: { word: Word; idx: number }[]; spaceAfter: boolean }
  | { kind: "single"; word: Word; idx: number };

const CJK_CHAR_RE = /^[\u3040-\u30FF\u31F0-\u31FF\u4E00-\u9FFF]/;

function groupWords(words: Word[]): TokenGroup[] {
  const out: TokenGroup[] = [];
  let buf: { word: Word; idx: number }[] = [];

  const flush = (spaceAfter: boolean) => {
    if (!buf.length) return;
    if (buf.length === 1) {
      out.push({ kind: "single", word: buf[0].word, idx: buf[0].idx });
    } else {
      out.push({ kind: "group", items: buf, spaceAfter });
    }
    buf = [];
  };

  for (let i = 0; i < words.length; i++) {
    const word = words[i];
    if (CJK_CHAR_RE.test(word.text)) {
      flush(false);
      out.push({ kind: "single", word, idx: i });
      continue;
    }
    buf.push({ word, idx: i });
    if (word.space || i === words.length - 1) {
      flush(word.space);
    }
  }
  return out;
}

function ActiveWords({ words }: { words: Word[] }) {
  const groups = useMemo(() => groupWords(words), [words]);
  return (
    <>
      {groups.map((g, gi) => {
        if (g.kind === "single") {
          return (
            <span key={g.idx}>
              <span className="word" data-widx={g.idx} data-state="future">
                {g.word.text}
              </span>
              {g.word.space ? " " : null}
            </span>
          );
        }
        return (
          <span key={`g-${gi}`}>
            <span className="word-group">
              {g.items.map(({ word, idx }) => (
                <span key={idx} className="word" data-widx={idx} data-state="future">
                  {word.text}
                </span>
              ))}
            </span>
            {g.spaceAfter ? " " : null}
          </span>
        );
      })}
    </>
  );
}

export function PillLyric({
  lines,
  getPos,
  playing,
  pos,
  fallback,
}: {
  lines: Line[];
  getPos: () => number;
  playing: boolean;
  pos: number;
  fallback: string;
}) {
  const [activeIdx, setActiveIdx] = useState(() => findActiveLineIdx(lines, getPos()));
  const activeIdxRef = useRef(activeIdx);
  const elRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const idx = findActiveLineIdx(lines, getPos());
    activeIdxRef.current = idx;
    setActiveIdx(idx);
  }, [lines, getPos]);

  useLayoutEffect(() => {
    const line = activeIdx >= 0 ? lines[activeIdx] : undefined;
    applyWordSync(elRef.current, line, getPos() + WORD_LEAD_MS);
  }, [activeIdx, lines, pos, getPos]);

  useEffect(() => {
    if (!lines.length || !playing) return;
    let raf = 0;
    const tick = () => {
      const curPos = getPos();
      const nextIdx = findActiveLineIdx(lines, curPos);
      if (nextIdx !== activeIdxRef.current) {
        activeIdxRef.current = nextIdx;
        setActiveIdx(nextIdx);
      }
      applyWordSync(elRef.current, lines[nextIdx], curPos + WORD_LEAD_MS);
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  }, [lines, playing, getPos]);

  const activeLine = activeIdx >= 0 ? lines[activeIdx] : undefined;

  if (!activeLine) {
    return <b>{fallback}</b>;
  }

  if (!activeLine.text) {
    return <b className="pill-interlude">♪ • ♪</b>;
  }

  return (
    <div
      ref={elRef}
      className={`pill-lyric ${activeLine.script}`.trim()}
    >
      {activeLine.words.map((w, wi) => (
        <span key={wi}>
          <span className="pill-word" data-widx={wi} data-state="future">
            {w.text}
          </span>
          {w.space ? " " : null}
        </span>
      ))}
    </div>
  );
}

export default function LyricsView({
  lines,
  getPos,
  playing,
  pos,
  loaded,
  onRetry,
  onSeek,
}: {
  lines: Line[];
  getPos: () => number;
  playing: boolean;
  pos: number;
  loaded: boolean;
  onRetry: () => void;
  onSeek?: (ms: number) => void;
}) {
  const [activeIdx, setActiveIdx] = useState(() => findActiveLineIdx(lines, getPos()));
  const activeIdxRef = useRef(activeIdx);
  const viewportRef = useRef<HTMLDivElement | null>(null);
  const introRef = useRef<HTMLDivElement | null>(null);
  const lineElsRef = useRef<(HTMLParagraphElement | null)[]>([]);
  const scrollCurrentRef = useRef(0);
  const snapNextScrollRef = useRef(true);
  const manualUntilRef = useRef(0);
  const resumeTimerRef = useRef<number | null>(null);
  const kickScrollRef = useRef<(() => void) | null>(null);

  const computeTargetTop = useCallback((idx: number): number => {
    const vp = viewportRef.current;
    if (!vp) return 0;
    const targetEl =
      idx >= 0
        ? lineElsRef.current[idx]
        : introRef.current ?? lineElsRef.current[0];
    if (!targetEl) return 0;
    const maxScroll = Math.max(0, vp.scrollHeight - vp.clientHeight);
    const raw = targetEl.offsetTop + targetEl.offsetHeight / 2 - vp.clientHeight / 2;
    return Math.max(0, Math.min(maxScroll, raw));
  }, []);

  const hasLines = lines.length > 0;

  // Reset scroll snap on new lyrics
  useEffect(() => {
    lineElsRef.current.length = lines.length;
    snapNextScrollRef.current = true;
    manualUntilRef.current = 0;
    const idx = findActiveLineIdx(lines, getPos());
    activeIdxRef.current = idx;
    setActiveIdx(idx);
  }, [lines, getPos]);

  // Synchronize newly rendered active line words before paint
  useLayoutEffect(() => {
    if (activeIdx >= 0 && lines[activeIdx]) {
      applyWordSync(lineElsRef.current[activeIdx], lines[activeIdx], getPos() + WORD_LEAD_MS);
    }
  }, [activeIdx, lines, getPos]);

  // Keep centered while the Dynamic Island resizes open or viewport mounts
  useEffect(() => {
    const vp = viewportRef.current;
    if (!hasLines || !vp || typeof ResizeObserver === "undefined") return;
    const ro = new ResizeObserver(() => {
      if (performance.now() < manualUntilRef.current) return;
      const targetTop = computeTargetTop(activeIdxRef.current);
      vp.scrollTop = targetTop;
      scrollCurrentRef.current = targetTop;
    });
    ro.observe(vp);
    return () => ro.disconnect();
  }, [hasLines, computeTargetTop]);

  // Main 60fps word sync & smooth auto-scroll loop
  useEffect(() => {
    if (!lines.length) return;
    let raf = 0;
    let lastTime = performance.now();

    const step = (now: number) => {
      raf = 0;
      const dt = Math.min(0.05, Math.max(0.001, (now - lastTime) / 1000));
      lastTime = now;

      const curPos = getPos();
      const nextIdx = findActiveLineIdx(lines, curPos);
      if (nextIdx !== activeIdxRef.current) {
        activeIdxRef.current = nextIdx;
        setActiveIdx(nextIdx);
      }

      if (nextIdx >= 0 && lines[nextIdx]) {
        applyWordSync(lineElsRef.current[nextIdx], lines[nextIdx], curPos + WORD_LEAD_MS);
      }

      let scrolling = false;
      const vp = viewportRef.current;
      if (vp && now >= manualUntilRef.current) {
        const targetTop = computeTargetTop(nextIdx);
        if (snapNextScrollRef.current) {
          vp.scrollTop = targetTop;
          scrollCurrentRef.current = targetTop;
          snapNextScrollRef.current = false;
        } else {
          const diff = targetTop - scrollCurrentRef.current;
          if (Math.abs(diff) > 0.4) {
            const alpha = 1 - Math.exp(-9 * dt);
            scrollCurrentRef.current += diff * alpha;
            vp.scrollTop = scrollCurrentRef.current;
            scrolling = true;
          } else if (Math.abs(vp.scrollTop - targetTop) > 0.5) {
            scrollCurrentRef.current = targetTop;
            vp.scrollTop = targetTop;
          }
        }
      }

      if (playing || scrolling) {
        raf = requestAnimationFrame(step);
      }
    };

    kickScrollRef.current = () => {
      if (!raf) {
        lastTime = performance.now();
        raf = requestAnimationFrame(step);
      }
    };

    raf = requestAnimationFrame(step);
    return () => {
      kickScrollRef.current = null;
      if (raf) cancelAnimationFrame(raf);
    };
  }, [lines, playing, getPos, computeTargetTop]);

  // Also respond promptly if user seeks while paused
  useEffect(() => {
    if (playing || !lines.length) return;
    const curPos = getPos();
    const nextIdx = findActiveLineIdx(lines, curPos);
    if (nextIdx !== activeIdxRef.current) {
      activeIdxRef.current = nextIdx;
      setActiveIdx(nextIdx);
    }
    if (nextIdx >= 0 && lines[nextIdx]) {
      applyWordSync(lineElsRef.current[nextIdx], lines[nextIdx], curPos + WORD_LEAD_MS);
    }
    kickScrollRef.current?.();
  }, [pos, playing, lines, getPos]);

  useEffect(() => {
    return () => {
      if (resumeTimerRef.current) window.clearTimeout(resumeTimerRef.current);
    };
  }, []);

  const markManualScroll = () => {
    const vp = viewportRef.current;
    if (vp) scrollCurrentRef.current = vp.scrollTop;
    manualUntilRef.current = performance.now() + MANUAL_SCROLL_PAUSE_MS;
    if (resumeTimerRef.current) window.clearTimeout(resumeTimerRef.current);
    resumeTimerRef.current = window.setTimeout(() => {
      if (viewportRef.current) {
        scrollCurrentRef.current = viewportRef.current.scrollTop;
      }
      kickScrollRef.current?.();
    }, MANUAL_SCROLL_PAUSE_MS + 40);
  };

  if (!lines.length) {
    return (
      <div
        className={`lyric-empty ${loaded ? "retry" : ""}`}
        onClick={loaded ? onRetry : undefined}
      >
        {loaded ? "No lyrics found · tap to retry" : "Searching lyrics…"}
      </div>
    );
  }

  return (
    <div
      ref={viewportRef}
      className="lyrics-viewport"
      onWheel={markManualScroll}
      onTouchMove={markManualScroll}
      onScroll={() => {
        if (performance.now() < manualUntilRef.current && viewportRef.current) {
          scrollCurrentRef.current = viewportRef.current.scrollTop;
        }
      }}
    >
      <div className="lyrics-track">
        {activeIdx === -1 && (
          <div ref={introRef} className="lyric-intro active">
            <span /><span /><span />
          </div>
        )}
        {lines.map((line, i) => {
          const state = i < activeIdx ? "past" : i === activeIdx ? "active" : "future";
          if (!line.text) {
            return (
              <p
                key={`${i}-${line.t}`}
                ref={(el) => { lineElsRef.current[i] = el; }}
                data-line-idx={i}
                className={`lyric-line lyric-gap ${state}`}
              >
                ♪ • ♪
              </p>
            );
          }
          return (
            <p
              key={`${i}-${line.t}`}
              ref={(el) => { lineElsRef.current[i] = el; }}
              data-line-idx={i}
              className={`lyric-line ${state} ${line.script} ${onSeek ? "seekable" : ""}`.trim()}
              onClick={onSeek ? () => onSeek(line.t) : undefined}
              title={onSeek ? "Click to jump to this line" : undefined}
            >
              {state === "active" ? <ActiveWords words={line.words} /> : line.text}
            </p>
          );
        })}
      </div>
    </div>
  );
}
