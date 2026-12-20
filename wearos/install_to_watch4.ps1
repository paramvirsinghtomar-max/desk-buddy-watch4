<#
.SYNOPSIS
  Sideloads APEX_Buddy_Watch4.apk (Desk Buddy v5.0-rust) onto Samsung Galaxy Watch 4
  over Wireless ADB, enables Watch 4 Notification Listener + Dock-to-Wake overlay permission,
  and launches immediately.
.EXAMPLE
  .\install_to_watch4.ps1 -WatchAddr "192.168.1.50:44263"
#>
param(
  [Parameter(Mandatory=$false)]
  [string]$WatchAddr
)
$ErrorActionPreference = 'Stop'
$AdbCmd = Get-Command adb -ErrorAction SilentlyContinue
$Adb = if ($AdbCmd) { $AdbCmd.Source } elseif ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe' } else { 'adb' }
$Apk = Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) 'APEX_Buddy_Watch4.apk'

if (-not (Test-Path $Apk)) { throw "APK not found at $Apk. Run build_apk.ps1 first." }

if ($WatchAddr) {
  Write-Host "Connecting to Galaxy Watch 4 at $WatchAddr..."
  & $Adb connect $WatchAddr
}
& $Adb devices

$TargetArgs = @()
if ($WatchAddr) { $TargetArgs = @('-s', $WatchAddr) }

Write-Host "Installing APEX_Buddy_Watch4.apk (Desk Buddy v5.0-rust)..."
& $Adb @TargetArgs push $Apk /data/local/tmp/desk_buddy.apk
if ($LASTEXITCODE -ne 0) { throw "adb push failed" }
& $Adb @TargetArgs shell pm install -r -g /data/local/tmp/desk_buddy.apk
if ($LASTEXITCODE -ne 0) { throw "pm install failed" }
& $Adb @TargetArgs shell rm -f /data/local/tmp/desk_buddy.apk

Write-Host "Enabling Watch 4 Notification Listener & Dock-to-Wake background launch..."
& $Adb @TargetArgs shell cmd notification allow_listener com.demigod.watchbuddy/com.demigod.watchbuddy.BuddyNotificationService
& $Adb @TargetArgs shell appops set com.demigod.watchbuddy SYSTEM_ALERT_WINDOW allow

Write-Host "Launching Desk Buddy (Rust ARMv7)..."
& $Adb @TargetArgs shell input keyevent KEYCODE_WAKEUP
& $Adb @TargetArgs shell am start -W -n com.demigod.watchbuddy/.MainActivity
Write-Host "Done! Desk Buddy v5.0-rust is live on your Galaxy Watch 4."
