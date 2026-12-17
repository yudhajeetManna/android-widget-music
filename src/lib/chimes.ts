/**
 * Lightweight WebAudio chimes for assistant wake-up and auto-sleep feedback.
 */

let sharedCtx: AudioContext | null = null;

function ctx(): AudioContext | null {
  const Ctor = window.AudioContext || (window as any).webkitAudioContext;
  if (!Ctor) return null;
  if (!sharedCtx || sharedCtx.state === "closed") {
    sharedCtx = new Ctor();
  }
  if (sharedCtx.state === "suspended") {
    sharedCtx.resume().catch(() => {});
  }
  return sharedCtx;
}

function playTone(freq: number, delaySec: number, durSec: number, gainPeak = 0.08) {
  const ac = ctx();
  if (!ac) return;
  const now = ac.currentTime + delaySec;
  const osc = ac.createOscillator();
  const gain = ac.createGain();
  osc.type = "sine";
  osc.frequency.setValueAtTime(freq, now);
  gain.gain.setValueAtTime(0.0001, now);
  gain.gain.exponentialRampToValueAtTime(gainPeak, now + 0.02);
  gain.gain.exponentialRampToValueAtTime(0.0001, now + durSec);
  osc.connect(gain);
  gain.connect(ac.destination);
  osc.start(now);
  osc.stop(now + durSec + 0.02);
}

/** Crisp two-note ascending chime when "Hello Lizmo" activates listening. */
export function playWakeChime() {
  try {
    playTone(587.33, 0, 0.11, 0.075);
    playTone(880, 0.075, 0.16, 0.08);
  } catch {
    // Ignore audio context restriction errors
  }
}

/** Soft descending pip when active command window returns to standby. */
export function playSleepCue() {
  try {
    playTone(523.25, 0, 0.11, 0.045);
    playTone(392, 0.07, 0.13, 0.04);
  } catch {
    // Ignore audio context restriction errors
  }
}
