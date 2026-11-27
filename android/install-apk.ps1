$ErrorActionPreference = 'Stop'
$env:ADB_LIBUSB = '0'
$androidDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$rootDir = Split-Path -Parent $androidDir
$adb = Join-Path $rootDir '.tools\platform-tools\adb.exe'
$apk = Join-Path $androidDir 'out\MD3AmbientSync.apk'
$pkg = 'com.md3.ambientsync'

powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $androidDir 'build-apk.ps1')
if ($LASTEXITCODE -ne 0) { throw "APK build failed" }

Write-Host "Checking connected ADB devices..."
$devs = & $adb devices -l
$devs | ForEach-Object { Write-Host $_ }

$ready = $devs | Where-Object { $_ -match '\sdevice(\s|$)' }
if (!$ready) {
  Write-Host "NO READY ADB DEVICE FOUND."
  exit 1
}

Write-Host "Installing $apk (no-streaming for legacy kernel) ..."
& $adb install --no-streaming -r -g $apk
if ($LASTEXITCODE -ne 0) {
  Write-Host "Fallback: push + pm install ..."
  & $adb push $apk /data/local/tmp/MD3AmbientSync.apk
  & $adb shell pm install -r -g /data/local/tmp/MD3AmbientSync.apk
  if ($LASTEXITCODE -ne 0) { throw "APK installation failed" }
}

Write-Host "Granting runtime permissions & Doze/Overlay appops..."
foreach ($perm in @(
  'android.permission.CAMERA',
  'android.permission.POST_NOTIFICATIONS',
  'android.permission.BLUETOOTH_SCAN',
  'android.permission.BLUETOOTH_CONNECT',
  'android.permission.ACCESS_FINE_LOCATION',
  'android.permission.ACCESS_COARSE_LOCATION'
)) {
  & $adb shell pm grant $pkg $perm 2>$null
}
& $adb shell cmd appops set $pkg SYSTEM_ALERT_WINDOW allow 2>$null
& $adb shell cmd appops set $pkg SCHEDULE_EXACT_ALARM allow 2>$null
& $adb shell dumpsys deviceidle whitelist "+$pkg" 2>$null

Write-Host "Checking Magisk root grant for $pkg..."
$pkgDump = (& $adb shell "dumpsys package $pkg | grep -E 'appId=|userId=' | head -n 1") -join ''
if ($pkgDump -match '(?:appId|userId)=(\d+)') {
  $appUid = $matches[1]
  Write-Host "Package UID: $appUid -> granting Magisk policy=2..."
  $suScript = "magisk --sqlite `"INSERT OR REPLACE INTO policies (uid, policy, until, logging, notification) VALUES ($appUid, 2, 0, 1, 1);`"`nmagisk --sqlite `"SELECT uid,policy,logging,notification FROM policies WHERE uid=$appUid;`""
  $suScript | & $adb shell "su"
}

Write-Host "Setting up ADB reverse tcp:18493 -> tcp:18493 ..."
& $adb reverse tcp:18493 tcp:18493

Write-Host "Launching MD3 Ambient Sync on phone..."
& $adb shell am start -n "$pkg/.MainActivity"
