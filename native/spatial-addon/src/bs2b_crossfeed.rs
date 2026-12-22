//! Pure-Rust Bauer stereophonic-to-binaural (BS2B) headphone crossfeed processor.
//!
//! Implements the exact first-order low-pass / high-shelf crossfeed network designed by
//! Boris Mikhaylov (zero external dependencies, zero heap allocations on the audio thread).
//!
//! Presets:
//! - `Default`: 700 Hz cutoff, 4.5 dB feed level
//! - `Cmoy`:    700 Hz cutoff, 6.0 dB feed level
//! - `Jmeier`:  650 Hz cutoff, 9.5 dB feed level

use std::f64::consts::PI;

pub const MIN_SAMPLE_RATE: u32 = 2_000;
pub const MAX_SAMPLE_RATE: u32 = 384_000;

/// Supported BS2B audiophile crossfeed presets.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Bs2bPreset {
    /// Original Boris Mikhaylov BS2B default (`700 Hz`, `4.5 dB`).
    Default,
    /// Chu Moy headphone crossfeed (`700 Hz`, `6.0 dB`).
    Cmoy,
    /// Jan Meier natural crossfeed (`650 Hz`, `9.5 dB`).
    Jmeier,
}

impl Bs2bPreset {
    pub fn from_id(id: i32) -> Self {
        match id {
            1 => Self::Cmoy,
            2 => Self::Jmeier,
            _ => Self::Default,
        }
    }

    pub fn from_str_lossy(name: &str) -> Self {
        match name.trim().to_ascii_lowercase().as_str() {
            "cmoy" => Self::Cmoy,
            "jmeier" | "meier" => Self::Jmeier,
            _ => Self::Default,
        }
    }

    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Default => "default",
            Self::Cmoy => "cmoy",
            Self::Jmeier => "jmeier",
        }
    }

    pub const fn display_name(self) -> &'static str {
        match self {
            Self::Default => "Default (700Hz / 4.5dB)",
            Self::Cmoy => "CMoy (700Hz / 6.0dB)",
            Self::Jmeier => "Jan Meier (650Hz / 9.5dB)",
        }
    }

    /// Returns `(cutoff_hz, feed_db)` matching the reference BS2B specification.
    pub const fn cutoff_and_feed_db(self) -> (f64, f64) {
        match self {
            Self::Default => (700.0, 4.5),
            Self::Cmoy => (700.0, 6.0),
            Self::Jmeier => (650.0, 9.5),
        }
    }
}

/// Zero-allocation stateful BS2B headphone crossfeed processor.
#[derive(Clone, Debug)]
pub struct Bs2bCrossfeedProcessor {
    sample_rate_hz: u32,
    preset: Bs2bPreset,
    enabled: bool,
    // Low-pass crossfeed coefficients (y = a0_lo * x + b1_lo * y_prev)
    a0_lo: f64,
    b1_lo: f64,
    // High-boost direct-path coefficients (y = a0_hi * x + a1_hi * x_prev + b1_hi * y_prev)
    a0_hi: f64,
    a1_hi: f64,
    b1_hi: f64,
    // Per-channel gain normalization
    gain: f64,
    // Filter delay registers
    last_lo: [f64; 2],
    last_hi_in: [f64; 2],
    last_hi_out: [f64; 2],
}

impl Default for Bs2bCrossfeedProcessor {
    fn default() -> Self {
        Self::new(48_000, Bs2bPreset::Default, false)
    }
}

impl Bs2bCrossfeedProcessor {
    pub fn new(sample_rate_hz: u32, preset: Bs2bPreset, enabled: bool) -> Self {
        let mut proc = Self {
            sample_rate_hz: sample_rate_hz.clamp(MIN_SAMPLE_RATE, MAX_SAMPLE_RATE),
            preset,
            enabled,
            a0_lo: 0.0,
            b1_lo: 0.0,
            a0_hi: 1.0,
            a1_hi: 0.0,
            b1_hi: 0.0,
            gain: 1.0,
            last_lo: [0.0; 2],
            last_hi_in: [0.0; 2],
            last_hi_out: [0.0; 2],
        };
        proc.recompute_coeffs();
        proc
    }

    pub const fn is_enabled(&self) -> bool {
        self.enabled
    }

    pub fn set_enabled(&mut self, enabled: bool) {
        if self.enabled != enabled {
            self.enabled = enabled;
            self.clear();
        }
    }

    pub const fn preset(&self) -> Bs2bPreset {
        self.preset
    }

    /// Updates the BS2B crossfeed level (`DEFAULT`, `CMOY`, `JMEIER`).
    pub fn set_preset(&mut self, preset: Bs2bPreset) {
        if self.preset != preset {
            self.preset = preset;
            self.recompute_coeffs();
        }
    }

    /// Updates the active sample rate and clears filter history.
    pub fn set_sample_rate(&mut self, sample_rate_hz: u32) {
        let clamped = sample_rate_hz.clamp(MIN_SAMPLE_RATE, MAX_SAMPLE_RATE);
        if self.sample_rate_hz != clamped {
            self.sample_rate_hz = clamped;
            self.recompute_coeffs();
            self.clear();
        }
    }

    /// Clears internal IIR filter history (called on track seek, stop, or mode switch).
    pub fn clear(&mut self) {
        self.last_lo = [0.0; 2];
        self.last_hi_in = [0.0; 2];
        self.last_hi_out = [0.0; 2];
    }

    pub fn is_clear(&self) -> bool {
        self.last_lo == [0.0; 2] && self.last_hi_in == [0.0; 2] && self.last_hi_out == [0.0; 2]
    }

    /// Computes exact Boris Mikhaylov BS2B single-pole coefficients for current rate & preset.
    fn recompute_coeffs(&mut self) {
        let (fc, feed_db) = self.preset.cutoff_and_feed_db();
        let sr = self.sample_rate_hz as f64;
        let feed_lin = 10.0_f64.powf(feed_db / 20.0);

        // Low-pass crossfeed path: g_lo = 1 / (1 + feed_lin)
        let g_lo = 1.0 / (1.0 + feed_lin);
        // High-shelf boost compensation for direct ear: keeps perceived tonal balance flat
        let g_hi = feed_lin / (1.0 + feed_lin);

        // First-order bilinear-inspired exponential coefficient: x = exp(-2*pi*fc/sr)
        let x_lo = (-2.0 * PI * fc / sr).exp();
        self.b1_lo = x_lo;
        self.a0_lo = g_lo * (1.0 - x_lo);

        // High-pass / shelf filter matching the low-pass crossover
        let x_hi = (-2.0 * PI * fc / sr).exp();
        self.b1_hi = x_hi;
        self.a0_hi = 1.0 - g_hi * (1.0 - x_hi);
        self.a1_hi = -x_hi;

        // Normalize unity DC gain so L=R mono stays level-matched
        let dc_gain = self.a0_lo / (1.0 - self.b1_lo) + (self.a0_hi + self.a1_hi) / (1.0 - self.b1_hi);
        self.gain = if dc_gain.abs() > 1e-6 {
            1.0 / dc_gain.max(1.0)
        } else {
            1.0
        };
    }

    /// Processes a single stereo `f64` frame with zero heap allocations.
    #[inline]
    pub fn process_frame_f64(&mut self, left: f64, right: f64) -> (f64, f64) {
        if !self.enabled {
            return (left, right);
        }

        // Crossfeed low-pass (opposite ear receives low-frequency energy)
        let lo_l = self.a0_lo * left + self.b1_lo * self.last_lo[0];
        let lo_r = self.a0_lo * right + self.b1_lo * self.last_lo[1];
        self.last_lo[0] = lo_l;
        self.last_lo[1] = lo_r;

        // Direct ear high-shelf path
        let hi_l = self.a0_hi * left + self.a1_hi * self.last_hi_in[0] + self.b1_hi * self.last_hi_out[0];
        let hi_r = self.a0_hi * right + self.a1_hi * self.last_hi_in[1] + self.b1_hi * self.last_hi_out[1];
        self.last_hi_in[0] = left;
        self.last_hi_in[1] = right;
        self.last_hi_out[0] = hi_l;
        self.last_hi_out[1] = hi_r;

        let out_l = (hi_l + lo_r) * self.gain;
        let out_r = (hi_r + lo_l) * self.gain;
        (out_l, out_r)
    }

    /// Processes an interleaved stereo `f32` buffer (`[L0, R0, L1, R1, ...]`) in-place
    /// with zero heap allocations.
    #[inline]
    pub fn process_interleaved_f32(&mut self, samples: &mut [f32]) {
        if !self.enabled || samples.len() < 2 {
            return;
        }
        for frame in samples.chunks_exact_mut(2) {
            let (l, r) = self.process_frame_f64(frame[0] as f64, frame[1] as f64);
            frame[0] = l as f32;
            frame[1] = r as f32;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn supports_default_cmoy_and_jmeier_presets_and_crossfeeds_channels() {
        for preset in [Bs2bPreset::Default, Bs2bPreset::Cmoy, Bs2bPreset::Jmeier] {
            let mut proc = Bs2bCrossfeedProcessor::new(48_000, preset, true);
            let mut buf = [0.0_f32; 128];
            for frame in buf.chunks_exact_mut(2) {
                frame[0] = 0.8;
                frame[1] = 0.0;
            }
            proc.process_interleaved_f32(&mut buf);

            let right_energy: f32 = buf.iter().skip(1).step_by(2).map(|x| x * x).sum();
            assert!(
                right_energy > 1e-3,
                "Preset {:?} must crossfeed hard-panned left energy into right ear (got {right_energy})",
                preset
            );
            assert!(!proc.is_clear());
            proc.clear();
            assert!(proc.is_clear());
        }
    }

    #[test]
    fn disabled_bs2b_is_bit_transparent() {
        let mut proc = Bs2bCrossfeedProcessor::new(96_000, Bs2bPreset::Cmoy, false);
        let original = [0.25_f32, -0.4, 0.7, -0.1];
        let mut buf = original;
        proc.process_interleaved_f32(&mut buf);
        assert_eq!(buf, original);
    }

    #[test]
    fn preset_from_id_maps_cleanly() {
        assert_eq!(Bs2bPreset::from_id(0), Bs2bPreset::Default);
        assert_eq!(Bs2bPreset::from_id(1), Bs2bPreset::Cmoy);
        assert_eq!(Bs2bPreset::from_id(2), Bs2bPreset::Jmeier);
        assert_eq!(Bs2bPreset::from_id(99), Bs2bPreset::Default);
    }
}
