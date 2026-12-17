import { useState } from "react";
import { CalibrationSampleResult } from "./hooks/useVoice";
import { CALIBRATION_STEPS } from "./lib/voiceLogic";

type Props = {
  calibrated: boolean;
  standbyOn: boolean;
  standbyStatus: string;
  audioLevel: number;
  thresholdPct: number;
  onToggleStandby: () => void;
  onRecordSample: (step: number) => Promise<CalibrationSampleResult>;
  onFinishCalibration: (
    learnedAliases: string[],
    avgNoise: number,
    avgSpeech: number
  ) => void;
  onResetCalibration: () => void;
  onClose: () => void;
};

/**
 * 3-phrase Google-Assistant-style voice calibration & standby wake panel inside the Windows island.
 */
export default function VoiceCalibrate({
  calibrated,
  standbyOn,
  standbyStatus,
  audioLevel,
  thresholdPct,
  onToggleStandby,
  onRecordSample,
  onFinishCalibration,
  onResetCalibration,
  onClose,
}: Props) {
  const [step, setStep] = useState(0);
  const [recording, setRecording] = useState(false);
  const [done, setDone] = useState(false);
  const [status, setStatus] = useState(
    calibrated
      ? "Calibrated. Re-run the 3 phrases anytime to update your voice gate."
      : 'Say each phrase clearly so Lizmo wakes on "Hello Lizmo" for 6.5s.'
  );
  const [learned, setLearned] = useState<string[]>([]);
  const [noiseList, setNoiseList] = useState<number[]>([]);
  const [speechList, setSpeechList] = useState<number[]>([]);

  const cur = CALIBRATION_STEPS[step] ?? CALIBRATION_STEPS[0];

  const handleRecord = async () => {
    if (recording) return;
    setRecording(true);
    setStatus(`Listening for ${cur.prompt}…`);

    const res = await onRecordSample(step);
    setRecording(false);

    if (!res.ok) {
      setStatus(res.message);
      return;
    }

    const nextLearned = Array.from(new Set([...learned, ...res.learned]));
    const nextNoise = [...noiseList, res.noiseFloor];
    const nextSpeech = [...speechList, res.speechPeak];

    setLearned(nextLearned);
    setNoiseList(nextNoise);
    setSpeechList(nextSpeech);

    if (step + 1 < CALIBRATION_STEPS.length) {
      const nextStep = step + 1;
      setStep(nextStep);
      setStatus(`${res.message} · Now say ${CALIBRATION_STEPS[nextStep].prompt}`);
    } else {
      const avgNoise = nextNoise.reduce((a, b) => a + b, 0) / nextNoise.length;
      const avgSpeech = nextSpeech.reduce((a, b) => a + b, 0) / nextSpeech.length;
      onFinishCalibration(nextLearned, avgNoise, avgSpeech);
      setDone(true);
      setStatus(
        'Calibration complete! Say "Hello Lizmo" anytime to wake for 6.5 seconds.'
      );
    }
  };

  const handleReset = () => {
    onResetCalibration();
    setStep(0);
    setDone(false);
    setLearned([]);
    setNoiseList([]);
    setSpeechList([]);
    setStatus('Reset. Tap Record Phrase and say "Hello Lizmo".');
  };

  return (
    <div className="cal-panel">
      <div className="cal-head">
        <div>
          <div className="cal-title">Voice Assistant & Calibration</div>
          <div className="cal-sub">{standbyStatus}</div>
        </div>
        <button type="button" className="cal-close" onClick={onClose} title="Close">
          ✕
        </button>
      </div>

      <div className="cal-toggle-row">
        <div>
          <b>Standby Wake ("Hello Lizmo")</b>
          <span>Activates for 6.5s on wake, then auto-sleeps if quiet</span>
        </div>
        <button
          type="button"
          className={`cal-switch ${standbyOn ? "on" : ""}`}
          onClick={onToggleStandby}
        >
          {standbyOn ? "ON" : "OFF"}
        </button>
      </div>

      <div className="cal-steps">
        {CALIBRATION_STEPS.map((_, idx) => {
          const state =
            done || idx < step ? "done" : idx === step ? "active" : "idle";
          return (
            <div key={idx} className={`cal-step ${state}`}>
              <span>{done || idx < step ? "✓" : idx + 1}</span>
            </div>
          );
        })}
      </div>

      <div className="cal-prompt-box">
        <div className="cal-step-kicker">
          {done ? "CALIBRATION READY" : `PHRASE ${step + 1} OF ${CALIBRATION_STEPS.length}`}
        </div>
        <div className="cal-prompt">{done ? '"Hello Lizmo" Active' : cur.prompt}</div>
        <div className="cal-hint">
          {done
            ? `Noise gate calibrated (${thresholdPct}%) · ${learned.length || 1} wake pattern(s) saved`
            : cur.hint}
        </div>
      </div>

      <div className="audio-meter-bar" title={`Mic Level: ${audioLevel}% (Gate: ${thresholdPct}%)`}>
        <div className="audio-meter-fill" style={{ width: `${Math.min(100, audioLevel)}%` }} />
        <div className="audio-meter-marker" style={{ left: `${thresholdPct}%` }} />
      </div>

      <div className="cal-status">{status}</div>

      <div className="cal-actions">
        {!done ? (
          <button
            type="button"
            className={`cal-primary ${recording ? "rec" : ""}`}
            onClick={handleRecord}
            disabled={recording}
          >
            {recording ? "Listening…" : `Record Phrase ${step + 1}/3`}
          </button>
        ) : (
          <button type="button" className="cal-primary" onClick={onClose}>
            Done
          </button>
        )}
        <button
          type="button"
          className="cal-secondary"
          onClick={handleReset}
          disabled={recording}
        >
          {calibrated || done ? "Reset" : "Restart"}
        </button>
      </div>
    </div>
  );
}
