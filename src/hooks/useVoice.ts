import { useState, useRef, useCallback, useEffect } from "react";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { playSleepCue, playWakeChime } from "../lib/chimes";
import {
  ACTIVE_WINDOW_MS,
  CALIBRATION_STEPS,
  DEFAULT_WAKE_ALIASES,
  extractLearnedAliases,
  extractWakeCommand,
  isCalibrationAcceptable,
  parseVoiceCommand,
  VoiceAction,
} from "../lib/voiceLogic";

export type { VoiceAction };

export type SensitivityLevel = "low" | "med" | "high";

export const SENSITIVITY_CONFIG: Record<
  SensitivityLevel,
  { label: string; threshold: number; desc: string }
> = {
  low: { label: "Low", threshold: 0.28, desc: "Noise filter (Speak loud)" },
  med: { label: "Med", threshold: 0.12, desc: "Standard conversational" },
  high: { label: "High", threshold: 0.04, desc: "Sensitive (Quiet speech)" },
};

export type VoiceMode = "off" | "standby" | "armed" | "listening" | "calibrating";

export interface CalibrationSampleResult {
  ok: boolean;
  heard: string;
  learned: string[];
  noiseFloor: number;
  speechPeak: number;
  message: string;
}

export function useVoice({
  onAction,
  calibrating = false,
}: {
  onAction: (action: VoiceAction) => void;
  calibrating?: boolean;
}) {
  const [listening, setListening] = useState(false);
  const [standbyOn, setStandbyOnState] = useState<boolean>(
    () => localStorage.getItem("voice_standby") === "1"
  );
  const [calibrated, setCalibratedState] = useState<boolean>(
    () => localStorage.getItem("voice_calibrated") === "1"
  );
  const [wakeAliases, setWakeAliasesState] = useState<string>(
    () => localStorage.getItem("voice_wake_aliases") || DEFAULT_WAKE_ALIASES
  );
  const [calibratedThreshold, setCalibratedThreshold] = useState<number | null>(() => {
    const raw = localStorage.getItem("voice_threshold_pct");
    if (!raw) return null;
    const n = Number(raw);
    return Number.isFinite(n) && n >= 2 && n <= 65 ? n / 100 : null;
  });

  const [standbyStatus, setStandbyStatus] = useState<string>(
    () =>
      localStorage.getItem("voice_standby") === "1"
        ? 'Standby · Say "Hello Lizmo"'
        : "Standby off"
  );
  const [armedRemainMs, setArmedRemainMs] = useState(0);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [transcript, setTranscript] = useState("");
  const [sensitivity, setSensitivityState] = useState<SensitivityLevel>(() => {
    const saved = localStorage.getItem("voice_sensitivity");
    return saved === "low" || saved === "med" || saved === "high" ? saved : "med";
  });
  const [audioLevel, setAudioLevel] = useState(0);

  const timerRef = useRef<number | null>(null);
  const audioContextRef = useRef<AudioContext | null>(null);
  const audioStreamRef = useRef<MediaStream | null>(null);
  const maxVolumeRef = useRef<number>(0);
  const avgVolumeSamplesRef = useRef<number[]>([]);
  const animFrameRef = useRef<number | null>(null);

  const armedUntilRef = useRef<number>(0);
  const armedTickRef = useRef<number | null>(null);
  const ignoreEmptyWakeUntilRef = useRef<number>(0);
  const restartTimerRef = useRef<number | null>(null);
  const restartFailuresRef = useRef<number>(0);
  const webStandbyRecRef = useRef<any>(null);

  const latestRef = useRef({
    onAction,
    standbyOn,
    calibrating,
    wakeAliases,
    sensitivity,
    calibratedThreshold,
  });
  latestRef.current = {
    onAction,
    standbyOn,
    calibrating,
    wakeAliases,
    sensitivity,
    calibratedThreshold,
  };

  const showFeedback = useCallback((msg: string, dur = 3500) => {
    setFeedback(msg);
    if (timerRef.current) window.clearTimeout(timerRef.current);
    timerRef.current = window.setTimeout(() => setFeedback(null), dur);
  }, []);

  const setSensitivity = useCallback(
    (level: SensitivityLevel) => {
      setSensitivityState(level);
      setCalibratedThreshold(null);
      localStorage.setItem("voice_sensitivity", level);
      localStorage.removeItem("voice_threshold_pct");
      showFeedback(
        `Sensitivity: ${SENSITIVITY_CONFIG[level].label} (${SENSITIVITY_CONFIG[level].desc})`,
        2500
      );
    },
    [showFeedback]
  );

  const cycleSensitivity = useCallback(() => {
    const order: SensitivityLevel[] = ["med", "high", "low"];
    const next = order[(order.indexOf(sensitivity) + 1) % order.length];
    setSensitivity(next);
  }, [sensitivity, setSensitivity]);

  const stopAudioMeter = useCallback(() => {
    if (animFrameRef.current) {
      cancelAnimationFrame(animFrameRef.current);
      animFrameRef.current = null;
    }
    if (audioStreamRef.current) {
      audioStreamRef.current.getTracks().forEach((t) => t.stop());
      audioStreamRef.current = null;
    }
    if (audioContextRef.current && audioContextRef.current.state !== "closed") {
      audioContextRef.current.close().catch(() => {});
      audioContextRef.current = null;
    }
    setAudioLevel(0);
  }, []);

  const startAudioMeter = useCallback(async () => {
    maxVolumeRef.current = 0;
    avgVolumeSamplesRef.current = [];
    try {
      if (!navigator.mediaDevices?.getUserMedia) return;
      if (audioContextRef.current && audioContextRef.current.state !== "closed") return;
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      audioStreamRef.current = stream;

      const AudioCtx = window.AudioContext || (window as any).webkitAudioContext;
      const ctx = new AudioCtx();
      audioContextRef.current = ctx;

      const source = ctx.createMediaStreamSource(stream);
      const analyser = ctx.createAnalyser();
      analyser.fftSize = 256;
      source.connect(analyser);

      const dataArray = new Uint8Array(analyser.frequencyBinCount);

      const checkLevel = () => {
        analyser.getByteFrequencyData(dataArray);
        let sum = 0;
        for (let i = 0; i < dataArray.length; i++) sum += dataArray[i];
        const avg = sum / dataArray.length;
        const normalized = Math.min(1, avg / 128);
        if (normalized > maxVolumeRef.current) maxVolumeRef.current = normalized;
        avgVolumeSamplesRef.current.push(normalized);
        if (avgVolumeSamplesRef.current.length > 240) {
          avgVolumeSamplesRef.current.shift();
        }
        setAudioLevel(Math.round(normalized * 100));
        animFrameRef.current = requestAnimationFrame(checkLevel);
      };
      checkLevel();
    } catch {
      // Mic level meter is optional if OS holds exclusive access
    }
  }, []);

  const clearArmedWindow = useCallback(
    (playSleep = false, statusMsg?: string) => {
      armedUntilRef.current = 0;
      setArmedRemainMs(0);
      if (armedTickRef.current) {
        window.clearInterval(armedTickRef.current);
        armedTickRef.current = null;
      }
      stopAudioMeter();
      if (playSleep) {
        playSleepCue();
        showFeedback(statusMsg || "Timed out · Standby", 1800);
      }
      if (latestRef.current.standbyOn) {
        setStandbyStatus('Standby · Say "Hello Lizmo"');
      }
    },
    [showFeedback, stopAudioMeter]
  );

  const armCommandWindow = useCallback(() => {
    const until = Date.now() + ACTIVE_WINDOW_MS;
    armedUntilRef.current = until;
    ignoreEmptyWakeUntilRef.current = Date.now() + 1800;
    setArmedRemainMs(ACTIVE_WINDOW_MS);
    playWakeChime();
    setStandbyStatus("Active · Listening (6.5s)...");
    showFeedback("Listening…", ACTIVE_WINDOW_MS);
    startAudioMeter();

    if (armedTickRef.current) window.clearInterval(armedTickRef.current);
    armedTickRef.current = window.setInterval(() => {
      const rem = armedUntilRef.current - Date.now();
      if (rem <= 0) {
        clearArmedWindow(true);
      } else {
        setArmedRemainMs(rem);
      }
    }, 100);
  }, [clearArmedWindow, showFeedback, startAudioMeter]);

  const executeSpokenCommand = useCallback(
    (spoken: string) => {
      setTranscript(spoken);
      const action = parseVoiceCommand(spoken);
      if (!action) return;
      if (action.type === "sleep") {
        clearArmedWindow(true, "Standby");
        return;
      }
      showFeedback(action.feedback, 3000);
      latestRef.current.onAction(action);
    },
    [clearArmedWindow, showFeedback]
  );

  const handleStandbyHypothesis = useCallback(
    (raw: string) => {
      if (latestRef.current.calibrating) return;
      if (armedUntilRef.current > Date.now()) return;
      const cmd = extractWakeCommand(raw, latestRef.current.wakeAliases);
      if (cmd !== null && cmd === "" && Date.now() > ignoreEmptyWakeUntilRef.current) {
        armCommandWindow();
      }
    },
    [armCommandWindow]
  );

  const handleStandbyResult = useCallback(
    (raw: string) => {
      const spoken = raw.trim();
      if (!spoken || latestRef.current.calibrating) return;

      if (armedUntilRef.current > Date.now()) {
        const wakeOnly = extractWakeCommand(spoken, latestRef.current.wakeAliases);
        if (wakeOnly === "") {
          // Ignore delayed final result for the wake phrase itself
          return;
        }
        const cmdText = wakeOnly && wakeOnly.trim() ? wakeOnly.trim() : spoken;
        clearArmedWindow(false);
        executeSpokenCommand(cmdText);
        return;
      }

      const cmd = extractWakeCommand(spoken, latestRef.current.wakeAliases);
      if (cmd === null) {
        // Ignore background speech / TV / song lyrics without wake phrase
        return;
      }
      if (!cmd.trim()) {
        if (Date.now() > ignoreEmptyWakeUntilRef.current) {
          armCommandWindow();
        }
        return;
      }

      // Single-breath "Hello Lizmo <command>"
      playWakeChime();
      ignoreEmptyWakeUntilRef.current = Date.now() + 1800;
      executeSpokenCommand(cmd.trim());
    },
    [armCommandWindow, clearArmedWindow, executeSpokenCommand]
  );

  const stopWebStandby = useCallback(() => {
    if (webStandbyRecRef.current) {
      try {
        webStandbyRecRef.current.onend = null;
        webStandbyRecRef.current.stop();
      } catch {
        // ignore
      }
      webStandbyRecRef.current = null;
    }
  }, []);

  const startWebStandby = useCallback(() => {
    stopWebStandby();
    const SpeechRec =
      (window as any).SpeechRecognition || (window as any).webkitSpeechRecognition;
    if (!SpeechRec) {
      setStandbyStatus("Enable Windows Speech in Privacy settings");
      return;
    }
    try {
      const rec = new SpeechRec();
      rec.continuous = true;
      rec.interimResults = true;
      rec.lang = navigator.language || "en-US";
      rec.onresult = (e: any) => {
        for (let i = e.resultIndex; i < e.results.length; i++) {
          const res = e.results[i];
          const text = res?.[0]?.transcript || "";
          if (res.isFinal) {
            handleStandbyResult(text);
          } else {
            handleStandbyHypothesis(text);
          }
        }
      };
      rec.onerror = () => {};
      rec.onend = () => {
        if (latestRef.current.standbyOn && !latestRef.current.calibrating) {
          restartTimerRef.current = window.setTimeout(startWebStandby, 500);
        }
      };
      rec.start();
      webStandbyRecRef.current = rec;
      setStandbyStatus('Standby · Say "Hello Lizmo"');
    } catch {
      setStandbyStatus("Mic standby unavailable");
    }
  }, [handleStandbyHypothesis, handleStandbyResult, stopWebStandby]);

  const startNativeStandby = useCallback(async () => {
    if (!latestRef.current.standbyOn || latestRef.current.calibrating) return;
    stopWebStandby();
    try {
      await invoke("start_standby_voice");
      restartFailuresRef.current = 0;
      setStandbyStatus(
        armedUntilRef.current > Date.now()
          ? "Active · Listening (6.5s)..."
          : 'Standby · Say "Hello Lizmo"'
      );
    } catch {
      startWebStandby();
    }
  }, [startWebStandby, stopWebStandby]);

  const stopAllStandby = useCallback(() => {
    if (restartTimerRef.current) {
      window.clearTimeout(restartTimerRef.current);
      restartTimerRef.current = null;
    }
    stopWebStandby();
    invoke("stop_standby_voice").catch(() => {});
  }, [stopWebStandby]);

  // Listen to WinRT standby events and manage continuous standby lifecycle
  useEffect(() => {
    const unHyp = listen<string>("voice://standby-hypothesis", (e) => {
      handleStandbyHypothesis(e.payload);
    });
    const unRes = listen<string>("voice://standby-result", (e) => {
      handleStandbyResult(e.payload);
    });
    const unEnd = listen<string>("voice://standby-ended", () => {
      if (!latestRef.current.standbyOn || latestRef.current.calibrating) return;
      restartFailuresRef.current += 1;
      const delay = Math.min(3000, 350 * restartFailuresRef.current);
      if (restartTimerRef.current) window.clearTimeout(restartTimerRef.current);
      restartTimerRef.current = window.setTimeout(() => {
        startNativeStandby();
      }, delay);
    });

    return () => {
      unHyp.then((f) => f());
      unRes.then((f) => f());
      unEnd.then((f) => f());
    };
  }, [handleStandbyHypothesis, handleStandbyResult, startNativeStandby]);

  useEffect(() => {
    if (standbyOn && !calibrating) {
      startNativeStandby();
    } else {
      stopAllStandby();
      if (!standbyOn) {
        clearArmedWindow(false);
        setStandbyStatus("Standby off");
      }
    }
    return () => {
      stopAllStandby();
    };
  }, [standbyOn, calibrating, clearArmedWindow, startNativeStandby, stopAllStandby]);

  const setStandbyOn = useCallback(
    (enabled: boolean) => {
      setStandbyOnState(enabled);
      localStorage.setItem("voice_standby", enabled ? "1" : "0");
      showFeedback(
        enabled ? 'Standby on · Say "Hello Lizmo"' : "Standby wake off",
        2400
      );
    },
    [showFeedback]
  );

  const toggleStandby = useCallback(() => {
    setStandbyOn(!standbyOn);
  }, [setStandbyOn, standbyOn]);

  const stop = useCallback(() => {
    setListening(false);
    clearArmedWindow(false);
    stopAudioMeter();
    invoke("cancel_voice_recognition").catch(() => {});
  }, [clearArmedWindow, stopAudioMeter]);

  // Manual push-to-talk (Alt+V / V / Mic button) with fallback
  const start = useCallback(async () => {
    if (listening || armedUntilRef.current > Date.now()) {
      stop();
      return;
    }

    stopAllStandby();
    setListening(true);
    setTranscript("");
    const activeThresh =
      calibratedThreshold ?? SENSITIVITY_CONFIG[sensitivity].threshold;
    const cfgLabel = calibrated
      ? "Calibrated"
      : SENSITIVITY_CONFIG[sensitivity].label;
    showFeedback(`Listening… [${cfgLabel}]`, 15000);
    startAudioMeter();

    try {
      const result = await invoke<string>("start_voice_recognition");
      stopAudioMeter();
      setListening(false);

      if (result && result.trim()) {
        const spoken = result.trim();
        const peak = maxVolumeRef.current;
        if (peak > 0 && peak < activeThresh) {
          showFeedback(
            `Too quiet for ${cfgLabel} threshold (${Math.round(activeThresh * 100)}%).`,
            3000
          );
          if (latestRef.current.standbyOn && !latestRef.current.calibrating) {
            startNativeStandby();
          }
          return;
        }
        const wakeExtract = extractWakeCommand(spoken, latestRef.current.wakeAliases);
        if (wakeExtract === "") {
          // User pressed mic & said only "Hello Lizmo": stay armed for 6.5s!
          if (latestRef.current.standbyOn) {
            startNativeStandby();
          }
          armCommandWindow();
          return;
        }
        executeSpokenCommand(wakeExtract ? wakeExtract : spoken);
      } else {
        showFeedback("No speech detected", 2000);
      }
    } catch {
      stopAudioMeter();
      setListening(false);
      const SpeechRec =
        (window as any).SpeechRecognition || (window as any).webkitSpeechRecognition;
      if (SpeechRec) {
        try {
          const rec = new SpeechRec();
          rec.lang = navigator.language || "en-US";
          rec.onstart = () => {
            setListening(true);
            startAudioMeter();
          };
          rec.onresult = (e: any) => {
            stopAudioMeter();
            setListening(false);
            const text = e.results?.[0]?.[0]?.transcript || "";
            if (text.trim()) executeSpokenCommand(text.trim());
          };
          rec.onerror = () => {
            stopAudioMeter();
            setListening(false);
            showFeedback("Microphone error", 2000);
          };
          rec.onend = () => {
            stopAudioMeter();
            setListening(false);
          };
          rec.start();
          return;
        } catch {
          showFeedback("Voice recognition error", 2500);
        }
      } else {
        showFeedback("Enable Windows Speech in Settings", 3000);
      }
    }

    if (latestRef.current.standbyOn && !latestRef.current.calibrating) {
      startNativeStandby();
    }
  }, [
    armCommandWindow,
    calibrated,
    calibratedThreshold,
    executeSpokenCommand,
    listening,
    sensitivity,
    showFeedback,
    startAudioMeter,
    startNativeStandby,
    stop,
    stopAllStandby,
    stopAudioMeter,
  ]);

  // Google-Assistant-style 3-phrase calibration sampler
  const recordCalibrationSample = useCallback(
    async (step: number): Promise<CalibrationSampleResult> => {
      stopAllStandby();
      await startAudioMeter();

      let heard = "";
      try {
        heard = (await invoke<string>("start_voice_recognition")) || "";
      } catch {
        const SpeechRec =
          (window as any).SpeechRecognition ||
          (window as any).webkitSpeechRecognition;
        if (SpeechRec) {
          heard = await new Promise<string>((resolve) => {
            let done = false;
            const finish = (txt: string) => {
              if (done) return;
              done = true;
              window.clearTimeout(guard);
              resolve(txt);
            };
            const guard = window.setTimeout(() => finish(""), 9000);
            try {
              const rec = new SpeechRec();
              rec.lang = navigator.language || "en-US";
              rec.onresult = (e: any) =>
                finish(e.results?.[0]?.[0]?.transcript || "");
              rec.onerror = () => finish("");
              rec.onend = () => finish("");
              rec.start();
            } catch {
              finish("");
            }
          });
        }
      }

      const samples = [...avgVolumeSamplesRef.current].sort((a, b) => a - b);
      const speechPeak = maxVolumeRef.current;
      const noiseFloor =
        samples.length >= 6 ? samples[Math.floor(samples.length * 0.2)] : 0.03;
      stopAudioMeter();

      const stepMeta = CALIBRATION_STEPS[step] ?? CALIBRATION_STEPS[0];
      const trimmed = heard.trim();
      if (!trimmed) {
        return {
          ok: false,
          heard: "",
          learned: [],
          noiseFloor,
          speechPeak,
          message: `Didn't hear ${stepMeta.prompt}. Speak clearly and try again.`,
        };
      }

      const acceptable = isCalibrationAcceptable(
        [trimmed],
        step,
        latestRef.current.wakeAliases
      );
      if (!acceptable) {
        return {
          ok: false,
          heard: trimmed,
          learned: [],
          noiseFloor,
          speechPeak,
          message: `Heard "${trimmed}" — try saying ${stepMeta.prompt} cleanly.`,
        };
      }

      const learned = extractLearnedAliases([trimmed], stepMeta.trailing);
      return {
        ok: true,
        heard: trimmed,
        learned,
        noiseFloor,
        speechPeak,
        message: `Captured "${trimmed}"`,
      };
    },
    [startAudioMeter, stopAllStandby, stopAudioMeter]
  );

  const finishCalibration = useCallback(
    (learnedAliases: string[], avgNoise: number, avgSpeech: number) => {
      const merged = new Set(
        DEFAULT_WAKE_ALIASES.split(",").map((s) => s.trim()).filter(Boolean)
      );
      for (const a of learnedAliases) {
        if (a.trim()) merged.add(a.trim());
      }
      const csv = Array.from(merged).join(",");
      setWakeAliasesState(csv);
      localStorage.setItem("voice_wake_aliases", csv);

      // Adaptive noise gate between ambient floor and natural speaking peak
      const rawThresh =
        avgSpeech > avgNoise && avgSpeech > 0
          ? avgNoise + (avgSpeech - avgNoise) * 0.28
          : avgSpeech > 0
            ? avgNoise + 0.05
            : 0.1;
      const clamped = Math.max(0.04, Math.min(0.32, rawThresh));
      const pct = Math.round(clamped * 100);
      setCalibratedThreshold(clamped);
      localStorage.setItem("voice_threshold_pct", String(pct));

      const recLevel: SensitivityLevel =
        clamped >= 0.22 ? "low" : clamped >= 0.1 ? "med" : "high";
      setSensitivityState(recLevel);
      localStorage.setItem("voice_sensitivity", recLevel);

      setCalibratedState(true);
      localStorage.setItem("voice_calibrated", "1");

      setStandbyOnState(true);
      localStorage.setItem("voice_standby", "1");
      showFeedback('Voice calibrated · Say "Hello Lizmo"', 3200);
    },
    [showFeedback]
  );

  const resetCalibration = useCallback(() => {
    localStorage.removeItem("voice_calibrated");
    localStorage.removeItem("voice_wake_aliases");
    localStorage.removeItem("voice_threshold_pct");
    setCalibratedState(false);
    setWakeAliasesState(DEFAULT_WAKE_ALIASES);
    setCalibratedThreshold(null);
    showFeedback("Voice calibration reset", 2400);
  }, [showFeedback]);

  useEffect(() => {
    return () => {
      if (armedTickRef.current) window.clearInterval(armedTickRef.current);
      if (restartTimerRef.current) window.clearTimeout(restartTimerRef.current);
      if (timerRef.current) window.clearTimeout(timerRef.current);
      stopAllStandby();
      stopAudioMeter();
    };
  }, [stopAllStandby, stopAudioMeter]);

  const activeThreshold =
    calibratedThreshold ?? SENSITIVITY_CONFIG[sensitivity].threshold;
  const thresholdPct = Math.round(activeThreshold * 100);
  const armed = armedRemainMs > 0;
  const mode: VoiceMode = calibrating
    ? "calibrating"
    : armed
      ? "armed"
      : listening
        ? "listening"
        : standbyOn
          ? "standby"
          : "off";

  return {
    listening: listening || armed,
    armed,
    armedRemainMs,
    standbyOn,
    standbyStatus,
    calibrated,
    wakeAliases,
    mode,
    transcript,
    feedback,
    sensitivity,
    audioLevel,
    thresholdPct,
    setSensitivity,
    cycleSensitivity,
    setStandbyOn,
    toggleStandby,
    recordCalibrationSample,
    finishCalibration,
    resetCalibration,
    start,
    stop,
    showFeedback,
  };
}
