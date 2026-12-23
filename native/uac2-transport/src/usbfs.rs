//! Linux `usbfs` ioctl bindings & UAC2 control/isochronous URB submission engine.
//!
//! Operates directly on the duplicated USB file descriptor handed off from Android's
//! `UsbDeviceConnection.fileDescriptor` WITHOUT Kotlin calling `claimInterface()` first.
//! On non-Linux hosts (Windows/macOS unit tests), provides safe mock stubs so `cargo test`
//! and desktop builds remain 100% functional.

#[cfg(any(target_os = "android", target_os = "linux"))]
use std::ffi::c_void;

/// UAC2 class-specific request codes (CUR = 0x01, RANGE = 0x02).
pub const UAC2_CS_CUR: u8 = 0x01;
pub const UAC2_CS_SAM_FREQ_CONTROL: u8 = 0x01;
pub const UAC2_FU_MUTE_CONTROL: u8 = 0x01;
pub const UAC2_FU_VOLUME_CONTROL: u8 = 0x02;

pub const USB_REQ_TYPE_CLASS_IFACE_OUT: u8 = 0x21;
pub const USB_REQ_TYPE_CLASS_IFACE_IN: u8 = 0xA1;
pub const USB_REQ_TYPE_STD_DEV_IN: u8 = 0x80;
pub const USB_REQ_GET_DESCRIPTOR: u8 = 0x06;

/// Linux `errno` values indicating USB device hot-unplug / gone.
pub const ERRNO_ENXIO: i32 = 6;
pub const ERRNO_ENODEV: i32 = 19;

/// Returns true when an `ioctl` error code (positive or negated errno) indicates USB hot-unplug.
#[inline]
pub fn is_hot_unplug_errno(code: i32) -> bool {
    let abs = code.abs();
    abs == ERRNO_ENODEV || abs == ERRNO_ENXIO
}

/// Converts decibels (e.g., `-40.0 dB`) into UAC2 Q8.8 fixed-point signed 16-bit volume value.
/// UAC2 specifies 1/256 dB increments (`0x8000` represents negative infinity / silence).
pub fn db_to_uac2_q8_8(db: f32) -> i16 {
    if db <= -96.0 {
        return i16::MIN; // 0x8000 = silence per UAC2 spec
    }
    let clamped = db.clamp(-96.0, 0.0);
    (clamped * 256.0).round() as i16
}

/// Parses an asynchronous USB Audio feedback packet into samples-per-microframe (16.16 format
/// for High-Speed USB 2.0 4-byte packets, or 10.14 format for Full-Speed 3-byte packets).
pub fn parse_async_feedback_samples_per_frame(packet: &[u8]) -> Option<f64> {
    match packet.len() {
        4 => {
            // High-Speed UAC2 16.16 fixed point (samples per 125us microframe)
            let raw = u32::from_le_bytes([packet[0], packet[1], packet[2], packet[3]]);
            if raw == 0 {
                return None;
            }
            Some((raw as f64) / 65_536.0)
        }
        3 => {
            // Full-Speed 10.14 fixed point (samples per 1ms frame)
            let raw = (packet[0] as u32)
                | ((packet[1] as u32) << 8)
                | ((packet[2] as u32) << 16);
            if raw == 0 {
                return None;
            }
            Some((raw as f64) / 16_384.0)
        }
        _ => None,
    }
}

/// Fractional sample accumulator driven by async feedback (or nominal sample rate).
#[derive(Debug, Clone)]
pub struct AsyncFeedbackAccumulator {
    pub nominal_samples_per_pkt: f64,
    pub smoothed_samples_per_pkt: f64,
    pub fractional_carry: f64,
    pub feedback_packets_received: u64,
}

impl AsyncFeedbackAccumulator {
    pub fn new(sample_rate_hz: u32, packets_per_second: u32) -> Self {
        let nominal = (sample_rate_hz as f64) / (packets_per_second.max(1) as f64);
        Self {
            nominal_samples_per_pkt: nominal,
            smoothed_samples_per_pkt: nominal,
            fractional_carry: 0.0,
            feedback_packets_received: 0,
        }
    }

    /// Incorporates an async feedback measurement with tight +/- 5% sanity bounds to reject
    /// malformed USB packets without causing pitch glitches.
    pub fn update_from_feedback(&mut self, measured_samples_per_pkt: f64) -> bool {
        let min_ok = self.nominal_samples_per_pkt * 0.95;
        let max_ok = self.nominal_samples_per_pkt * 1.05;
        if measured_samples_per_pkt < min_ok || measured_samples_per_pkt > max_ok {
            return false;
        }
        // Light exponential smoothing (alpha = 0.25) for jitter rejection
        self.smoothed_samples_per_pkt =
            self.smoothed_samples_per_pkt * 0.75 + measured_samples_per_pkt * 0.25;
        self.feedback_packets_received = self.feedback_packets_received.saturating_add(1);
        true
    }

    /// Returns the integer sample frame count to pack into the next isochronous packet.
    pub fn next_packet_frame_count(&mut self) -> usize {
        let total = self.smoothed_samples_per_pkt + self.fractional_carry;
        let whole = total.floor().max(1.0);
        self.fractional_carry = total - whole;
        whole as usize
    }
}

#[cfg(target_os = "android")]
pub mod linux_usbfs {
    use super::*;

    // Linux uapi/linux/usbdevice_fs.h ioctl numbers for aarch64/x86_64 Android kernels.
    const USBDEVFS_CONTROL: usize = 0xC018_5500;
    const USBDEVFS_SETINTERFACE: usize = 0x8008_5504;
    const USBDEVFS_SUBMITURB: usize = 0x8038_550A;
    const USBDEVFS_DISCARDURB: usize = 0x0000_550B;
    const USBDEVFS_REAPURBNDELAY: usize = 0x4008_550D;
    const USBDEVFS_CLAIMINTERFACE: usize = 0x8004_550F;
    const USBDEVFS_RELEASEINTERFACE: usize = 0x8004_5510;
    const USBDEVFS_DISCONNECT_CLAIM: usize = 0x8108_551B;
    const USBDEVFS_DISCONNECT_CLAIM_EXCEPT_DRIVER: u32 = 0x02;

    pub const USBDEVFS_URB_TYPE_ISO: u8 = 0;
    pub const USBDEVFS_URB_ISO_ASAP: u32 = 0x02;

    #[repr(C)]
    pub struct UsbDevFsCtrlTransfer {
        pub b_request_type: u8,
        pub b_request: u8,
        pub w_value: u16,
        pub w_index: u16,
        pub w_length: u16,
        pub timeout: u32,
        pub data: *mut c_void,
    }

    #[repr(C)]
    pub struct UsbDevFsSetInterface {
        pub interface: u32,
        pub altsetting: u32,
    }

    #[repr(C)]
    pub struct UsbDevFsDisconnectClaim {
        pub interface: u32,
        pub flags: u32,
        pub driver: [u8; 256],
    }

    #[repr(C)]
    #[derive(Clone, Copy, Default)]
    pub struct UsbDevFsIsoPacketDesc {
        pub length: u32,
        pub actual_length: u32,
        pub status: u32,
    }

    #[repr(C)]
    pub struct UsbDevFsUrb {
        pub urb_type: u8,
        pub endpoint: u8,
        pub status: i32,
        pub flags: u32,
        pub buffer: *mut c_void,
        pub buffer_length: i32,
        pub actual_length: i32,
        pub start_frame: i32,
        pub number_of_packets: i32,
        pub error_count: i32,
        pub signr: u32,
        pub usercontext: *mut c_void,
        pub iso_frame_desc: [UsbDevFsIsoPacketDesc; 8],
    }

    extern "C" {
        fn ioctl(fd: i32, request: usize, ...) -> i32;
        fn close(fd: i32) -> i32;
    }

    pub fn close_fd(fd: i32) {
        if fd >= 0 {
            unsafe {
                let _ = close(fd);
            }
        }
    }

    /// Detaches any Android kernel `snd-usb-audio` driver on `interface` and claims it exclusively.
    pub fn detach_and_claim_interface(fd: i32, interface: u8) -> Result<(), i32> {
        let mut dc = UsbDevFsDisconnectClaim {
            interface: interface as u32,
            flags: USBDEVFS_DISCONNECT_CLAIM_EXCEPT_DRIVER,
            driver: [0u8; 256],
        };
        let driver_name = b"usbfs";
        dc.driver[..driver_name.len()].copy_from_slice(driver_name);
        let rc = unsafe { ioctl(fd, USBDEVFS_DISCONNECT_CLAIM, &mut dc as *mut _) };
        if rc == 0 {
            return Ok(());
        }
        // Fallback to standard claim if kernel driver was not attached
        let mut iface_u32 = interface as u32;
        let rc2 = unsafe { ioctl(fd, USBDEVFS_CLAIMINTERFACE, &mut iface_u32 as *mut _) };
        if rc2 == 0 { Ok(()) } else { Err(rc2) }
    }

    pub fn release_interface(fd: i32, interface: u8) {
        let mut iface_u32 = interface as u32;
        unsafe {
            let _ = ioctl(fd, USBDEVFS_RELEASEINTERFACE, &mut iface_u32 as *mut _);
        }
    }

    pub fn set_interface_alt(fd: i32, interface: u8, alt_setting: u8) -> Result<(), i32> {
        let mut req = UsbDevFsSetInterface {
            interface: interface as u32,
            altsetting: alt_setting as u32,
        };
        let rc = unsafe { ioctl(fd, USBDEVFS_SETINTERFACE, &mut req as *mut _) };
        if rc == 0 { Ok(()) } else { Err(rc) }
    }

    pub fn control_transfer(
        fd: i32,
        request_type: u8,
        request: u8,
        value: u16,
        index: u16,
        data: &mut [u8],
        timeout_ms: u32,
    ) -> Result<usize, i32> {
        let mut ctrl = UsbDevFsCtrlTransfer {
            b_request_type: request_type,
            b_request: request,
            w_value: value,
            w_index: index,
            w_length: data.len() as u16,
            timeout: timeout_ms,
            data: data.as_mut_ptr() as *mut c_void,
        };
        let rc = unsafe { ioctl(fd, USBDEVFS_CONTROL, &mut ctrl as *mut _) };
        if rc >= 0 { Ok(rc as usize) } else { Err(rc) }
    }

    /// Reads the active USB Configuration Descriptor (header + full wTotalLength payload).
    pub fn read_active_config_descriptor(fd: i32) -> Result<Vec<u8>, i32> {
        let mut hdr = [0u8; 9];
        control_transfer(
            fd,
            USB_REQ_TYPE_STD_DEV_IN,
            USB_REQ_GET_DESCRIPTOR,
            (crate::descriptor::USB_DT_CONFIG as u16) << 8,
            0,
            &mut hdr,
            500,
        )?;
        let total_len = u16::from_le_bytes([hdr[2], hdr[3]]) as usize;
        if total_len < 9 || total_len > 8192 {
            return Err(-22);
        }
        let mut full = vec![0u8; total_len];
        let n = control_transfer(
            fd,
            USB_REQ_TYPE_STD_DEV_IN,
            USB_REQ_GET_DESCRIPTOR,
            (crate::descriptor::USB_DT_CONFIG as u16) << 8,
            0,
            &mut full,
            500,
        )?;
        full.truncate(n);
        Ok(full)
    }

    /// Sets UAC2 Clock Source sample frequency (`CS_SAM_FREQ_CONTROL`).
    pub fn set_uac2_sample_rate(
        fd: i32,
        control_iface: u8,
        clock_source_id: u8,
        sample_rate_hz: u32,
    ) -> Result<(), i32> {
        let mut rate_le = sample_rate_hz.to_le_bytes();
        let w_value = (UAC2_CS_SAM_FREQ_CONTROL as u16) << 8;
        let w_index = ((clock_source_id as u16) << 8) | (control_iface as u16);
        control_transfer(
            fd,
            USB_REQ_TYPE_CLASS_IFACE_OUT,
            UAC2_CS_CUR,
            w_value,
            w_index,
            &mut rate_le,
            500,
        )?;
        Ok(())
    }

    /// Sets UAC2 Feature Unit master volume (channel 0) in Q8.8 dB.
    pub fn set_uac2_feature_volume_db(
        fd: i32,
        control_iface: u8,
        feature_unit_id: u8,
        volume_db: f32,
    ) -> Result<(), i32> {
        let mut vol_le = db_to_uac2_q8_8(volume_db).to_le_bytes();
        let w_value = (UAC2_FU_VOLUME_CONTROL as u16) << 8; // channel 0 = master
        let w_index = ((feature_unit_id as u16) << 8) | (control_iface as u16);
        control_transfer(
            fd,
            USB_REQ_TYPE_CLASS_IFACE_OUT,
            UAC2_CS_CUR,
            w_value,
            w_index,
            &mut vol_le,
            500,
        )?;
        Ok(())
    }

    /// Sets UAC2 Feature Unit master mute state.
    pub fn set_uac2_feature_mute(
        fd: i32,
        control_iface: u8,
        feature_unit_id: u8,
        muted: bool,
    ) -> Result<(), i32> {
        let mut mute_byte = [if muted { 1u8 } else { 0u8 }];
        let w_value = (UAC2_FU_MUTE_CONTROL as u16) << 8;
        let w_index = ((feature_unit_id as u16) << 8) | (control_iface as u16);
        control_transfer(
            fd,
            USB_REQ_TYPE_CLASS_IFACE_OUT,
            UAC2_CS_CUR,
            w_value,
            w_index,
            &mut mute_byte,
            500,
        )?;
        Ok(())
    }

    fn ioctl_result(rc: i32) -> i32 {
        if rc >= 0 {
            rc
        } else {
            let err = std::io::Error::last_os_error().raw_os_error().unwrap_or(1);
            -err.abs()
        }
    }

    pub unsafe fn submit_urb(fd: i32, urb: *mut UsbDevFsUrb) -> i32 {
        ioctl_result(ioctl(fd, USBDEVFS_SUBMITURB, urb))
    }

    pub unsafe fn discard_urb(fd: i32, urb: *mut UsbDevFsUrb) -> i32 {
        ioctl_result(ioctl(fd, USBDEVFS_DISCARDURB, urb))
    }

    pub unsafe fn reap_urb_ndelay(fd: i32, urb_out: *mut *mut UsbDevFsUrb) -> i32 {
        ioctl_result(ioctl(fd, USBDEVFS_REAPURBNDELAY, urb_out))
    }
}
