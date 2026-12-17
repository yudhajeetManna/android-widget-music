use base64::Engine;
use serde::Serialize;
use std::sync::Mutex;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tauri::{AppHandle, Emitter};
use windows::Media::Control::*;
use windows::Media::MediaPlaybackAutoRepeatMode;
use windows::Storage::Streams::DataReader;
use windows::Win32::Foundation::BOOL;
use windows::Win32::Media::Audio::Endpoints::IAudioEndpointVolume;
use windows::Win32::Media::Audio::{eMultimedia, eRender, IMMDeviceEnumerator, MMDeviceEnumerator};
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CLSCTX_ALL, COINIT_MULTITHREADED};

const FILETIME_UNIX_EPOCH_TICKS: i64 = 116_444_736_000_000_000;

#[derive(Serialize, Clone, PartialEq)]
pub struct Track {
    pub title: String,
    pub artist: String,
    pub album: String,
    pub app: String,
    pub playing: bool,
    pub position_ms: i64,
    pub duration_ms: i64,
    pub rate: f64,
    pub art: Option<String>,
}

impl Default for Track {
    fn default() -> Self {
        Self {
            title: String::new(),
            artist: String::new(),
            album: String::new(),
            app: String::new(),
            playing: false,
            position_ms: 0,
            duration_ms: 0,
            rate: 1.0,
            art: None,
        }
    }
}

struct TimelineAnchor {
    key: String,
    playing: bool,
    raw_pos_ticks: i64,
    updated_ticks: i64,
    anchor_pos_ms: i64,
    anchor_at: Instant,
    rate: f64,
    duration_ms: i64,
}

static ART_CACHE: Mutex<(String, Option<String>)> = Mutex::new((String::new(), None));
static ANCHOR: Mutex<Option<TimelineAnchor>> = Mutex::new(None);

fn now_filetime_ticks() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| (d.as_nanos() / 100) as i64 + FILETIME_UNIX_EPOCH_TICKS)
        .unwrap_or(0)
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

fn clamp_pos(pos_ms: i64, duration_ms: i64) -> i64 {
    if duration_ms > 0 {
        pos_ms.clamp(0, duration_ms)
    } else {
        pos_ms.max(0)
    }
}

/// Computes live playback position from SMTC without counting paused wall-clock time or stale timestamps.
fn resolve_live_position(
    key: &str,
    playing: bool,
    raw_pos_ticks: i64,
    updated_ticks: i64,
    rate: f64,
    duration_ms: i64,
) -> i64 {
    let now = Instant::now();
    let now_ft = now_filetime_ticks();
    let raw_pos_ms = (raw_pos_ticks / 10_000).max(0);
    let updated_age_ms = if updated_ticks > FILETIME_UNIX_EPOCH_TICKS && now_ft >= updated_ticks {
        Some((now_ft - updated_ticks) / 10_000)
    } else {
        None
    };

    let mut lock = ANCHOR.lock().unwrap();
    if let Some(a) = lock.as_mut() {
        let same_track = a.key == key;
        let same_snapshot = same_track
            && a.raw_pos_ticks == raw_pos_ticks
            && a.updated_ticks == updated_ticks;

        if same_snapshot {
            if !playing {
                if a.playing {
                    // Transition playing -> paused with stale raw_pos: freeze extrapolated clock at pause instant
                    let elapsed = a.anchor_at.elapsed().as_millis() as i64;
                    a.anchor_pos_ms = clamp_pos(
                        a.anchor_pos_ms + (elapsed as f64 * a.rate).round() as i64,
                        duration_ms,
                    );
                    a.anchor_at = now;
                    a.playing = false;
                }
                return clamp_pos(a.anchor_pos_ms, duration_ms);
            }
            if !a.playing {
                // Transition paused -> playing with stale LastUpdatedTime: resume cleanly from paused position
                a.playing = true;
                a.anchor_at = now;
                a.rate = rate;
                a.duration_ms = duration_ms;
                return clamp_pos(a.anchor_pos_ms, duration_ms);
            }
            // Playing steadily on same snapshot: advance monotonically from Instant
            let elapsed = a.anchor_at.elapsed().as_millis() as i64;
            let live = clamp_pos(
                a.anchor_pos_ms + (elapsed as f64 * a.rate).round() as i64,
                duration_ms,
            );
            a.rate = rate;
            a.duration_ms = duration_ms;
            return live;
        }

        // Snapshot changed (track change, play/pause with fresh position, seek, or heartbeat)
        let mut init_pos = raw_pos_ms;
        if playing {
            if let Some(age) = updated_age_ms {
                let is_fresh_resume = same_track && !a.playing;
                let max_trust = if !same_track || is_fresh_resume { 2500 } else { 300_000 };
                if (0..=max_trust).contains(&age) {
                    init_pos += (age as f64 * rate).round() as i64;
                }
            }
        }
        let clamped = clamp_pos(init_pos, duration_ms);
        *a = TimelineAnchor {
            key: key.to_string(),
            playing,
            raw_pos_ticks,
            updated_ticks,
            anchor_pos_ms: clamped,
            anchor_at: now,
            rate,
            duration_ms,
        };
        return clamped;
    }

    // First snapshot ever seen on attach
    let mut init_pos = raw_pos_ms;
    if playing {
        if let Some(age) = updated_age_ms {
            let max_trust = if duration_ms > 0 { duration_ms } else { 300_000 };
            if (0..=max_trust).contains(&age) {
                init_pos += (age as f64 * rate).round() as i64;
            }
        }
    }
    let clamped = clamp_pos(init_pos, duration_ms);
    *lock = Some(TimelineAnchor {
        key: key.to_string(),
        playing,
        raw_pos_ticks,
        updated_ticks,
        anchor_pos_ms: clamped,
        anchor_at: now,
        rate,
        duration_ms,
    });
    clamped
}

fn snapshot_session(s: &GlobalSystemMediaTransportControlsSession) -> Option<Track> {
    let props = s.TryGetMediaPropertiesAsync().and_then(|o| o.get()).ok()?;
    let (tl, pb) = (s.GetTimelineProperties().ok()?, s.GetPlaybackInfo().ok()?);

    let title = props.Title().map(|h| h.to_string()).unwrap_or_default();
    let artist = props.Artist().map(|h| h.to_string()).unwrap_or_default();
    let key = format!("{title}|{artist}");

    let start_ticks = tl.StartTime().map(|d| d.Duration).unwrap_or(0);
    let end_ticks = tl.EndTime().map(|d| d.Duration).unwrap_or(0);
    let duration_ms = if end_ticks > start_ticks {
        (end_ticks - start_ticks) / 10_000
    } else {
        0
    };

    let playing = pb.PlaybackStatus().ok()
        == Some(GlobalSystemMediaTransportControlsSessionPlaybackStatus::Playing);
    let rate = pb
        .PlaybackRate()
        .ok()
        .and_then(|r| r.Value().ok())
        .filter(|r| r.is_finite() && *r > 0.0 && *r <= 4.0)
        .unwrap_or(1.0);

    let raw_pos_ticks = tl
        .Position()
        .map(|d| (d.Duration - start_ticks).max(0))
        .unwrap_or(0);
    let updated_ticks = tl.LastUpdatedTime().map(|d| d.UniversalTime).unwrap_or(0);
    let position_ms =
        resolve_live_position(&key, playing, raw_pos_ticks, updated_ticks, rate, duration_ms);

    let art = {
        let mut cache = ART_CACHE.lock().unwrap();
        if cache.0 == key {
            cache.1.clone()
        } else {
            let loaded = read_art(&props);
            *cache = (key, loaded.clone());
            loaded
        }
    };

    Some(Track {
        title,
        artist,
        album: props.AlbumTitle().map(|h| h.to_string()).unwrap_or_default(),
        app: s.SourceAppUserModelId().map(|h| h.to_string()).unwrap_or_default(),
        playing,
        position_ms,
        duration_ms,
        rate,
        art,
    })
}

pub fn start(app: AppHandle) {
    thread::spawn(move || {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        }
        let mut last = Track::default();
        let mut last_emit_at = Instant::now();
        loop {
            thread::sleep(Duration::from_millis(200));
            let Some(s) = session() else {
                if !last.title.is_empty() {
                    *ANCHOR.lock().unwrap() = None;
                    last = Track::default();
                    last_emit_at = Instant::now();
                    let _ = app.emit("media://update", &last);
                }
                continue;
            };
            let Some(t) = snapshot_session(&s) else {
                continue;
            };

            let elapsed_ms = last_emit_at.elapsed().as_millis() as i64;
            let expected_ms = if last.playing {
                last.position_ms + (elapsed_ms as f64 * last.rate).round() as i64
            } else {
                last.position_ms
            };
            let drift = (t.position_ms - expected_ms).abs();
            let changed = t.title != last.title
                || t.artist != last.artist
                || t.playing != last.playing
                || t.duration_ms != last.duration_ms
                || (t.rate - last.rate).abs() > 0.01
                || (t.playing && (drift > 350 || elapsed_ms > 5000))
                || (!t.playing && drift > 150);

            if changed {
                let _ = app.emit("media://update", &t);
                last = t;
                last_emit_at = Instant::now();
            }
        }
    });
}

#[tauri::command]
pub fn get_media_state() -> Track {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
    session().and_then(|s| snapshot_session(&s)).unwrap_or_default()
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
            let start_ticks = s
                .GetTimelineProperties()
                .ok()
                .and_then(|tl| tl.StartTime().ok())
                .map(|d| d.Duration)
                .unwrap_or(0);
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
                    let _ = s.TryChangePlaybackPositionAsync(start_ticks);
                    if let Some(a) = ANCHOR.lock().unwrap().as_mut() {
                        a.anchor_pos_ms = 0;
                        a.anchor_at = Instant::now();
                    }
                    Ok("Restart".to_string())
                }
                "seek_rel" => {
                    let delta_ms = value.unwrap_or(0);
                    let current = snapshot_session(&s);
                    let cur_ms = current.as_ref().map(|t| t.position_ms).unwrap_or(0);
                    let dur_ms = current.as_ref().map(|t| t.duration_ms).unwrap_or(0);
                    let next_ms = clamp_pos(cur_ms + delta_ms, dur_ms);
                    let _ = s.TryChangePlaybackPositionAsync(start_ticks + next_ms * 10_000);
                    if let Some(a) = ANCHOR.lock().unwrap().as_mut() {
                        a.anchor_pos_ms = next_ms;
                        a.anchor_at = Instant::now();
                    }
                    Ok(if delta_ms >= 0 {
                        format!("+{}s", delta_ms / 1000)
                    } else {
                        format!("-{}s", (-delta_ms) / 1000)
                    })
                }
                "seek_abs" => {
                    let pos_ms = value.unwrap_or(0).max(0);
                    let _ = s.TryChangePlaybackPositionAsync(start_ticks + pos_ms * 10_000);
                    if let Some(a) = ANCHOR.lock().unwrap().as_mut() {
                        a.anchor_pos_ms = pos_ms;
                        a.anchor_at = Instant::now();
                    }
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
