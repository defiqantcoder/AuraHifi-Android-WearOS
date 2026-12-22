//! VibePlay modular spatial audio & EQ DSP engine (`libvibeplay_spatial_addon.so`).
//!
//! Processing chain order (when enabled):
//! `10-Band PEQ / AutoEQ (f64)` -> `BS2B Crossfeed (f64)` -> `SADIE D1 SOFA HRTF (32-tap FIR)`.
//!
//! When all stages are disabled, `process_interleaved_f32` is strictly bit-transparent (no-op).
//! All JNI handles are stored in a `Mutex<HashMap<i64, SpatialEngine>>` registry so invalid or
//! already-destroyed handles can never cause use-after-free or double-free undefined behavior.

pub mod bs2b_crossfeed;
pub mod jni_ffi;
pub mod peq_biquad;
pub mod sofa_hrtf;

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Mutex, OnceLock};

use bs2b_crossfeed::{Bs2bCrossfeedProcessor, Bs2bPreset};
use jni_ffi::{
    copy_boolean_array, copy_byte_array, copy_double_array, copy_int_array, new_java_string,
    read_java_string, with_float_array_mut, JBoolean, JBooleanArray, JByteArray, JClass, JDouble,
    JDoubleArray, JFloat, JFloatArray, JInt, JIntArray, JLong, JString, JniEnv, JNI_FALSE,
    JNI_TRUE,
};
use peq_biquad::{
    builtin_autoeq_preset, parse_autoeq_parametric_txt, ParametricEqProcessor, PeqBand,
    PeqFilterType, MAX_PEQ_BANDS,
};
use sofa_hrtf::{parse_sofa_bytes, SofaHrtfRenderer};

/// Maximum accepted custom `.sofa` descriptor/file size over JNI (4 MiB) to bound memory usage.
const MAX_SOFA_BYTES: usize = 4 * 1024 * 1024;
/// Maximum accepted interleaved samples per single JNI `processInterleavedF32` call.
const MAX_PROCESS_SAMPLES: usize = 1024 * 1024;

/// Combined modular DSP engine for a single audio playback session.
pub struct SpatialEngine {
    sample_rate_hz: u32,
    peq: ParametricEqProcessor,
    bs2b: Bs2bCrossfeedProcessor,
    hrtf: SofaHrtfRenderer,
}

impl SpatialEngine {
    pub fn new(sample_rate_hz: u32) -> Self {
        let clamped = sample_rate_hz.clamp(8_000, 384_000);
        Self {
            sample_rate_hz: clamped,
            peq: ParametricEqProcessor::new(clamped),
            bs2b: Bs2bCrossfeedProcessor::new(clamped, Bs2bPreset::Default, false),
            hrtf: SofaHrtfRenderer::new(clamped, 30.0, 12.0, 2.4),
        }
    }

    pub fn configure(&mut self, sample_rate_hz: u32) {
        let clamped = sample_rate_hz.clamp(8_000, 384_000);
        if self.sample_rate_hz != clamped {
            self.sample_rate_hz = clamped;
            self.peq.set_sample_rate(clamped);
            self.bs2b.set_sample_rate(clamped);
            self.hrtf.set_sample_rate(clamped);
        }
    }

    pub fn reset(&mut self) {
        self.peq.clear();
        self.bs2b.clear();
        self.hrtf.clear();
    }

    pub fn is_any_enabled(&self) -> bool {
        self.peq.is_enabled() || self.bs2b.is_enabled() || self.hrtf.is_enabled()
    }

    pub fn set_bs2b(&mut self, enabled: bool, preset_id: i32) {
        self.bs2b.set_preset(Bs2bPreset::from_id(preset_id));
        self.bs2b.set_enabled(enabled);
    }

    pub fn set_sofa_hrtf(
        &mut self,
        enabled: bool,
        room_radius_meters: f32,
        azimuth_deg: f32,
        elevation_deg: f32,
    ) {
        self.hrtf
            .set_listener_geometry(azimuth_deg, elevation_deg, room_radius_meters);
        self.hrtf.set_enabled(enabled);
    }

    pub fn load_sofa_bytes(&mut self, bytes: &[u8], profile_name: &str) -> Result<String, String> {
        let meta = parse_sofa_bytes(bytes, profile_name, profile_name)?;
        let resolved_name = meta.profile_name.clone();
        self.hrtf.set_sofa_profile(meta);
        Ok(resolved_name)
    }

    pub fn set_peq(
        &mut self,
        enabled: bool,
        preamp_db: f64,
        freqs: &[f64],
        gains_db: &[f64],
        q_factors: &[f64],
        filter_types: &[i32],
        band_enabled: &[bool],
    ) {
        let count = freqs
            .len()
            .min(gains_db.len())
            .min(q_factors.len())
            .min(filter_types.len())
            .min(band_enabled.len())
            .min(MAX_PEQ_BANDS);
        let mut bands = Vec::with_capacity(count);
        for i in 0..count {
            bands.push(PeqBand {
                id: format!("b{}", i + 1),
                frequency_hz: freqs[i],
                gain_db: gains_db[i],
                q_factor: q_factors[i],
                filter_type: PeqFilterType::from_id(filter_types[i]),
                enabled: band_enabled[i],
            });
        }
        self.peq.set_active_preset_name(None);
        self.peq
            .configure(enabled, preamp_db, &bands, self.sample_rate_hz);
    }

    pub fn load_builtin_autoeq(&mut self, profile_name: &str) -> Result<String, String> {
        let preset = builtin_autoeq_preset(profile_name)
            .ok_or_else(|| format!("Unknown built-in AutoEQ profile '{profile_name}'."))?;
        let name = preset.name.clone();
        self.peq
            .configure(true, preset.preamp_gain_db, &preset.bands, self.sample_rate_hz);
        self.peq.set_active_preset_name(Some(name.clone()));
        Ok(name)
    }

    pub fn apply_autoeq_txt(&mut self, name: &str, text: &str) -> Result<String, String> {
        let preset = parse_autoeq_parametric_txt(name, text)?;
        let resolved = preset.name.clone();
        self.peq
            .configure(true, preset.preamp_gain_db, &preset.bands, self.sample_rate_hz);
        self.peq.set_active_preset_name(Some(resolved.clone()));
        Ok(resolved)
    }

    /// Processes an interleaved stereo `f32` buffer in-place.
    /// Non-stereo buffers (`channels != 2`) pass through untouched to avoid corrupting channel maps.
    #[inline]
    pub fn process_interleaved_f32(&mut self, samples: &mut [f32], frame_count: usize, channels: usize) {
        if !self.is_any_enabled() || channels != 2 || frame_count == 0 {
            return;
        }
        let needed = frame_count.saturating_mul(2).min(samples.len());
        let even = needed & !1;
        if even == 0 {
            return;
        }
        let buf = &mut samples[..even];

        // 1. 10-band Parametric EQ / AutoEQ (64-bit float internal precision)
        if self.peq.is_enabled() {
            self.peq.process_interleaved_f32(buf);
        }
        // 2. BS2B headphone crossfeed
        if self.bs2b.is_enabled() {
            self.bs2b.process_interleaved_f32(buf);
        }
        // 3. SADIE D1 SOFA HRTF binaural virtualizer
        if self.hrtf.is_enabled() {
            self.hrtf.process_stereo_interleaved(buf);
        }
    }

    /// Returns a pipe-delimited list of active DSP stages for honest `SignalPath` telemetry.
    pub fn active_stages_summary(&self) -> String {
        let mut stages = Vec::with_capacity(3);
        if self.peq.is_enabled() {
            if let Some(name) = self.peq.active_preset_name() {
                stages.push(format!("AutoEQ ({name})"));
            } else {
                stages.push(format!("10-Band PEQ ({} active)", self.peq.active_band_count()));
            }
        }
        if self.bs2b.is_enabled() {
            stages.push(format!("BS2B ({})", self.bs2b.preset().display_name()));
        }
        if self.hrtf.is_enabled() {
            stages.push(format!("SOFA HRTF ({})", self.hrtf.profile().profile_name));
        }
        stages.join("|")
    }
}

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static ENGINES: OnceLock<Mutex<HashMap<i64, SpatialEngine>>> = OnceLock::new();

fn engines() -> &'static Mutex<HashMap<i64, SpatialEngine>> {
    ENGINES.get_or_init(|| Mutex::new(HashMap::new()))
}

fn with_engine<F, R>(handle: JLong, f: F) -> Option<R>
where
    F: FnOnce(&mut SpatialEngine) -> R,
{
    if handle <= 0 {
        return None;
    }
    let mut map = engines().lock().ok()?;
    let engine = map.get_mut(&handle)?;
    Some(f(engine))
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeCreate(
    _env: JniEnv,
    _class: JClass,
    sample_rate_hz: JInt,
) -> JLong {
    let rate = sample_rate_hz.max(8_000) as u32;
    let id = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    if let Ok(mut map) = engines().lock() {
        map.insert(id, SpatialEngine::new(rate));
        id
    } else {
        0
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeDestroy(
    _env: JniEnv,
    _class: JClass,
    handle: JLong,
) {
    if handle > 0 {
        if let Ok(mut map) = engines().lock() {
            map.remove(&handle);
        }
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeConfigure(
    _env: JniEnv,
    _class: JClass,
    handle: JLong,
    sample_rate_hz: JInt,
) {
    if sample_rate_hz <= 0 {
        return;
    }
    let _ = with_engine(handle, |e| e.configure(sample_rate_hz as u32));
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeReset(
    _env: JniEnv,
    _class: JClass,
    handle: JLong,
) {
    let _ = with_engine(handle, SpatialEngine::reset);
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeSetBs2b(
    _env: JniEnv,
    _class: JClass,
    handle: JLong,
    enabled: JBoolean,
    preset_id: JInt,
) {
    let _ = with_engine(handle, |e| e.set_bs2b(enabled != JNI_FALSE, preset_id));
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeSetSofaHrtf(
    _env: JniEnv,
    _class: JClass,
    handle: JLong,
    enabled: JBoolean,
    room_radius_meters: JFloat,
    azimuth_deg: JFloat,
    elevation_deg: JFloat,
) {
    let _ = with_engine(handle, |e| {
        e.set_sofa_hrtf(enabled != JNI_FALSE, room_radius_meters, azimuth_deg, elevation_deg);
    });
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeLoadSofaBytes(
    env: JniEnv,
    _class: JClass,
    handle: JLong,
    bytes: JByteArray,
    profile_name: JString,
) -> JBoolean {
    let data = copy_byte_array(env, bytes, MAX_SOFA_BYTES);
    if data.is_empty() {
        return JNI_FALSE;
    }
    let name = read_java_string(env, profile_name).unwrap_or_else(|| "Custom SOFA".into());
    match with_engine(handle, |e| e.load_sofa_bytes(&data, &name)) {
        Some(Ok(_)) => JNI_TRUE,
        _ => JNI_FALSE,
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeSetPeq(
    env: JniEnv,
    _class: JClass,
    handle: JLong,
    enabled: JBoolean,
    preamp_db: JDouble,
    freqs: JDoubleArray,
    gains_db: JDoubleArray,
    q_factors: JDoubleArray,
    filter_types: JIntArray,
    band_enabled: JBooleanArray,
) {
    let f = copy_double_array(env, freqs, MAX_PEQ_BANDS);
    let g = copy_double_array(env, gains_db, MAX_PEQ_BANDS);
    let q = copy_double_array(env, q_factors, MAX_PEQ_BANDS);
    let t = copy_int_array(env, filter_types, MAX_PEQ_BANDS);
    let en = copy_boolean_array(env, band_enabled, MAX_PEQ_BANDS);
    let _ = with_engine(handle, |e| {
        e.set_peq(enabled != JNI_FALSE, preamp_db, &f, &g, &q, &t, &en);
    });
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeLoadAutoEqPreset(
    env: JniEnv,
    _class: JClass,
    handle: JLong,
    profile_name: JString,
) -> JString {
    let Some(name) = read_java_string(env, profile_name) else {
        return std::ptr::null_mut();
    };
    match with_engine(handle, |e| e.load_builtin_autoeq(&name)) {
        Some(Ok(resolved)) => new_java_string(env, &resolved),
        _ => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeApplyAutoEqTxt(
    env: JniEnv,
    _class: JClass,
    handle: JLong,
    profile_name: JString,
    preset_txt: JString,
) -> JString {
    let name = read_java_string(env, profile_name).unwrap_or_else(|| "Custom AutoEQ".into());
    let Some(text) = read_java_string(env, preset_txt) else {
        return std::ptr::null_mut();
    };
    match with_engine(handle, |e| e.apply_autoeq_txt(&name, &text)) {
        Some(Ok(resolved)) => new_java_string(env, &resolved),
        _ => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeProcessInterleavedF32(
    env: JniEnv,
    _class: JClass,
    handle: JLong,
    samples: JFloatArray,
    frame_count: JInt,
    channels: JInt,
) {
    if frame_count <= 0 || channels <= 0 {
        return;
    }
    let ch = channels as usize;
    let frames = frame_count as usize;
    let requested = frames.saturating_mul(ch).min(MAX_PROCESS_SAMPLES);
    if requested == 0 {
        return;
    }
    with_float_array_mut(env, samples, requested, |slice| {
        let _ = with_engine(handle, |e| e.process_interleaved_f32(slice, frames, ch));
    });
}

#[no_mangle]
pub unsafe extern "C" fn Java_com_vibeplay_core_audio_NativeSpatialBridge_nativeActiveStagesSummary(
    env: JniEnv,
    _class: JClass,
    handle: JLong,
) -> JString {
    let summary = with_engine(handle, |e| e.active_stages_summary()).unwrap_or_default();
    new_java_string(env, &summary)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bypass_mode_is_strictly_bit_transparent() {
        let mut engine = SpatialEngine::new(96_000);
        assert!(!engine.is_any_enabled());
        assert_eq!(engine.active_stages_summary(), "");

        let original = [0.1_f32, -0.2, 0.35, -0.45, 0.7, -0.8];
        let mut buf = original;
        engine.process_interleaved_f32(&mut buf, 3, 2);
        assert_eq!(buf, original);
    }

    #[test]
    fn enabling_and_bypassing_stages_updates_summary_and_audio() {
        let mut engine = SpatialEngine::new(48_000);
        engine.set_bs2b(true, 1);
        assert!(engine.is_any_enabled());
        assert!(engine.active_stages_summary().contains("BS2B"));

        engine.set_sofa_hrtf(true, 2.5, 45.0, 15.0);
        assert!(engine.active_stages_summary().contains("SOFA HRTF"));

        let loaded = engine.load_builtin_autoeq("HD 800 S").expect("load HD 800 S");
        assert!(loaded.contains("HD 800 S"));
        assert!(engine.active_stages_summary().contains("AutoEQ"));

        // Verify audio is transformed
        let mut buf = [0.0_f32; 64];
        for frame in buf.chunks_exact_mut(2) {
            frame[0] = 0.5;
            frame[1] = 0.0;
        }
        engine.process_interleaved_f32(&mut buf, 32, 2);
        let right_energy: f32 = buf.iter().skip(1).step_by(2).map(|x| x * x).sum();
        assert!(right_energy > 1e-4);

        // Disable all stages -> summary empty and audio bit-transparent
        engine.set_bs2b(false, 1);
        engine.set_sofa_hrtf(false, 2.5, 45.0, 15.0);
        engine.set_peq(false, 0.0, &[], &[], &[], &[], &[]);
        assert!(!engine.is_any_enabled());
        assert_eq!(engine.active_stages_summary(), "");
        let original = [0.25_f32, -0.5, 0.125, 0.75];
        let mut check = original;
        engine.process_interleaved_f32(&mut check, 2, 2);
        assert_eq!(check, original);
    }

    #[test]
    fn non_stereo_buffer_passes_through_safely() {
        let mut engine = SpatialEngine::new(48_000);
        engine.set_bs2b(true, 2);
        let original = [0.1_f32, 0.2, 0.3, 0.4, 0.5, 0.6];
        let mut buf = original;
        engine.process_interleaved_f32(&mut buf, 1, 6);
        assert_eq!(buf, original);
    }
}
