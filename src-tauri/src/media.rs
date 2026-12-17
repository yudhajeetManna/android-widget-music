use base64::Engine;
use serde::Serialize;
use std::{thread, time::Duration};
use tauri::{AppHandle, Emitter};
use windows::Media::Control::*;
use windows::Media::MediaPlaybackAutoRepeatMode;
use windows::Storage::Streams::DataReader;
use windows::Win32::Foundation::BOOL;
use windows::Win32::Media::Audio::Endpoints::IAudioEndpointVolume;
use windows::Win32::Media::Audio::{eMultimedia, eRender, IMMDeviceEnumerator, MMDeviceEnumerator};
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CLSCTX_ALL, COINIT_MULTITHREADED};

#[derive(Serialize, Clone, Default, PartialEq)]
pub struct Track {
    pub title: String,
    pub artist: String,
    pub album: String,
    pub app: String,
    pub playing: bool,
    pub position_ms: i64,
    pub duration_ms: i64,
    pub art: Option<String>,
}

fn session() -> Option<GlobalSystemMediaTransportControlsSession> {
    GlobalSystemMediaTransportControlsSessionManager::RequestAsync()
        .ok()?
        .get()
        .ok()?
        .GetCurrentSession()
        .ok()
}

fn read_art(p: &GlobalSystemMediaTransportControlsSessionMediaProperties) -> Option<String> {
    let stream = p.Thumbnail().ok()?.OpenReadAsync().ok()?.get().ok()?;
    let size = stream.Size().ok()? as u32;
    let reader = DataReader::CreateDataReader(&stream).ok()?;
    reader.LoadAsync(size).ok()?.get().ok()?;
    let mut buf = vec![0u8; size as usize];
    reader.ReadBytes(&mut buf).ok()?;
    Some(format!(
        "data:image/jpeg;base64,{}",
        base64::engine::general_purpose::STANDARD.encode(buf)
    ))
}

pub fn start(app: AppHandle) {
    thread::spawn(move || {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        }
        let mut last = Track::default();
        let mut last_key = String::new();
        loop {
            thread::sleep(Duration::from_millis(500));
            let Some(s) = session() else {
                if last != Track::default() {
                    last = Track::default();
                    last_key.clear();
                    let _ = app.emit("media://update", &last);
                }
                continue;
            };
            let Ok(props) = s.TryGetMediaPropertiesAsync().and_then(|o| o.get()) else {
                continue;
            };
            let (Ok(tl), Ok(pb)) = (s.GetTimelineProperties(), s.GetPlaybackInfo()) else {
                continue;
            };

            let title = props.Title().map(|h| h.to_string()).unwrap_or_default();
            let artist = props.Artist().map(|h| h.to_string()).unwrap_or_default();
            let key = format!("{title}|{artist}");

            let mut t = Track {
                title,
                artist,
                album: props.AlbumTitle().map(|h| h.to_string()).unwrap_or_default(),
                app: s.SourceAppUserModelId().map(|h| h.to_string()).unwrap_or_default(),
                playing: pb.PlaybackStatus().ok()
                    == Some(GlobalSystemMediaTransportControlsSessionPlaybackStatus::Playing),
                position_ms: tl.Position().map(|d| d.Duration / 10_000).unwrap_or(0),
                duration_ms: match (tl.EndTime(), tl.StartTime()) {
                    (Ok(e), Ok(b)) => (e.Duration - b.Duration) / 10_000,
                    _ => 0,
                },
                art: None,
            };

            if key != last_key {
                t.art = read_art(&props);
                last_key = key;
            } else {
                t.art = last.art.clone();
            }

            let drift = (t.position_ms - last.position_ms).abs();
            let changed = t.title != last.title
                || t.artist != last.artist
                || t.playing != last.playing
                || t.duration_ms != last.duration_ms
                || (t.playing && drift > 2000)
                || (!t.playing && drift > 300);
            if changed {
                let _ = app.emit("media://update", &t);
                last = t;
            }
        }
    });
}

fn with_endpoint_volume<T, F: FnOnce(&IAudioEndpointVolume) -> Result<T, String>>(
    f: F,
) -> Result<T, String> {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let enumerator: IMMDeviceEnumerator =
            CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)
                .map_err(|e| format!("IMMDeviceEnumerator failed: {e}"))?;
        let device = enumerator
            .GetDefaultAudioEndpoint(eRender, eMultimedia)
            .map_err(|e| format!("GetDefaultAudioEndpoint failed: {e}"))?;
        let endpoint: IAudioEndpointVolume = device
            .Activate(CLSCTX_ALL, None)
            .map_err(|e| format!("IAudioEndpointVolume activate failed: {e}"))?;
        f(&endpoint)
    }
}

#[tauri::command]
pub fn media_cmd(action: String, value: Option<i64>) -> Result<String, String> {
    match action.as_str() {
        "vol_up" => with_endpoint_volume(|ep| unsafe {
            let cur = ep.GetMasterVolumeLevelScalar().map_err(|e| e.to_string())?;
            let next = (cur + 0.08).clamp(0.0, 1.0);
            ep.SetMasterVolumeLevelScalar(next, std::ptr::null())
                .map_err(|e| e.to_string())?;
            Ok(format!("Volume {}%", (next * 100.0).round() as i32))
        }),
        "vol_down" => with_endpoint_volume(|ep| unsafe {
            let cur = ep.GetMasterVolumeLevelScalar().map_err(|e| e.to_string())?;
            let next = (cur - 0.08).clamp(0.0, 1.0);
            ep.SetMasterVolumeLevelScalar(next, std::ptr::null())
                .map_err(|e| e.to_string())?;
            Ok(format!("Volume {}%", (next * 100.0).round() as i32))
        }),
        "vol_set" => {
            let pct = value.unwrap_or(50).clamp(0, 100) as f32 / 100.0;
            with_endpoint_volume(|ep| unsafe {
                ep.SetMasterVolumeLevelScalar(pct, std::ptr::null())
                    .map_err(|e| e.to_string())?;
                if pct > 0.0 {
                    let _ = ep.SetMute(BOOL(0), std::ptr::null());
                }
                Ok(format!("Volume {}%", (pct * 100.0).round() as i32))
            })
        }
        "vol_mute" => with_endpoint_volume(|ep| unsafe {
            ep.SetMute(BOOL(1), std::ptr::null()).map_err(|e| e.to_string())?;
            Ok("Muted".to_string())
        }),
        "vol_unmute" => with_endpoint_volume(|ep| unsafe {
            ep.SetMute(BOOL(0), std::ptr::null()).map_err(|e| e.to_string())?;
            Ok("Unmuted".to_string())
        }),
        "vol_get" => with_endpoint_volume(|ep| unsafe {
            let cur = ep.GetMasterVolumeLevelScalar().map_err(|e| e.to_string())?;
            let muted = ep.GetMute().map(|b| b.as_bool()).unwrap_or(false);
            if muted {
                Ok("Volume muted".to_string())
            } else {
                Ok(format!("Volume {}%", (cur * 100.0).round() as i32))
            }
        }),
        _ => {
            let Some(s) = session() else {
                return Err("No active media session".to_string());
            };
            match action.as_str() {
                "play" => {
                    let _ = s.TryPlayAsync();
                    Ok("Playing".to_string())
                }
                "pause" => {
                    let _ = s.TryPauseAsync();
                    Ok("Paused".to_string())
                }
                "toggle" => {
                    let _ = s.TryTogglePlayPauseAsync();
                    Ok("Toggled".to_string())
                }
                "next" => {
                    let _ = s.TrySkipNextAsync();
                    Ok("Next".to_string())
                }
                "prev" => {
                    let _ = s.TrySkipPreviousAsync();
                    Ok("Previous".to_string())
                }
                "stop" => {
                    let _ = s.TryStopAsync();
                    Ok("Stopped".to_string())
                }
                "restart" => {
                    let _ = s.TryChangePlaybackPositionAsync(0);
                    Ok("Restart".to_string())
                }
                "seek_rel" => {
                    let delta_ms = value.unwrap_or(0);
                    let tl = s.GetTimelineProperties().map_err(|e| e.to_string())?;
                    let cur_ticks = tl.Position().map(|d| d.Duration).unwrap_or(0);
                    let start_ticks = tl.StartTime().map(|d| d.Duration).unwrap_or(0);
                    let end_ticks = tl.EndTime().map(|d| d.Duration).unwrap_or(i64::MAX / 2);
                    let mut target = (cur_ticks + delta_ms * 10_000).max(start_ticks);
                    if end_ticks > start_ticks {
                        target = target.min(end_ticks);
                    }
                    let _ = s.TryChangePlaybackPositionAsync(target);
                    Ok(if delta_ms >= 0 {
                        format!("+{}s", delta_ms / 1000)
                    } else {
                        format!("-{}s", (-delta_ms) / 1000)
                    })
                }
                "seek_abs" => {
                    let pos_ms = value.unwrap_or(0).max(0);
                    let _ = s.TryChangePlaybackPositionAsync(pos_ms * 10_000);
                    let secs = pos_ms / 1000;
                    Ok(format!("Seek {}:{:02}", secs / 60, secs % 60))
                }
                "shuffle_on" => {
                    let _ = s.TryChangeShuffleActiveAsync(true);
                    Ok("Shuffle on".to_string())
                }
                "shuffle_off" => {
                    let _ = s.TryChangeShuffleActiveAsync(false);
                    Ok("Shuffle off".to_string())
                }
                "shuffle_toggle" => {
                    let cur = s
                        .GetPlaybackInfo()
                        .ok()
                        .and_then(|pb| pb.IsShuffleActive().ok())
                        .and_then(|r| r.Value().ok())
                        .unwrap_or(false);
                    let next = !cur;
                    let _ = s.TryChangeShuffleActiveAsync(next);
                    Ok(if next { "Shuffle on" } else { "Shuffle off" }.to_string())
                }
                "repeat_one" => {
                    let _ = s.TryChangeAutoRepeatModeAsync(MediaPlaybackAutoRepeatMode::Track);
                    Ok("Repeat track".to_string())
                }
                "repeat_all" => {
                    let _ = s.TryChangeAutoRepeatModeAsync(MediaPlaybackAutoRepeatMode::List);
                    Ok("Repeat all".to_string())
                }
                "repeat_off" => {
                    let _ = s.TryChangeAutoRepeatModeAsync(MediaPlaybackAutoRepeatMode::None);
                    Ok("Repeat off".to_string())
                }
                _ => Ok(String::new()),
            }
        }
    }
}
