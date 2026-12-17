use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Mutex;
use std::thread;
use std::time::Duration;
use tauri::{AppHandle, Emitter};
use windows::core::{AgileReference, Interface};
use windows::Foundation::{IAsyncInfo, TypedEventHandler};
use windows::Media::SpeechRecognition::*;
use windows::Win32::System::Com::{CoInitializeEx, COINIT_MULTITHREADED};

struct SendAsyncInfo(IAsyncInfo);
unsafe impl Send for SendAsyncInfo {}

static ACTIVE_OP: Mutex<Option<SendAsyncInfo>> = Mutex::new(None);
static STANDBY_ACTIVE: AtomicBool = AtomicBool::new(false);
static STANDBY_GEN: AtomicU64 = AtomicU64::new(0);
static STANDBY_SESSION: Mutex<Option<AgileReference<SpeechContinuousRecognitionSession>>> =
    Mutex::new(None);

fn cancel_standby_internal() {
    STANDBY_ACTIVE.store(false, Ordering::SeqCst);
    STANDBY_GEN.fetch_add(1, Ordering::SeqCst);
    if let Some(agile) = STANDBY_SESSION.lock().unwrap().take() {
        if let Ok(session) = agile.resolve() {
            let _ = session.CancelAsync().and_then(|op| op.get());
        }
    }
}

#[tauri::command]
pub async fn start_voice_recognition(app: AppHandle) -> Result<String, String> {
    cancel_standby_internal();
    cancel_voice_recognition();

    let app_clone = app.clone();
    tauri::async_runtime::spawn_blocking(move || -> Result<String, String> {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        }

        let recognizer = SpeechRecognizer::new()
            .map_err(|e| format!("Failed to create SpeechRecognizer: {e}"))?;

        let compile_res = recognizer
            .CompileConstraintsAsync()
            .map_err(|e| format!("CompileConstraintsAsync failed: {e}"))?
            .get()
            .map_err(|e| format!("Constraint compilation failed: {e}"))?;

        if compile_res.Status().map_err(|e| e.to_string())?
            != SpeechRecognitionResultStatus::Success
        {
            return Err("Speech recognition constraints failed to compile".to_string());
        }

        let app_hyp = app_clone.clone();
        let hyp_handler = TypedEventHandler::<
            SpeechRecognizer,
            SpeechRecognitionHypothesisGeneratedEventArgs,
        >::new(move |_, args| {
            if let Some(text) = args
                .as_ref()
                .and_then(|a| a.Hypothesis().ok())
                .and_then(|h| h.Text().ok())
            {
                let s = text.to_string();
                if !s.trim().is_empty() {
                    let _ = app_hyp.emit("voice://hypothesis", &s);
                }
            }
            Ok(())
        });
        let _ = recognizer.HypothesisGenerated(&hyp_handler);

        let rec_op = recognizer
            .RecognizeAsync()
            .map_err(|e| format!("RecognizeAsync failed: {e}"))?;

        if let Ok(info) = rec_op.cast::<IAsyncInfo>() {
            *ACTIVE_OP.lock().unwrap() = Some(SendAsyncInfo(info));
        }

        let _ = app_clone.emit("voice://status", "listening");

        let rec_res = match rec_op.get() {
            Ok(r) => r,
            Err(e) => {
                *ACTIVE_OP.lock().unwrap() = None;
                return Err(format!("Recognition aborted or failed: {e}"));
            }
        };

        *ACTIVE_OP.lock().unwrap() = None;

        let text = rec_res.Text().map(|h| h.to_string()).unwrap_or_default();
        let _ = app_clone.emit("voice://result", &text);
        Ok(text)
    })
    .await
    .map_err(|e| format!("Task join failed: {e}"))?
}

#[tauri::command]
pub fn cancel_voice_recognition() {
    if let Some(wrapped) = ACTIVE_OP.lock().unwrap().take() {
        let _ = wrapped.0.Cancel();
    }
}

#[tauri::command]
pub fn start_standby_voice(app: AppHandle) -> Result<(), String> {
    cancel_voice_recognition();
    cancel_standby_internal();

    let gen = STANDBY_GEN.fetch_add(1, Ordering::SeqCst) + 1;
    STANDBY_ACTIVE.store(true, Ordering::SeqCst);

    let (tx, rx) = std::sync::mpsc::channel::<Result<(), String>>();

    thread::spawn(move || {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        }

        let setup = (|| -> Result<(SpeechRecognizer, SpeechContinuousRecognitionSession), String> {
            let recognizer = SpeechRecognizer::new()
                .map_err(|e| format!("SpeechRecognizer unavailable: {e}"))?;

            let compile_res = recognizer
                .CompileConstraintsAsync()
                .map_err(|e| format!("CompileConstraintsAsync failed: {e}"))?
                .get()
                .map_err(|e| format!("Constraint compilation failed: {e}"))?;

            if compile_res.Status().map_err(|e| e.to_string())?
                != SpeechRecognitionResultStatus::Success
            {
                return Err("Speech recognition constraints failed to compile".to_string());
            }

            let session = recognizer
                .ContinuousRecognitionSession()
                .map_err(|e| format!("ContinuousRecognitionSession failed: {e}"))?;

            let agile = AgileReference::new(&session)
                .map_err(|e| format!("AgileReference failed: {e}"))?;
            *STANDBY_SESSION.lock().unwrap() = Some(agile);

            let app_hyp = app.clone();
            let hyp_handler = TypedEventHandler::<
                SpeechRecognizer,
                SpeechRecognitionHypothesisGeneratedEventArgs,
            >::new(move |_, args| {
                if !STANDBY_ACTIVE.load(Ordering::SeqCst) {
                    return Ok(());
                }
                if let Some(text) = args
                    .as_ref()
                    .and_then(|a| a.Hypothesis().ok())
                    .and_then(|h| h.Text().ok())
                {
                    let s = text.to_string();
                    if !s.trim().is_empty() {
                        let _ = app_hyp.emit("voice://standby-hypothesis", &s);
                    }
                }
                Ok(())
            });
            let _ = recognizer.HypothesisGenerated(&hyp_handler);

            let app_res = app.clone();
            let res_handler = TypedEventHandler::<
                SpeechContinuousRecognitionSession,
                SpeechContinuousRecognitionResultGeneratedEventArgs,
            >::new(move |_, args| {
                if !STANDBY_ACTIVE.load(Ordering::SeqCst) {
                    return Ok(());
                }
                if let Some(text) = args
                    .as_ref()
                    .and_then(|a| a.Result().ok())
                    .and_then(|r| r.Text().ok())
                {
                    let s = text.to_string();
                    if !s.trim().is_empty() {
                        let _ = app_res.emit("voice://standby-result", &s);
                    }
                }
                Ok(())
            });
            let _ = session.ResultGenerated(&res_handler);

            let app_done = app.clone();
            let done_handler = TypedEventHandler::<
                SpeechContinuousRecognitionSession,
                SpeechContinuousRecognitionCompletedEventArgs,
            >::new(move |_, args| {
                let status_str = args
                    .as_ref()
                    .and_then(|a| a.Status().ok())
                    .map(|s| format!("{s:?}"))
                    .unwrap_or_else(|| "Unknown".to_string());
                if STANDBY_ACTIVE.load(Ordering::SeqCst)
                    && STANDBY_GEN.load(Ordering::SeqCst) == gen
                {
                    let _ = app_done.emit("voice://standby-ended", &status_str);
                }
                Ok(())
            });
            let _ = session.Completed(&done_handler);

            session
                .StartAsync()
                .map_err(|e| format!("Continuous session StartAsync failed: {e}"))?
                .get()
                .map_err(|e| format!("Continuous session failed to start: {e}"))?;

            Ok((recognizer, session))
        })();

        match setup {
            Ok((_recognizer, _session)) => {
                let _ = tx.send(Ok(()));
                while STANDBY_ACTIVE.load(Ordering::SeqCst)
                    && STANDBY_GEN.load(Ordering::SeqCst) == gen
                {
                    thread::sleep(Duration::from_millis(250));
                }
            }
            Err(err) => {
                *STANDBY_SESSION.lock().unwrap() = None;
                STANDBY_ACTIVE.store(false, Ordering::SeqCst);
                let _ = tx.send(Err(err));
            }
        }
    });

    rx.recv()
        .map_err(|_| "Voice standby thread failed to initialize".to_string())?
}

#[tauri::command]
pub fn stop_standby_voice() {
    cancel_standby_internal();
}
