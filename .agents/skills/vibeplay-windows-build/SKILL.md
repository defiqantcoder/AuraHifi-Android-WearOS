---
name: vibeplay-windows-build
description: >-
  Windows PowerShell 5.1 build, native Rust Android cross-compilation, and Gradle
  verification runbook for the VibePlay (AuraHiFi Android & Wear OS) repository.
  Use when building APKs, compiling `:native:uac2-transport`, or running Gradle unit tests.
---

# VibePlay Windows Build & Verification Runbook

## 1. Environment Variables (Required per PowerShell Session)

Every `run_command` call starts a fresh Windows PowerShell 5.1 session. Set the local JDK 17 and Android SDK paths before invoking Gradle:

```powershell
$env:JAVA_HOME = "$env:LOCALAPPDATA\VibePlayTools\jdk-17"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_SDK_ROOT = "$env:LOCALAPPDATA\Android\Sdk"
```

Do **not** set `$ErrorActionPreference = 'Stop'` around native tools (`java`, `gradle`, `sdkmanager`, `cargo`) because informational stderr output will terminate PowerShell 5.1 scripts prematurely.

## 2. Rebuild Native Rust UAC2 Transport (`:native:uac2-transport`)

Whenever Rust sources under `native/uac2-transport/src/` change, cross-compile for `arm64-v8a` and `x86_64` using the NDK clang linker script (which works even when `cargo-ndk` or host `.exe` execution is blocked):

```powershell
.\native\uac2-transport\build-android.ps1
```

Verify that both `.so` libraries are updated under `native/uac2-transport/jniLibs/arm64-v8a/libvibeplay_uac2_transport.so` and `native/uac2-transport/jniLibs/x86_64/libvibeplay_uac2_transport.so`.

## 3. Run Unit Tests & Assemble Debug APKs

```powershell
$env:JAVA_HOME = "$env:LOCALAPPDATA\VibePlayTools\jdk-17"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_SDK_ROOT = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat testDebugUnitTest assembleDebug
```

Expected outputs on success:
- `app/build/outputs/apk/debug/app-debug.apk`
- `wear/build/outputs/apk/debug/wear-debug.apk`

## 4. 16 KB Release Alignment (`zipalign`)

On Android build-tools 36.0.0, `zipalign -f -p -P 16 4` fails (`'-P <pagesize_kb>' and '-p' cannot be used in combination`). Use `-P 16` without `-p`:

```powershell
& "$env:ANDROID_HOME\build-tools\36.0.0\zipalign.exe" -f -P 16 4 <in.apk> <out.apk>
& "$env:ANDROID_HOME\build-tools\36.0.0\zipalign.exe" -c -P 16 4 <out.apk>
```
