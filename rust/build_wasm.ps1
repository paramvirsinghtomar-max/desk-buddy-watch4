<#
.SYNOPSIS
  Compiles the Rust pixel-art & animation engine (desk_buddy_rs) to WebAssembly
  and writes desk_buddy_rs.wasm to ./dist/ for desktop browser / WASM preview.
#>
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$CargoBin = Join-Path $env:USERPROFILE '.cargo\bin'
if (Test-Path $CargoBin) { $env:PATH = "$CargoBin;$env:PATH" }

Push-Location $Root
try {
  Write-Host "[1/2] Compiling desk_buddy_rs -> wasm32-unknown-unknown (release)..."
  & cargo build --release --target wasm32-unknown-unknown
  if ($LASTEXITCODE -ne 0) { throw "cargo build failed" }

  $BuiltWasm = Join-Path $Root 'target\wasm32-unknown-unknown\release\desk_buddy_rs.wasm'
  $DestDir = Join-Path $Root 'dist'
  New-Item -ItemType Directory -Path $DestDir -Force | Out-Null
  $DestWasm = Join-Path $DestDir 'desk_buddy_rs.wasm'
  Copy-Item $BuiltWasm $DestWasm -Force
  $Kb = [math]::Round((Get-Item $DestWasm).Length / 1KB, 1)
  Write-Host "[2/2] Built $DestWasm ($Kb KB)"
} finally {
  Pop-Location
}
