//! VibePlay / AuraHiFi Direct USB Audio Class 2.0 (UAC2) Native Transport Engine.
//!
//! Responsibilities:
//! 1. Receives a duplicated USB host file descriptor over JNI (without Kotlin calling `claimInterface()`).
//! 2. Parses USB Audio Class 2.0 configuration descriptors (IAD, Clock Source/Selector, Feature Unit,
//!    AudioStreaming alternate settings, Isochronous OUT + Async Feedback IN endpoints).
//! 3. Configures sample rate/bit depth and enforces a safe startup attenuation floor (`-40.0 dB`)
//!    before streaming begins.
//! 4. Drives a lock-free SPSC ring buffer feeding Linux `usbfs` isochronous URBs with async feedback
//!    tracking and honest xrun/drop telemetry.

pub mod descriptor;
pub mod jni_ffi;
pub mod ring_buffer;
pub mod usbfs;

use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicI64, AtomicU32, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use descriptor::{Uac2AltSetting, Uac2Topology};
use jni_ffi::{JBoolean, JByteArray, JClass, JFloat, JInt, JLong, JString, JniEnv, JNI_FALSE, JNI_TRUE};
use ring_buffer::LockFreeRingBuffer;
use usbfs::AsyncFeedbackAccumulator;

/// Safe startup attenuation floor (`-40.0 dB`) applied before audio streaming starts.
pub const SAFE_STARTUP_VOLUME_FLOOR_DB: f32 = -40.0;

#[derive(Debug)]
pub struct SessionTelemetry {
    pub xrun_count: AtomicU64,
    pub dropped_frames: AtomicU64,
    pub urbs_submitted: AtomicU64,
    pub feedback_packets: AtomicU64,
    pub async_feedback_active: AtomicBool,
    pub usb_detached: AtomicBool,
}

impl Default for SessionTelemetry {
    fn default() -> Self {
        Self {
            xrun_count: AtomicU64::new(0),
            dropped_frames: AtomicU64::new(0),
            urbs_submitted: AtomicU64::new(0),
            feedback_packets: AtomicU64::new(0),
            async_feedback_active: AtomicBool::new(false),
            usb_detached: AtomicBool::new(false),
        }
    }
}

pub struct Uac2Session {
    pub handle: i64,
    usb_fd: AtomicI32,
    pub sample_rate_hz: u32,
    pub bit_depth: u8,
    pub channels: u8,
    volume_db_bits: AtomicU32,
    pub control_interface: Option<u8>,
    pub streaming_interface: Option<u8>,
    pub active_alt_setting: u8,
    pub feature_unit_id: Option<u8>,
    pub clock_source_id: Option<u8>,
    pub ring_buffer: Arc<LockFreeRingBuffer>,
    pub telemetry: Arc<SessionTelemetry>,
    running: Arc<AtomicBool>,
    closed: AtomicBool,
    worker: Mutex<Option<JoinHandle<()>>>,
}

impl Uac2Session {
    pub fn open(
        handle: i64,
        usb_fd: i32,
        sample_rate_hz: u32,
        bit_depth: u8,
        raw_config_descriptor: Option<&[u8]>,
    ) -> Self {
        let clamped_sr = sample_rate_hz.clamp(44_100, 768_000);
        let clamped_bits = match bit_depth {
            16 | 24 | 32 => bit_depth,
            _ => 24,
        };

        // Acquire topology from caller-provided descriptor or live usbfs control transfer on Android
        let topology = if let Some(raw) = raw_config_descriptor {
            Uac2Topology::parse_config_descriptor(raw)
        } else {
            Self::probe_live_topology(usb_fd)
        };

        let selected_alt = topology.select_alt_setting(clamped_bits, 2).cloned();
        let control_iface = topology.control_interface;
        let clock_id = topology.primary_clock_source_id();
        let feature_unit = topology.primary_volume_feature_unit().cloned();
        let feature_unit_id = feature_unit.as_ref().map(|f| f.unit_id);

        let mut active_alt_num = 0u8;
        let mut streaming_iface = None;
        if let Some(ref alt) = selected_alt {
            active_alt_num = alt.alternate_setting;
            streaming_iface = Some(alt.interface_number);
        }

        // Safe startup volume floor BEFORE activating streaming alt-setting
        let startup_vol = SAFE_STARTUP_VOLUME_FLOOR_DB;

        #[cfg(target_os = "android")]
        if usb_fd >= 0 {
            if let Some(ctrl_if) = control_iface {
                let _ = usbfs::linux_usbfs::detach_and_claim_interface(usb_fd, ctrl_if);
                if let Some(fu_id) = feature_unit_id {
                    let _ = usbfs::linux_usbfs::set_uac2_feature_mute(usb_fd, ctrl_if, fu_id, false);
                    let _ = usbfs::linux_usbfs::set_uac2_feature_volume_db(
                        usb_fd,
                        ctrl_if,
                        fu_id,
                        startup_vol,
                    );
                }
                if let Some(clk_id) = clock_id {
                    let _ = usbfs::linux_usbfs::set_uac2_sample_rate(
                        usb_fd,
                        ctrl_if,
                        clk_id,
                        clamped_sr,
                    );
                }
            }
            if let Some(ref alt) = selected_alt {
                if usbfs::linux_usbfs::detach_and_claim_interface(usb_fd, alt.interface_number)
                    .is_ok()
                {
                    let _ = usbfs::linux_usbfs::set_interface_alt(
                        usb_fd,
                        alt.interface_number,
                        alt.alternate_setting,
                    );
                }
            }
        }

        // 512 KB lock-free ring buffer (~600ms headroom at 96kHz/24-bit stereo)
        let ring_buffer = Arc::new(LockFreeRingBuffer::with_power_of_two_capacity(524_288));
        let telemetry = Arc::new(SessionTelemetry::default());
        let running = Arc::new(AtomicBool::new(true));

        let worker = selected_alt.map(|alt| {
            Self::spawn_iso_worker(
                usb_fd,
                clamped_sr,
                alt,
                Arc::clone(&ring_buffer),
                Arc::clone(&telemetry),
                Arc::clone(&running),
            )
        });

        Self {
            handle,
            usb_fd: AtomicI32::new(usb_fd),
            sample_rate_hz: clamped_sr,
            bit_depth: clamped_bits,
            channels: 2,
            volume_db_bits: AtomicU32::new(startup_vol.to_bits()),
            control_interface: control_iface,
            streaming_interface: streaming_iface,
            active_alt_setting: active_alt_num,
            feature_unit_id,
            clock_source_id: clock_id,
            ring_buffer,
            telemetry,
            running,
            closed: AtomicBool::new(false),
            worker: Mutex::new(worker),
        }
    }

    fn probe_live_topology(usb_fd: i32) -> Uac2Topology {
        #[cfg(target_os = "android")]
        if usb_fd >= 0 {
            if let Ok(raw) = usbfs::linux_usbfs::read_active_config_descriptor(usb_fd) {
                return Uac2Topology::parse_config_descriptor(&raw);
            }
        }
        let _ = usb_fd;
        Uac2Topology::default()
    }

    fn spawn_iso_worker(
        usb_fd: i32,
        sample_rate_hz: u32,
        alt: Uac2AltSetting,
        ring_buffer: Arc<LockFreeRingBuffer>,
        telemetry: Arc<SessionTelemetry>,
        running: Arc<AtomicBool>,
    ) -> JoinHandle<()> {
        thread::Builder::new()
            .name("vibeplay-uac2-iso".into())
            .spawn(move || {
                let bytes_per_frame =
                    (alt.subslot_size_bytes.max(1) as usize) * (alt.channels.max(1) as usize);
                // High-speed UAC2 uses 125us microframes (8000/s); pack 8 microframes (1ms) per URB
                let mut feedback_acc = AsyncFeedbackAccumulator::new(sample_rate_hz, 8000);
                let packets_per_urb: usize = 8;

                #[cfg(target_os = "android")]
                {
                    use usbfs::linux_usbfs::*;
                    let data_ep = match alt.data_endpoint {
                        Some(ep) => ep,
                        None => return,
                    };
                    let max_pkt = alt.data_max_packet_size.max(64) as usize;
                    let mut urb_buffers: [Vec<u8>; 4] = [
                        vec![0u8; max_pkt * packets_per_urb],
                        vec![0u8; max_pkt * packets_per_urb],
                        vec![0u8; max_pkt * packets_per_urb],
                        vec![0u8; max_pkt * packets_per_urb],
                    ];
                    let mut urbs: [Box<UsbDevFsUrb>; 4] = std::array::from_fn(|idx| {
                        Box::new(UsbDevFsUrb {
                            urb_type: USBDEVFS_URB_TYPE_ISO,
                            endpoint: data_ep,
                            status: 0,
                            flags: USBDEVFS_URB_ISO_ASAP,
                            buffer: urb_buffers[idx].as_mut_ptr() as *mut std::ffi::c_void,
                            buffer_length: (max_pkt * packets_per_urb) as i32,
                            actual_length: 0,
                            start_frame: 0,
                            number_of_packets: packets_per_urb as i32,
                            error_count: 0,
                            signr: 0,
                            usercontext: idx as *mut std::ffi::c_void,
                            iso_frame_desc: [UsbDevFsIsoPacketDesc::default(); 8],
                        })
                    });

                    // Optional async feedback IN URB (4-byte High-Speed 16.16 packet)
                    let mut fb_buf = [0u8; 4];
                    let mut fb_urb = alt.feedback_endpoint.map(|fb_ep| {
                        Box::new(UsbDevFsUrb {
                            urb_type: USBDEVFS_URB_TYPE_ISO,
                            endpoint: fb_ep,
                            status: 0,
                            flags: USBDEVFS_URB_ISO_ASAP,
                            buffer: fb_buf.as_mut_ptr() as *mut std::ffi::c_void,
                            buffer_length: 4,
                            actual_length: 0,
                            start_frame: 0,
                            number_of_packets: 1,
                            error_count: 0,
                            signr: 0,
                            usercontext: 0xFF as *mut std::ffi::c_void,
                            iso_frame_desc: [UsbDevFsIsoPacketDesc {
                                length: 4,
                                actual_length: 0,
                                status: 0,
                            }; 8],
                        })
                    });

                    let mut in_flight = [false; 4];
                    let mut fb_in_flight = false;

                    while running.load(Ordering::Acquire) {
                        // Submit async feedback URB if available and idle
                        if let Some(ref mut fb) = fb_urb {
                            if !fb_in_flight {
                                let rc = unsafe { submit_urb(usb_fd, &mut **fb as *mut _) };
                                if rc == 0 {
                                    fb_in_flight = true;
                                } else if usbfs::is_hot_unplug_errno(rc) {
                                    telemetry.usb_detached.store(true, Ordering::Release);
                                    running.store(false, Ordering::Release);
                                    break;
                                }
                            }
                        }

                        // Fill & submit idle audio OUT URBs from the lock-free ring buffer
                        for idx in 0..4 {
                            if in_flight[idx] {
                                continue;
                            }
                            let mut offset = 0usize;
                            for pkt in 0..packets_per_urb {
                                let frames = feedback_acc.next_packet_frame_count();
                                let pkt_bytes = (frames * bytes_per_frame).min(max_pkt);
                                let dst = &mut urb_buffers[idx][offset..offset + pkt_bytes];
                                let read = ring_buffer.read(dst);
                                if read < pkt_bytes {
                                    // Zero-fill tail on underrun and record honest xrun telemetry
                                    dst[read..].fill(0);
                                    if read > 0 {
                                        telemetry.xrun_count.fetch_add(1, Ordering::Relaxed);
                                        let missing_frames = (pkt_bytes - read) / bytes_per_frame;
                                        telemetry
                                            .dropped_frames
                                            .fetch_add(missing_frames as u64, Ordering::Relaxed);
                                    }
                                }
                                urbs[idx].iso_frame_desc[pkt].length = pkt_bytes as u32;
                                urbs[idx].iso_frame_desc[pkt].actual_length = 0;
                                urbs[idx].iso_frame_desc[pkt].status = 0;
                                offset += pkt_bytes;
                            }
                            urbs[idx].buffer_length = offset as i32;
                            let rc = unsafe { submit_urb(usb_fd, &mut *urbs[idx] as *mut _) };
                            if rc == 0 {
                                in_flight[idx] = true;
                                telemetry.urbs_submitted.fetch_add(1, Ordering::Relaxed);
                            } else if usbfs::is_hot_unplug_errno(rc) {
                                // ENODEV (-19) / ENXIO (-6) indicates true hot-unplug
                                telemetry.usb_detached.store(true, Ordering::Release);
                                running.store(false, Ordering::Release);
                                break;
                            } else {
                                // Transient URB error: record xrun without pausing/killing session
                                telemetry.xrun_count.fetch_add(1, Ordering::Relaxed);
                                thread::sleep(Duration::from_micros(500));
                                break;
                            }
                        }

                        // Non-blocking reap loop
                        let mut reaped_any = false;
                        loop {
                            let mut reaped_ptr: *mut UsbDevFsUrb = std::ptr::null_mut();
                            let rc = unsafe { reap_urb_ndelay(usb_fd, &mut reaped_ptr as *mut _) };
                            if rc != 0 || reaped_ptr.is_null() {
                                if rc != 0 && usbfs::is_hot_unplug_errno(rc) {
                                    telemetry.usb_detached.store(true, Ordering::Release);
                                    running.store(false, Ordering::Release);
                                }
                                break;
                            }
                            reaped_any = true;
                            let tag = unsafe { (*reaped_ptr).usercontext as usize };
                            if tag == 0xFF {
                                fb_in_flight = false;
                                let actual = unsafe {
                                    (*reaped_ptr).iso_frame_desc[0].actual_length as usize
                                };
                                if actual == 3 || actual == 4 {
                                    if let Some(rate) =
                                        usbfs::parse_async_feedback_samples_per_frame(
                                            &fb_buf[..actual],
                                        )
                                    {
                                        if feedback_acc.update_from_feedback(rate) {
                                            telemetry
                                                .async_feedback_active
                                                .store(true, Ordering::Release);
                                            telemetry
                                                .feedback_packets
                                                .fetch_add(1, Ordering::Relaxed);
                                        }
                                    }
                                }
                            } else if tag < 4 {
                                in_flight[tag] = false;
                                let err_cnt = unsafe { (*reaped_ptr).error_count };
                                if err_cnt > 0 {
                                    telemetry
                                        .xrun_count
                                        .fetch_add(err_cnt as u64, Ordering::Relaxed);
                                }
                            }
                        }

                        if !reaped_any {
                            thread::sleep(Duration::from_micros(500));
                        }
                    }

                    // Clean URB teardown: discard every in-flight URB and drain reap queue
                    // BEFORE worker exit so kernel pointers are released before close_fd().
                    for idx in 0..4 {
                        if in_flight[idx] {
                            unsafe {
                                let _ = discard_urb(usb_fd, &mut *urbs[idx] as *mut _);
                            }
                        }
                    }
                    if let Some(ref mut fb) = fb_urb {
                        if fb_in_flight {
                            unsafe {
                                let _ = discard_urb(usb_fd, &mut **fb as *mut _);
                            }
                        }
                    }
                    for _ in 0..16 {
                        if !fb_in_flight && in_flight.iter().all(|&f| !f) {
                            break;
                        }
                        let mut reaped_ptr: *mut UsbDevFsUrb = std::ptr::null_mut();
                        let rc = unsafe { reap_urb_ndelay(usb_fd, &mut reaped_ptr as *mut _) };
                        if rc == 0 && !reaped_ptr.is_null() {
                            let tag = unsafe { (*reaped_ptr).usercontext as usize };
                            if tag == 0xFF {
                                fb_in_flight = false;
                            } else if tag < 4 {
                                in_flight[tag] = false;
                            }
                        } else if rc != 0 && usbfs::is_hot_unplug_errno(rc) {
                            break;
                        } else {
                            thread::sleep(Duration::from_micros(500));
                        }
                    }
                }

                #[cfg(not(target_os = "android"))]
                {
                    let _ = (
                        usb_fd,
                        bytes_per_frame,
                        packets_per_urb,
                        &mut feedback_acc,
                        &ring_buffer,
                        &telemetry,
                    );
                    while running.load(Ordering::Acquire) {
                        thread::sleep(Duration::from_millis(5));
                    }
                }
            })
            .expect("spawn uac2 iso thread")
    }

    pub fn volume_db(&self) -> f32 {
        f32::from_bits(self.volume_db_bits.load(Ordering::Acquire))
    }

    pub fn is_closed(&self) -> bool {
        self.closed.load(Ordering::Acquire)
    }

    pub fn write_pcm(&self, pcm_bytes: &[u8]) -> usize {
        if self.closed.load(Ordering::Acquire)
            || self.telemetry.usb_detached.load(Ordering::Acquire)
        {
            return 0;
        }
        self.ring_buffer.write(pcm_bytes)
    }

    pub fn set_volume_db(&self, requested_db: f32) -> f32 {
        let clamped = requested_db.clamp(-96.0, 0.0);
        self.volume_db_bits.store(clamped.to_bits(), Ordering::Release);
        #[cfg(target_os = "android")]
        if !self.closed.load(Ordering::Acquire) {
            let fd = self.usb_fd.load(Ordering::Acquire);
            if fd >= 0 {
                if let (Some(ctrl_if), Some(fu_id)) = (self.control_interface, self.feature_unit_id) {
                    let _ = usbfs::linux_usbfs::set_uac2_feature_volume_db(
                        fd,
                        ctrl_if,
                        fu_id,
                        clamped,
                    );
                }
            }
        }
        clamped
    }

    /// Idempotent, thread-safe teardown: marks session closed, joins the ISO worker (which discards
    /// and drains all in-flight URBs), releases USB interfaces, and closes `usb_fd` at most once.
    pub fn teardown(&self) {
        if self.closed.swap(true, Ordering::AcqRel) {
            return;
        }
        self.running.store(false, Ordering::Release);
        if let Ok(mut guard) = self.worker.lock() {
            if let Some(handle) = guard.take() {
                let _ = handle.join();
            }
        }
        let fd = self.usb_fd.swap(-1, Ordering::AcqRel);
        #[cfg(target_os = "android")]
        if fd >= 0 {
            if let Some(stream_if) = self.streaming_interface {
                let _ = usbfs::linux_usbfs::set_interface_alt(fd, stream_if, 0);
                usbfs::linux_usbfs::release_interface(fd, stream_if);
            }
            if let Some(ctrl_if) = self.control_interface {
                usbfs::linux_usbfs::release_interface(fd, ctrl_if);
            }
            usbfs::linux_usbfs::close_fd(fd);
        }
        #[cfg(not(target_os = "android"))]
        let _ = fd;
    }

    pub fn to_telemetry_json(&self) -> String {
        format!(
            "{{\"handle\":{},\"sampleRateHz\":{},\"bitDepth\":{},\"volumeDb\":{:.1},\"altSetting\":{},\"asyncFeedback\":{},\"feedbackPackets\":{},\"urbsSubmitted\":{},\"xruns\":{},\"droppedFrames\":{},\"detached\":{},\"ringBufferedBytes\":{}}}",
            self.handle,
            self.sample_rate_hz,
            self.bit_depth,
            self.volume_db(),
            self.active_alt_setting,
            self.telemetry.async_feedback_active.load(Ordering::Relaxed),
            self.telemetry.feedback_packets.load(Ordering::Relaxed),
            self.telemetry.urbs_submitted.load(Ordering::Relaxed),
            self.telemetry.xrun_count.load(Ordering::Relaxed),
            self.telemetry.dropped_frames.load(Ordering::Relaxed),
            self.telemetry.usb_detached.load(Ordering::Relaxed),
            self.ring_buffer.available_read(),
        )
    }
}

impl Drop for Uac2Session {
    fn drop(&mut self) {
        self.teardown();
    }
}

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static SESSIONS: OnceLock<Mutex<HashMap<i64, Arc<Uac2Session>>>> = OnceLock::new();

fn session_registry() -> &'static Mutex<HashMap<i64, Arc<Uac2Session>>> {
    SESSIONS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn lookup_session(handle: i64) -> Option<Arc<Uac2Session>> {
    session_registry().lock().ok()?.get(&handle).cloned()
}

pub fn clamp_startup_volume_db(requested_db: f32) -> f32 {
    requested_db.min(SAFE_STARTUP_VOLUME_FLOOR_DB).max(-96.0)
}

#[no_mangle]
pub extern "C" fn Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeEngineVersion(
    env: JniEnv,
    _class: JClass,
) -> JString {
    let banner = format!("vibeplay-uac2-transport v{}", env!("CARGO_PKG_VERSION"));
    unsafe { jni_ffi::new_java_string(env, &banner) }
}

#[no_mangle]
pub extern "C" fn Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeOpenSession(
    _env: JniEnv,
    _class: JClass,
    usb_fd: JInt,
    sample_rate_hz: JInt,
    bit_depth: JInt,
) -> JLong {
    if usb_fd < 0 || sample_rate_hz <= 0 {
        return -1;
    }
    let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    let session = Arc::new(Uac2Session::open(
        handle,
        usb_fd,
        sample_rate_hz as u32,
        bit_depth as u8,
        None,
    ));
    if let Ok(mut guard) = session_registry().lock() {
        guard.insert(handle, session);
        handle
    } else {
        session.teardown();
        -1
    }
}

#[no_mangle]
pub extern "C" fn Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeWritePcm(
    env: JniEnv,
    _class: JClass,
    session_handle: JLong,
    pcm_bytes: JByteArray,
    length: JInt,
) -> JInt {
    if session_handle <= 0 || length <= 0 {
        return 0;
    }
    // Clone Arc outside of JNI slice copy so registry lock is never held during writes or teardown.
    let Some(session) = lookup_session(session_handle) else {
        return 0;
    };
    unsafe {
        jni_ffi::with_byte_array_slice(env, pcm_bytes, length, |slice| {
            session.write_pcm(slice) as JInt
        })
    }
}

#[no_mangle]
pub extern "C" fn Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeSetVolumeDb(
    _env: JniEnv,
    _class: JClass,
    session_handle: JLong,
    attenuation_db: JFloat,
) -> JBoolean {
    if let Some(session) = lookup_session(session_handle) {
        session.set_volume_db(attenuation_db);
        return JNI_TRUE;
    }
    JNI_FALSE
}

#[no_mangle]
pub extern "C" fn Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeGetTelemetryJson(
    env: JniEnv,
    _class: JClass,
    session_handle: JLong,
) -> JString {
    let json = lookup_session(session_handle)
        .map(|s| s.to_telemetry_json())
        .unwrap_or_else(|| "{}".to_string());
    unsafe { jni_ffi::new_java_string(env, &json) }
}

#[no_mangle]
pub extern "C" fn Java_com_vibeplay_core_audio_NativeUac2Bridge_nativeCloseSession(
    _env: JniEnv,
    _class: JClass,
    session_handle: JLong,
) {
    // Remove from registry first, release the global mutex, then run blocking worker.join() teardown.
    let removed = session_registry()
        .lock()
        .ok()
        .and_then(|mut guard| guard.remove(&session_handle));
    if let Some(session) = removed {
        session.teardown();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::descriptor::*;
    use crate::usbfs::*;

    #[test]
    fn startup_volume_clamps_to_safe_floor_and_q8_8_encodes() {
        assert_eq!(clamp_startup_volume_db(0.0), SAFE_STARTUP_VOLUME_FLOOR_DB);
        assert_eq!(clamp_startup_volume_db(-12.0), SAFE_STARTUP_VOLUME_FLOOR_DB);
        assert_eq!(clamp_startup_volume_db(-60.0), -60.0);
        assert_eq!(db_to_uac2_q8_8(-40.0), -10_240);
        assert_eq!(db_to_uac2_q8_8(-96.0), i16::MIN);
        assert!(is_hot_unplug_errno(ERRNO_ENODEV));
        assert!(is_hot_unplug_errno(-ERRNO_ENODEV));
        assert!(is_hot_unplug_errno(ERRNO_ENXIO));
        assert!(is_hot_unplug_errno(-ERRNO_ENXIO));
        assert!(!is_hot_unplug_errno(-11)); // EAGAIN is not hot-unplug
    }

    #[test]
    fn open_session_applies_safe_startup_volume_floor_before_streaming() {
        let session = Uac2Session::open(7, -1, 96_000, 24, None);
        assert_eq!(session.volume_db(), SAFE_STARTUP_VOLUME_FLOOR_DB);
        assert_eq!(db_to_uac2_q8_8(session.volume_db()), -10_240);
        session.teardown();
        // Second teardown is idempotent
        session.teardown();
        assert!(session.is_closed());
    }

    #[test]
    fn concurrent_write_pcm_and_teardown_never_race() {
        let session = Arc::new(Uac2Session::open(42, -1, 48_000, 16, None));
        let writer_session = Arc::clone(&session);
        let closer_session = Arc::clone(&session);

        let writer = thread::spawn(move || {
            let chunk = [0x2Au8; 256];
            for _ in 0..200 {
                let _ = writer_session.write_pcm(&chunk);
            }
        });
        let closer = thread::spawn(move || {
            thread::sleep(Duration::from_millis(1));
            closer_session.teardown();
        });

        writer.join().expect("writer thread");
        closer.join().expect("closer thread");
        assert!(session.is_closed());
        assert_eq!(session.write_pcm(&[1, 2, 3, 4]), 0);
    }

    #[test]
    fn parses_uac2_iad_clock_selector_feature_unit_and_async_alt() {
        let mock_desc: Vec<u8> = vec![
            // IAD
            0x08, USB_DT_INTERFACE_ASSOCIATION, 0x00, 0x02, USB_CLASS_AUDIO, 0x00, UAC2_PROTOCOL, 0x00,
            // AudioControl Interface 0
            0x09, USB_DT_INTERFACE, 0x00, 0x00, 0x00, USB_CLASS_AUDIO, UAC_SUBCLASS_AUDIOCONTROL, UAC2_PROTOCOL, 0x00,
            // Clock Source 41 (programmable freq: controls = 0x03)
            0x08, USB_DT_CS_INTERFACE, UAC2_CS_CLOCK_SOURCE, 41, 0x03, 0x03, 0x00, 0x00,
            // Clock Selector 40 -> pin [41]
            0x07, USB_DT_CS_INTERFACE, UAC2_CS_CLOCK_SELECTOR, 40, 0x01, 41, 0x00,
            // Feature Unit 10 (master mute + volume rw: 0x0000000F)
            0x0A, USB_DT_CS_INTERFACE, UAC2_CS_FEATURE_UNIT, 10, 0x01, 0x0F, 0x00, 0x00, 0x00, 0x00,
            // AudioStreaming Interface 1, Alt 1 (16-bit)
            0x09, USB_DT_INTERFACE, 0x01, 0x01, 0x02, USB_CLASS_AUDIO, UAC_SUBCLASS_AUDIOSTREAMING, UAC2_PROTOCOL, 0x00,
            0x06, USB_DT_CS_INTERFACE, UAC2_AS_FORMAT_TYPE, 0x01, 0x02, 16,
            0x07, USB_DT_ENDPOINT, 0x01, 0x05, 0xC0, 0x00, 0x01,
            // AudioStreaming Interface 1, Alt 2 (24-bit + async feedback EP 0x81)
            0x09, USB_DT_INTERFACE, 0x01, 0x02, 0x02, USB_CLASS_AUDIO, UAC_SUBCLASS_AUDIOSTREAMING, UAC2_PROTOCOL, 0x00,
            0x06, USB_DT_CS_INTERFACE, UAC2_AS_FORMAT_TYPE, 0x01, 0x03, 24,
            0x07, USB_DT_ENDPOINT, 0x01, 0x05, 0x20, 0x01, 0x01,
            0x07, USB_DT_ENDPOINT, 0x81, 0x11, 0x04, 0x00, 0x04,
        ];

        let topo = Uac2Topology::parse_config_descriptor(&mock_desc);
        assert!(topo.has_audio_iad);
        assert_eq!(topo.control_interface, Some(0));
        assert_eq!(topo.primary_clock_source_id(), Some(41));
        assert_eq!(topo.clock_selectors.len(), 1);
        assert_eq!(topo.clock_selectors[0].clock_pin_ids, vec![41]);

        let fu = topo.primary_volume_feature_unit().expect("feature unit");
        assert_eq!(fu.unit_id, 10);
        assert!(fu.supports_volume && fu.supports_mute);

        let selected = topo.select_alt_setting(24, 2).expect("24-bit alt setting");
        assert_eq!(selected.alternate_setting, 2);
        assert!(selected.is_async);
        assert_eq!(selected.data_endpoint, Some(0x01));
        assert_eq!(selected.feedback_endpoint, Some(0x81));
    }

    #[test]
    fn async_feedback_accumulator_parses_16_16_and_clamps_outliers() {
        let mut acc = AsyncFeedbackAccumulator::new(96_000, 8_000); // 12.0 samples/microframe
        let pkt = ((12u32 << 16) + 16_384).to_le_bytes(); // 12.25 samples/microframe
        let measured = parse_async_feedback_samples_per_frame(&pkt).expect("valid 16.16");
        assert!((measured - 12.25).abs() < 1e-6);
        assert!(acc.update_from_feedback(measured));
        // Outlier (50 samples/uframe) must be rejected
        assert!(!acc.update_from_feedback(50.0));
        let n = acc.next_packet_frame_count();
        assert!(n == 12 || n == 13);
    }
}
