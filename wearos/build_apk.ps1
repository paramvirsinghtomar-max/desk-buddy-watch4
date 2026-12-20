<#
.SYNOPSIS
  Compiles and signs APEX_Buddy_Watch4.apk (100% Native Rust ARMv7 JNI Wear OS app)
  using Android SDK build-tools + JDK 17 (zero Gradle bloat).
#>
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Build = Join-Path $Root 'build'
if (Test-Path $Build) { Remove-Item $Build -Recurse -Force }
New-Item -ItemType Directory -Path "$Build\classes","$Build\dex" | Out-Null

# Locate JDK 17
$JavaBin = @(
  (Get-ChildItem (Join-Path $Root 'toolchain\jdk17\*\bin') -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName),
  (Join-Path $Root 'toolchain\jdk17\bin'),
  (Get-ChildItem 'C:\Program Files\Eclipse Adoptium\jdk-17*\bin' -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName),
  (Get-ChildItem 'C:\Program Files\Java\jdk-*\bin' -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName)
) | Where-Object { $_ -and (Test-Path (Join-Path $_ 'javac.exe')) } | Select-Object -First 1
if (-not $JavaBin) { throw "JDK not found. Install Temurin JDK 17 first." }
$Javac = Join-Path $JavaBin 'javac.exe'
$Keytool = Join-Path $JavaBin 'keytool.exe'

# Locate Android SDK
$Sdk = @(
  (Join-Path $Root 'toolchain\android-sdk'),
  $env:ANDROID_HOME,
  $env:ANDROID_SDK_ROOT,
  "$env:LOCALAPPDATA\Android\Sdk",
  "$env:USERPROFILE\AppData\Local\Android\Sdk"
) | Where-Object { $_ -and (Test-Path (Join-Path $_ 'platforms')) } | Select-Object -First 1
if (-not $Sdk) { throw "Android SDK not found." }

$PlatformDir = Get-ChildItem (Join-Path $Sdk 'platforms') -Directory | Sort-Object Name -Descending | Select-Object -First 1
$AndroidJar = Join-Path $PlatformDir.FullName 'android.jar'
$BuildToolsDir = Get-ChildItem (Join-Path $Sdk 'build-tools') -Directory | Sort-Object Name -Descending | Select-Object -First 1
$Aapt2 = Join-Path $BuildToolsDir.FullName 'aapt2.exe'
$D8 = Join-Path $BuildToolsDir.FullName 'd8.bat'
$Zipalign = Join-Path $BuildToolsDir.FullName 'zipalign.exe'
$Apksigner = Join-Path $BuildToolsDir.FullName 'apksigner.bat'

Write-Host "[1/5] Compiling resources + linking manifest -> unaligned APK ($($PlatformDir.Name))..."
$Unaligned = Join-Path $Build 'unaligned.apk'
$ResDir = Join-Path $Root 'res'
$LinkExtra = @()
if (Test-Path $ResDir) {
  $ResZip = Join-Path $Build 'res.zip'
  & $Aapt2 compile --dir $ResDir -o $ResZip
  if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
  $LinkExtra = @($ResZip)
}
& $Aapt2 link -I $AndroidJar --manifest (Join-Path $Root 'AndroidManifest.xml') @LinkExtra -o $Unaligned --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[2/5] Compiling Java sources..."
$JavaFiles = Get-ChildItem (Join-Path $Root 'src') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
& $Javac --release 11 -encoding UTF-8 -cp $AndroidJar -d (Join-Path $Build 'classes') @JavaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[3/5] Dexing bytecode with d8..."
$ClassFiles = Get-ChildItem (Join-Path $Build 'classes') -Recurse -Filter '*.class' | ForEach-Object { $_.FullName }
$env:PATH = "$JavaBin;$env:PATH"
& $D8 --min-api 30 --lib $AndroidJar --output (Join-Path $Build 'dex') @ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[4/5] Packaging classes.dex + native Rust jniLibs + zipalign..."
Add-Type -AssemblyName System.IO.Compression.FileSystem
$Zip = [System.IO.Compression.ZipFile]::Open($Unaligned, 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($Zip, (Join-Path $Build 'dex\classes.dex'), 'classes.dex') | Out-Null
$JniRoot = Join-Path $Root 'jniLibs'
if (Test-Path $JniRoot) {
  Get-ChildItem $JniRoot -Recurse -Filter '*.so' | ForEach-Object {
    $rel = $_.FullName.Substring($JniRoot.Length + 1).Replace('\', '/')
    $entryName = "lib/$rel"
    Write-Host "      + Packaging native lib: $entryName ($([math]::Round($_.Length / 1KB, 1)) KB)"
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($Zip, $_.FullName, $entryName, [System.IO.Compression.CompressionLevel]::NoCompression) | Out-Null
  }
}
$Zip.Dispose()

$Aligned = Join-Path $Build 'aligned.apk'
& $Zipalign -p -f 4 $Unaligned $Aligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "[5/5] Signing APEX_Buddy_Watch4.apk..."
$Keystore = Join-Path $Root 'apex_debug.keystore'
if (-not (Test-Path $Keystore)) {
  & $Keytool -genkeypair -v -keystore $Keystore -storepass android -alias apexdebug -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=DEMIGOD,O=Homelab,C=IN" | Out-Null
}
$OutApk = Join-Path $Root 'APEX_Buddy_Watch4.apk'
& $Apksigner sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --out $OutApk $Aligned
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

$Kb = [math]::Round((Get-Item $OutApk).Length / 1KB, 1)
Write-Host "[DONE] Built $OutApk ($Kb KB)"
