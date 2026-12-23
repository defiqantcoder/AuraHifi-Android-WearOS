---
trigger: always_on
description: Hard technical invariants for VibePlay (AuraHiFi Android & Wear OS) covering Wear Data Layer pairing, USB-C DAC FD handoff, safe volume floor, Rust NDK cross-compilation, and NDK pinning.
---

# VibePlay Technical Invariants

- **Shared `applicationId`**: `:app` and `:wear` must both declare `applicationId = "com.vibeplay.aurahifi"` so Wear OS Data Layer (`MessageClient`, `DataClient`, `ChannelClient`) pairs the phone and watch apps.
- **USB-C DAC FD Handoff**: Never call `UsbDeviceConnection.claimInterface()` in Kotlin. Duplicate the file descriptor via `ParcelFileDescriptor.fromFd(conn.fileDescriptor).detachFd()`, keep the `UsbDeviceConnection` alive until native teardown completes, and let Rust `usbfs` (`USBDEVFS_DISCONNECT_CLAIM`) own the USB interface.
- **Safe DAC Startup Volume**: Enforce a `-40.0 dB` (Q8.8) startup volume floor in the UAC2 transport before isochronous audio streaming starts.
- **Zero-Proc-Macro Native Rust Crate**: Keep `:native:uac2-transport` free of proc-macro and `build.rs` dependencies so Android cross-compilation succeeds on Windows hosts where executing freshly compiled unsigned `.exe` binaries is blocked (`os error 5`).
- **NDK Pinning**: Pin `ndkVersion = "27.2.12479018"` in Android modules (`:app`, `:wear`, `:core:audio`) and do not set `ndk.dir` in `local.properties`.
- **Zero Hardcoded UI Copy or Demo Tracks**: Put all user-facing strings in `strings.xml` and never ship hardcoded demo tracks in the player.
- **HTTP & Redirect Hygiene**: Reject cleartext `http://` redirect targets **before** checking `AddonRegistry.allowedHosts`; restrict Local AI cleartext `http://` strictly to `127.0.0.1` / `localhost`.
- **Room Updates**: Prefer `@Upsert` or targeted SQL `UPDATE` queries over `OnConflictStrategy.REPLACE` on tables with history/counter columns so sibling fields and foreign keys are preserved.
- **No Cloud Backup**: Keep `android:allowBackup="false"` on both `:app` and `:wear`.
