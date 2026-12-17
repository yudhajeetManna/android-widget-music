import { useCallback, useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";

export type Track = {
  title: string;
  artist: string;
  album: string;
  app: string;
  playing: boolean;
  position_ms: number;
  duration_ms: number;
  rate?: number;
  art: string | null;
};

export function useMedia() {
  const [track, setTrack] = useState<Track | null>(null);
  const [pos, setPos] = useState(0);
  const base = useRef({ pos: 0, at: performance.now(), playing: false, rate: 1 });

  const applyTrack = useCallback((t: Track) => {
    setTrack(t.title ? t : null);
    const rate = t.rate && Number.isFinite(t.rate) && t.rate > 0 ? t.rate : 1;
    base.current = {
      pos: t.position_ms,
      at: performance.now(),
      playing: t.playing,
      rate,
    };
    setPos(t.position_ms);
  }, []);

  const refreshMedia = useCallback(() => {
    invoke<Track>("get_media_state")
      .then((t) => {
        if (t) applyTrack(t);
      })
      .catch(() => {});
  }, [applyTrack]);

  const getPos = useCallback(() => {
    const b = base.current;
    return b.pos + (b.playing ? (performance.now() - b.at) * b.rate : 0);
  }, []);

  useEffect(() => {
    const un = listen<Track>("media://update", (e) => {
      applyTrack(e.payload);
    });
    // Pull current snapshot right on mount so first launch doesn't miss earlier events
    refreshMedia();

    let raf = 0;
    let lastPaint = 0;
    const tick = (now: number) => {
      const b = base.current;
      if (b.playing && now - lastPaint > 100) {
        setPos(b.pos + (now - b.at) * b.rate);
        lastPaint = now;
      }
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => {
      un.then((f) => f());
      cancelAnimationFrame(raf);
    };
  }, [applyTrack, refreshMedia]);

  return { track, pos, getPos, refreshMedia };
}
