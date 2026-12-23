param(
    [string]$NdkHome = "$env:LOCALAPPDATA\Android\Sdk\ndk\27.2.12479018",
    [int]$ApiLevel = 28
)

$crateDir = $PSScriptRoot
$jniLibsDir = Join-Path $crateDir "jniLibs"

$cargoNdk = Get-Command cargo-ndk -ErrorAction SilentlyContinue
if ($cargoNdk) {
    Write-Output "Building arm64-v8a via cargo-ndk..."
    $env:ANDROID_NDK_HOME = $NdkHome
    Push-Location $crateDir
    cargo ndk -t arm64-v8a -p $ApiLevel -o $jniLibsDir build --release
    $buildExit = $LASTEXITCODE
    Pop-Location
    if ($buildExit -ne 0) { exit $buildExit }
} else {
    Write-Output "cargo-ndk not found; cross-compiling arm64-v8a directly with Android NDK clang linker..."
    $toolchainBin = Join-Path $NdkHome "toolchains\llvm\prebuilt\windows-x86_64\bin"
    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = Join-Path $toolchainBin "aarch64-linux-android$ApiLevel-clang.cmd"
    $env:AR_aarch64_linux_android = Join-Path $toolchainBin "llvm-ar.exe"
    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS = "-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"

    Push-Location $crateDir
    cargo build --release --target aarch64-linux-android
    $buildExit = $LASTEXITCODE
    Pop-Location
    if ($buildExit -ne 0) { exit $buildExit }

    New-Item -ItemType Directory -Force -Path (Join-Path $jniLibsDir "arm64-v8a") | Out-Null
    Copy-Item (Join-Path $crateDir "target\aarch64-linux-android\release\libvibeplay_spatial_addon.so") (Join-Path $jniLibsDir "arm64-v8a\libvibeplay_spatial_addon.so") -Force
}

Write-Output "Native spatial add-on library staged in $jniLibsDir\arm64-v8a\libvibeplay_spatial_addon.so"
