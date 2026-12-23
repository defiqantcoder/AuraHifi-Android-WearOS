<div align="center">
  <img src="app/src/main/res/drawable-nodpi/ic_launcher_foreground.png" alt="AuraHiFi Mascot Icon" width="128" height="128" />
  <h1>AuraHiFi (VibePlay) — Android & Wear OS</h1>
  <p><strong>A lean, tactile, bit-perfect audiophile music player for Android & Wear OS with direct Rust USB DAC transport, modular spatial DSP, Smart Playlists, and On-Command Aura Wrapped.</strong></p>

  <p>
    <a href="https://github.com/defiqantcoder/AuraHifi-Android-WearOS/actions/workflows/ci.yml">
      <img src="https://github.com/defiqantcoder/AuraHifi-Android-WearOS/actions/workflows/ci.yml/badge.svg" alt="CI Status" />
    </a>
    <img src="https://img.shields.io/badge/Android-API%2028%2B-52C49A?style=flat" alt="Android API 28+" />
    <img src="https://img.shields.io/badge/Wear%20OS-API%2030%2B-E89B3C?style=flat" alt="Wear OS API 30+" />
    <img src="https://img.shields.io/badge/Rust-Native%20UAC2%20%26%20DSP-ECEFF4?style=flat" alt="Rust Native" />
  </p>
</div>

---

## Highlights

- **Bit-Perfect USB-C DAC Playback**:
  - Prioritizes **Android 14+ `AudioMixerAttributes` (`MIXER_BEHAVIOR_BIT_PERFECT`)** for reliable, skipping-free USB DAC output.
  - Includes an opt-in **Direct `usbfs` UAC2 Engine** (`:native:uac2-transport`) written in zero-dependency Rust with IAD/clock/feature-unit descriptor parsing, `-40.0 dB` safe startup volume floor, lock-free SPSC ring buffer, async feedback tracking, and honest xrun/drop telemetry.
- **Modular Spatial Audio & EQ Add-On (`:native:spatial-addon`)**:
  - Pure-Rust, zero-dependency DSP add-on compiled for `arm64-v8a` supporting **10-band `f64` RBJ Parametric EQ**, **AutoEQ / Oratory1990 Harman 2018 profiles**, **BS2B Headphone Crossfeed** (`Default`, `CMoy`, `Jan Meier`), and **SADIE II D1 SOFA HRTF** binaural virtualization.
  - Strictly bit-transparent when bypassed; toggling any DSP immediately transitions `SignalPath` telemetry between `DIRECT_USB_BIT_PERFECT` and `DSP_PROCESSED`.
- **Tactile Instrument Android App (`:app`)**:
  - Matte carbon (`#0E0F11`), OLED black, and Daylight surface themes with JetBrains Mono tabular numerals.
  - **UAPP-inspired Library Hub & Detail Screens**: 7-tab Library (`Tracks`, `Albums`, `Artists`, `Genres`, `Folders`, `Favorites`, `Playlists`), Album Detail with disc-grouped song selection and real LRU-cached cover art, Artist discography view, multi-select batch actions, `TrackActionSheet`, and Technical Audio Specs dialog.
  - **Now Playing & Diagnostics**: Framed sleeve, toggleable hairline visualizer, synced `.lrc` lyrics, queue drawer, sleep timer, and Signal Path & DAC switcher sheet.
  - **Full Background & Peripheral Controls**: Foreground `MediaLibraryService` with `WAKE_LOCK` / `C.WAKE_MODE_LOCAL`, Android Auto browse tree, lock-screen controls, notification shade controls, and Pixel Buds touch gestures (play/pause, next, previous).
- **Smart Playlists & Offline-First Add-Ons**:
  - Acoustic rule builder (BPM, danceability, energy, harmonic key/scale, play count, lossless/favorites) + natural-language SQLite query bar.
  - Optional user-supplied Gemini API key encrypted in hardware-backed **Android Keystore (`AES-256-GCM`)**.
  - Permission Audit modal and explicit opt-in consent gates for network-capable add-ons (`Lyrics & Art Fetcher`, `MusicBrainz Metadata Enricher`).
- **On-Command "Aura Wrapped"**:
  - Instant listening recap for any timeframe (`7D`, `30D`, `Year`, `All`, `Custom`) with overview stats, daily streaks, lossless/hi-res/bit-perfect telemetry, output hardware breakdown, Canvas hour/day histograms, top artists/albums/tracks, "Save Top Tracks" playlist export, and shareable PNG summary card.
- **Wear OS Companion (`:wear`)**:
  - Pure `#000000` OLED UI for Pixel Watch with **`SwipeDismissableNavHost`**, 3-page swipeable `HorizontalPager` (`Browse Hub` ← `Now Playing` → `Volume & DAC`), rotary-crown scrolling, drill-down library browsing, and automatic phone-to-watch launching (`RemoteActivityHelper` + `MessageClient`).

---

## Architecture

| Module | Purpose |
| :--- | :--- |
| `:app` | Android phone app (Jetpack Compose, Material 3, Media3 `MediaLibraryService`, Android Auto) |
| `:wear` | Wear OS companion app (Compose for Wear OS, Horologist, Wearable Data Layer) |
| `:core:model` | Shared Kotlin data models (`Track`, `Album`, `Artist`, `SignalPath`, `DacDevice`, `SmartPlaylistQuery`, `AddonManifest`) |
| `:core:database` | Room SQLite schema (WAL), SAF folder scanner, queue & M3U8 playlist managers, play history, `WrappedRepository`, smart playlist engine |
| `:core:audio` | `VibePlayAudioEngine`, `AndroidDacMonitor`, `Android14MixerConfigurator`, `SignalPathEvaluator`, `SleepTimerController`, JNI bridges |
| `:core:sync` | Phone ↔ Watch Wearable Data Layer protocol (`MessageClient` + `DataClient`) and JSON codecs |
| `:native:uac2-transport` | Zero-dependency Rust `cdylib` for direct `usbfs` UAC2 USB DAC streaming (`arm64-v8a`, `x86_64`) |
| `:native:spatial-addon` | Zero-dependency Rust `cdylib` for PEQ, AutoEQ, BS2B, and SADIE D1 SOFA HRTF (`arm64-v8a`) |

### Key Technical Invariants
- **Shared `applicationId`**: `:app` and `:wear` both use `com.vibeplay.aurahifi` so Wearable Data Layer pairs them automatically.
- **USB FD Handoff**: Kotlin never calls `UsbDeviceConnection.claimInterface()`. Instead, it duplicates the FD via `ParcelFileDescriptor.fromFd(...).detachFd()`, keeps `UsbDeviceConnection` alive until native teardown finishes, and lets Rust `usbfs` (`USBDEVFS_DISCONNECT_CLAIM`) own the interface.
- **Safe Startup Volume**: Direct UAC2 enforces a `-40.0 dB` (Q8.8) attenuation floor before streaming starts.
- **Zero-Proc-Macro Rust Crates**: Both native crates remain free of external / proc-macro / `build.rs` dependencies for reliable cross-compilation across Linux, macOS, and restricted Windows hosts.
- **Localization & Zero Demo Tracks**: All user-facing strings live in `strings.xml`, and no hardcoded demo tracks are bundled.

---

## Building from Source

### Prerequisites
- **JDK 17**
- **Android SDK** (`compileSdk 35`, `build-tools 35.0.0`, **NDK `27.2.12479018`**)
- **Rust** (`stable`) with Android targets:
  ```bash
  rustup target add aarch64-linux-android x86_64-linux-android
  ```

### Build Native Rust Libraries (Optional — Pre-staged `jniLibs` Included)
**Windows (PowerShell):**
```powershell
.\native\uac2-transport\build-android.ps1
.\native\spatial-addon\build-android.ps1
```

**Linux / macOS:**
See [`.github/workflows/ci.yml`](.github/workflows/ci.yml) for the NDK clang linker commands.

### Run Unit Tests & Assemble Debug APKs
**Linux / macOS:**
```bash
./gradlew testDebugUnitTest assembleDebug
```

**Windows (PowerShell):**
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

Outputs:
- `app/build/outputs/apk/debug/app-debug.apk`
- `wear/build/outputs/apk/debug/wear-debug.apk`

---

## CI & Security

- **GitHub Actions CI** ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)): Runs `cargo test` for both native Rust crates, cross-compiles Android `.so` libraries with NDK `27.2.12479018`, executes all Gradle JVM unit tests, and uploads `app-debug.apk` and `wear-debug.apk` artifacts.
- **Dependabot** ([`.github/dependabot.yml`](.github/dependabot.yml)): Weekly grouped updates for GitHub Actions, Gradle, and Cargo, with `ignore` guards preventing breaking major toolchain/SDK bumps until coordinated upgrades are planned.
- **Privacy & Security**: `android:allowBackup="false"` on `:app`; optional Gemini API keys are encrypted in hardware-backed `AndroidKeyStore`; all network-capable add-ons default to disabled.

---

## Documentation

- [`AGENTS.md`](AGENTS.md) — Repository architecture and non-negotiable rules
- [`vibeplay_android_specification.md`](vibeplay_android_specification.md) — Android specification
- [`vibeplay_wear_os_spec.md`](vibeplay_wear_os_spec.md) — Wear OS specification
- [`vibeplay_schema_and_kotlin_interfaces.md`](vibeplay_schema_and_kotlin_interfaces.md) — Database schema and Kotlin contracts
