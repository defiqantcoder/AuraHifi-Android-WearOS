param(
    [string]$NdkHome = "$env:LOCALAPPDATA\Android\Sdk\ndk\27.2.12479018",
    [int]$ApiLevel = 28
)

$ErrorActionPreference = 'Stop'
$crateDir = $PSScriptRoot
$jniLibsDir = Join-Path $crateDir "jniLibs"

$cargoNdk = Get-Command cargo-ndk -ErrorAction SilentlyContinue
if ($cargoNdk) {
    Write-Output "Building arm64-v8a & x86_64 via cargo-ndk..."
    $env:ANDROID_NDK_HOME = $NdkHome
    Push-Location $crateDir
    cargo ndk -t arm64-v8a -t x86_64 -p $ApiLevel -o $jniLibsDir build --release
    Pop-Location
} else {
    Write-Output "cargo-ndk not found; cross-compiling directly with Android NDK clang linker..."
    $toolchainBin = Join-Path $NdkHome "toolchains\llvm\prebuilt\windows-x86_64\bin"
    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = Join-Path $toolchainBin "aarch64-linux-android$ApiLevel-clang.cmd"
    $env:CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER = Join-Path $toolchainBin "x86_64-linux-android$ApiLevel-clang.cmd"
    $env:AR_aarch64_linux_android = Join-Path $toolchainBin "llvm-ar.exe"
    $env:AR_x86_64_linux_android = Join-Path $toolchainBin "llvm-ar.exe"
    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS = "-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"
    $env:CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS = "-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"

    Push-Location $crateDir
    cargo build --release --target aarch64-linux-android
    cargo build --release --target x86_64-linux-android
    Pop-Location

    New-Item -ItemType Directory -Force -Path (Join-Path $jniLibsDir "arm64-v8a"), (Join-Path $jniLibsDir "x86_64") | Out-Null
    Copy-Item (Join-Path $crateDir "target\aarch64-linux-android\release\libvibeplay_uac2_transport.so") (Join-Path $jniLibsDir "arm64-v8a\libvibeplay_uac2_transport.so") -Force
    Copy-Item (Join-Path $crateDir "target\x86_64-linux-android\release\libvibeplay_uac2_transport.so") (Join-Path $jniLibsDir "x86_64\libvibeplay_uac2_transport.so") -Force
}

Write-Output "Native UAC2 libraries staged in $jniLibsDir"
