<#
.SYNOPSIS
  Cross-compiles desk_buddy_rs (100% pure Rust) to native Android ARMv7 (armeabi-v7a)
  shared library (libdesk_buddy_rs.so) for Samsung Galaxy Watch 4!
#>
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$CargoBin = Join-Path $env:USERPROFILE '.cargo\bin'
if (Test-Path $CargoBin) { $env:PATH = "$CargoBin;$env:PATH" }

$Sdk = @(
  $env:ANDROID_HOME,
  $env:ANDROID_SDK_ROOT,
  "$env:LOCALAPPDATA\Android\Sdk",
  "$env:USERPROFILE\AppData\Local\Android\Sdk"
) | Where-Object { $_ -and (Test-Path (Join-Path $_ 'ndk')) } | Select-Object -First 1
if (-not $Sdk) { throw "Android SDK with NDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT." }
$NdkDir = Get-ChildItem (Join-Path $Sdk 'ndk') -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $NdkDir) { throw "Android NDK not found in $Sdk\ndk" }

$ClangBin = Join-Path $NdkDir.FullName 'toolchains\llvm\prebuilt\windows-x86_64\bin'
$Linker = Join-Path $ClangBin 'armv7a-linux-androideabi30-clang.cmd'
if (-not (Test-Path $Linker)) { throw "NDK clang linker not found at $Linker" }

$env:CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER = $Linker
$env:PATH = "$ClangBin;$env:PATH"

Push-Location $Root
try {
  Write-Host "[1/2] Cross-compiling desk_buddy_rs -> armv7-linux-androideabi (release)..."
  & cargo build --release --target armv7-linux-androideabi
  if ($LASTEXITCODE -ne 0) { throw "cargo Android ARMv7 build failed" }

  $BuiltSo = Join-Path $Root 'target\armv7-linux-androideabi\release\libdesk_buddy_rs.so'
  $DestDir = Join-Path (Split-Path -Parent $Root) 'wearos\jniLibs\armeabi-v7a'
  New-Item -ItemType Directory -Path $DestDir -Force | Out-Null
  $DestSo = Join-Path $DestDir 'libdesk_buddy_rs.so'
  Copy-Item $BuiltSo $DestSo -Force
  $Kb = [math]::Round((Get-Item $DestSo).Length / 1KB, 1)
  Write-Host "[2/2] Built native Rust JNI library: $DestSo ($Kb KB)"
} finally {
  Pop-Location
}
