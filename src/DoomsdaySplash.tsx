import { useEffect, useState } from "react";
import splashBg from "./assets/doomsday-splash.jpg";

type Props = {
  /** Called once the startup loading sequence completes or is dismissed. */
  onDone: () => void;
};

/**
 * Compact Avengers: Doomsday startup splash rendered inside the floating Windows island.
 */
export default function DoomsdaySplash({ onDone }: Props) {
  const [progress, setProgress] = useState(0);
  const [leaving, setLeaving] = useState(false);

  useEffect(() => {
    const start = performance.now();
    const fillMs = 1750;
    let raf = 0;

    const tick = (now: number) => {
      const t = Math.min(1, (now - start) / fillMs);
      // Ease-out cubic for crisp progress deceleration near completion
      const eased = 1 - Math.pow(1 - t, 3);
      setProgress(Math.round(eased * 100));
      if (t < 1) {
        raf = requestAnimationFrame(tick);
      }
    };

    raf = requestAnimationFrame(tick);
    const fadeTimer = setTimeout(() => setLeaving(true), 1920);
    const doneTimer = setTimeout(onDone, 2220);

    return () => {
      cancelAnimationFrame(raf);
      clearTimeout(fadeTimer);
      clearTimeout(doneTimer);
    };
  }, [onDone]);

  return (
    <div
      className={`island open splash-card ${leaving ? "leaving" : ""}`}
      data-theme="doomsday"
      onClick={onDone}
      title="Lizmo · Starting up"
    >
      <img className="splash-bg" src={splashBg} alt="" draggable={false} />
      <div className="splash-vignette" />
      <svg className="splash-waves" viewBox="0 0 420 44" preserveAspectRatio="none" aria-hidden="true">
        <path d="M0 32 Q 95 14 210 28 T 420 20" fill="none" stroke="rgba(24,224,143,0.45)" strokeWidth="1.4" />
        <path d="M0 24 Q 130 40 250 22 T 420 32" fill="none" stroke="rgba(16,185,129,0.28)" strokeWidth="1.1" />
      </svg>

      <div className="splash-content">
        <div className="splash-brand">
          <div className="splash-eq" aria-hidden="true">
            <span /><span /><span /><span /><span />
          </div>
          <div className="splash-title">Lizmo</div>
          <div className="splash-sub">
            <i /><span>MUSIC APP</span><i />
          </div>
        </div>

        <div className="splash-loader">
          <div className="splash-status">Loading your music...</div>
          <div className="splash-track">
            <div className="splash-fill" style={{ width: `${progress}%` }} />
          </div>
        </div>
      </div>
    </div>
  );
}
