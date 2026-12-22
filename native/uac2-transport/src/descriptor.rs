//! USB Audio Class 2.0 (UAC2) configuration descriptor parser:
//! - Interface Association Descriptors (IAD)
//! - Clock Sources (0x0A) & Clock Selectors (0x0B)
//! - Feature Units (0x06) with volume/mute channel controls
//! - AudioStreaming Alternate Settings (format type, subslot size, bit resolution)
//! - Isochronous Data OUT & Asynchronous Feedback IN endpoints

pub const USB_DT_CONFIG: u8 = 0x02;
pub const USB_DT_INTERFACE: u8 = 0x04;
pub const USB_DT_ENDPOINT: u8 = 0x05;
pub const USB_DT_INTERFACE_ASSOCIATION: u8 = 0x0B;
pub const USB_DT_CS_INTERFACE: u8 = 0x24;

pub const USB_CLASS_AUDIO: u8 = 0x01;
pub const UAC_SUBCLASS_AUDIOCONTROL: u8 = 0x01;
pub const UAC_SUBCLASS_AUDIOSTREAMING: u8 = 0x02;
pub const UAC2_PROTOCOL: u8 = 0x20;

pub const UAC2_CS_FEATURE_UNIT: u8 = 0x06;
pub const UAC2_CS_CLOCK_SOURCE: u8 = 0x0A;
pub const UAC2_CS_CLOCK_SELECTOR: u8 = 0x0B;
pub const UAC2_AS_GENERAL: u8 = 0x01;
pub const UAC2_AS_FORMAT_TYPE: u8 = 0x02;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Uac2ClockSource {
    pub unit_id: u8,
    pub attributes: u8,
    pub controls: u8,
    pub supports_freq_write: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Uac2ClockSelector {
    pub unit_id: u8,
    pub clock_pin_ids: Vec<u8>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Uac2FeatureUnit {
    pub unit_id: u8,
    pub source_id: u8,
    pub master_controls: u32,
    pub supports_mute: bool,
    pub supports_volume: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Uac2AltSetting {
    pub interface_number: u8,
    pub alternate_setting: u8,
    pub terminal_link: u8,
    pub channels: u8,
    pub subslot_size_bytes: u8,
    pub bit_resolution: u8,
    pub data_endpoint: Option<u8>,
    pub data_max_packet_size: u16,
    pub data_interval: u8,
    pub feedback_endpoint: Option<u8>,
    pub feedback_max_packet_size: u16,
    pub is_async: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Uac2Topology {
    pub has_audio_iad: bool,
    pub control_interface: Option<u8>,
    pub clock_sources: Vec<Uac2ClockSource>,
    pub clock_selectors: Vec<Uac2ClockSelector>,
    pub feature_units: Vec<Uac2FeatureUnit>,
    pub streaming_alt_settings: Vec<Uac2AltSetting>,
}

impl Uac2Topology {
    /// Parses a raw USB configuration descriptor blob into UAC2 topology primitives.
    pub fn parse_config_descriptor(raw: &[u8]) -> Self {
        let mut topo = Self::default();
        let mut idx = 0usize;
        let mut current_iface_class = 0u8;
        let mut current_iface_subclass = 0u8;
        let mut current_alt: Option<Uac2AltSetting> = None;

        while idx + 2 <= raw.len() {
            let b_len = raw[idx] as usize;
            let b_type = raw[idx + 1];
            if b_len < 2 || idx + b_len > raw.len() {
                break;
            }
            let desc = &raw[idx..idx + b_len];

            match b_type {
                USB_DT_INTERFACE_ASSOCIATION if b_len >= 8 => {
                    if desc[4] == USB_CLASS_AUDIO && desc[6] == UAC2_PROTOCOL {
                        topo.has_audio_iad = true;
                    }
                }
                USB_DT_INTERFACE if b_len >= 9 => {
                    if let Some(alt) = current_alt.take() {
                        topo.streaming_alt_settings.push(alt);
                    }
                    let iface_num = desc[2];
                    let alt_num = desc[3];
                    current_iface_class = desc[5];
                    current_iface_subclass = desc[6];

                    if current_iface_class == USB_CLASS_AUDIO
                        && current_iface_subclass == UAC_SUBCLASS_AUDIOCONTROL
                    {
                        topo.control_interface = Some(iface_num);
                    } else if current_iface_class == USB_CLASS_AUDIO
                        && current_iface_subclass == UAC_SUBCLASS_AUDIOSTREAMING
                        && alt_num > 0
                    {
                        current_alt = Some(Uac2AltSetting {
                            interface_number: iface_num,
                            alternate_setting: alt_num,
                            terminal_link: 0,
                            channels: 2,
                            subslot_size_bytes: 3,
                            bit_resolution: 24,
                            data_endpoint: None,
                            data_max_packet_size: 512,
                            data_interval: 1,
                            feedback_endpoint: None,
                            feedback_max_packet_size: 4,
                            is_async: false,
                        });
                    }
                }
                USB_DT_CS_INTERFACE if b_len >= 4 && current_iface_class == USB_CLASS_AUDIO => {
                    let subtype = desc[2];
                    if current_iface_subclass == UAC_SUBCLASS_AUDIOCONTROL {
                        match subtype {
                            UAC2_CS_CLOCK_SOURCE if b_len >= 8 => {
                                let controls = desc[5];
                                topo.clock_sources.push(Uac2ClockSource {
                                    unit_id: desc[3],
                                    attributes: desc[4],
                                    controls,
                                    // Bits 1..0 == 0b11 indicates host-programmable sampling freq
                                    supports_freq_write: (controls & 0x03) == 0x03,
                                });
                            }
                            UAC2_CS_CLOCK_SELECTOR if b_len >= 6 => {
                                let num_pins = desc[4] as usize;
                                let mut pins = Vec::new();
                                for p in 0..num_pins {
                                    if 5 + p < b_len {
                                        pins.push(desc[5 + p]);
                                    }
                                }
                                topo.clock_selectors.push(Uac2ClockSelector {
                                    unit_id: desc[3],
                                    clock_pin_ids: pins,
                                });
                            }
                            UAC2_CS_FEATURE_UNIT if b_len >= 9 => {
                                let master = u32::from_le_bytes([
                                    desc[5],
                                    desc[6],
                                    desc[7],
                                    desc[8],
                                ]);
                                topo.feature_units.push(Uac2FeatureUnit {
                                    unit_id: desc[3],
                                    source_id: desc[4],
                                    master_controls: master,
                                    supports_mute: (master & 0x03) == 0x03,
                                    supports_volume: ((master >> 2) & 0x03) == 0x03,
                                });
                            }
                            _ => {}
                        }
                    } else if current_iface_subclass == UAC_SUBCLASS_AUDIOSTREAMING {
                        match subtype {
                            UAC2_AS_GENERAL if b_len >= 11 => {
                                if let Some(ref mut alt) = current_alt {
                                    alt.terminal_link = desc[3];
                                    alt.channels = desc[10].max(1);
                                }
                            }
                            UAC2_AS_FORMAT_TYPE if b_len >= 6 => {
                                if let Some(ref mut alt) = current_alt {
                                    alt.subslot_size_bytes = desc[4].max(1);
                                    alt.bit_resolution = desc[5];
                                }
                            }
                            _ => {}
                        }
                    }
                }
                USB_DT_ENDPOINT if b_len >= 7 => {
                    if let Some(ref mut alt) = current_alt {
                        let ep_addr = desc[2];
                        let bm_attrs = desc[3];
                        let max_packet = u16::from_le_bytes([desc[4], desc[5]]) & 0x07FF;
                        let interval = desc[6];
                        let is_in = (ep_addr & 0x80) != 0;
                        let transfer_type = bm_attrs & 0x03;
                        let sync_type = (bm_attrs >> 2) & 0x03;
                        let usage_type = (bm_attrs >> 4) & 0x03;

                        // Isochronous endpoints (transfer_type == 0x01)
                        if transfer_type == 0x01 {
                            if !is_in && alt.data_endpoint.is_none() {
                                alt.data_endpoint = Some(ep_addr);
                                alt.data_max_packet_size = max_packet.max(64);
                                alt.data_interval = interval.max(1);
                                // sync_type == 0x01 => Asynchronous
                                alt.is_async = sync_type == 0x01;
                            } else if is_in && usage_type == 0x01 {
                                alt.feedback_endpoint = Some(ep_addr);
                                alt.feedback_max_packet_size = max_packet.max(3);
                            }
                        }
                    }
                }
                _ => {}
            }

            idx += b_len;
        }

        if let Some(alt) = current_alt.take() {
            topo.streaming_alt_settings.push(alt);
        }

        topo
    }

    /// Returns the first host-programmable clock source (or first clock source if read-only).
    pub fn primary_clock_source_id(&self) -> Option<u8> {
        self.clock_sources
            .iter()
            .find(|c| c.supports_freq_write)
            .or_else(|| self.clock_sources.first())
            .map(|c| c.unit_id)
    }

    /// Returns the first feature unit supporting hardware volume or mute control.
    pub fn primary_volume_feature_unit(&self) -> Option<&Uac2FeatureUnit> {
        self.feature_units
            .iter()
            .find(|f| f.supports_volume || f.supports_mute)
            .or_else(|| self.feature_units.first())
    }

    /// Selects the highest-fidelity AudioStreaming alternate setting matching `target_bit_depth`
    /// and `target_channels` (preferring async feedback endpoints when tied).
    pub fn select_alt_setting(
        &self,
        target_bit_depth: u8,
        target_channels: u8,
    ) -> Option<&Uac2AltSetting> {
        self.streaming_alt_settings
            .iter()
            .filter(|a| a.data_endpoint.is_some())
            .max_by_key(|a| {
                let exact_bits = if a.bit_resolution == target_bit_depth { 100 } else { 0 };
                let enough_bits = if a.bit_resolution >= target_bit_depth { 50 } else { 0 };
                let exact_ch = if a.channels == target_channels { 20 } else { 0 };
                let async_bonus = if a.is_async && a.feedback_endpoint.is_some() { 10 } else { 0 };
                exact_bits + enough_bits + exact_ch + async_bonus + (a.bit_resolution as i32)
            })
    }
}
