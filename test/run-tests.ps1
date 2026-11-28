$ErrorActionPreference = 'Stop'
$testDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $testDir
$javac = Join-Path $root '.tools\jdk-17\bin\javac.exe'
$java = Join-Path $root '.tools\jdk-17\bin\java.exe'
$pcExe = Join-Path $root 'pc\AmbientSyncPC.exe'

$binDir = Join-Path $testDir 'out'
if (Test-Path $binDir) { Remove-Item $binDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $binDir | Out-Null

$srcs = @(
  (Join-Path $testDir 'stubs\android\graphics\Color.java'),
  (Join-Path $testDir 'stubs\android\media\Image.java'),
  (Join-Path $root 'android\app\src\main\java\com\md3\ambientsync\Md3Palette.java'),
  (Join-Path $root 'android\app\src\main\java\com\md3\ambientsync\BacklightAnalyzer.java'),
  (Join-Path $testDir 'VerifyAmbientSync.java')
)

Write-Host "Compiling analyzer + MD3 palette verification suite..."
& $javac -source 1.8 -target 1.8 -encoding UTF-8 -d $binDir @srcs
if ($LASTEXITCODE -ne 0) { throw "Test compilation failed" }

Write-Host "Starting isolated PC dual-monitor companion on port 18593 for full pipeline test..."
$proc = Start-Process -FilePath $pcExe -ArgumentList '--port','18593' -PassThru
try {
  Start-Sleep -Milliseconds 1500
  & $java -cp $binDir VerifyAmbientSync --send-pc 18593
  if ($LASTEXITCODE -ne 0) { throw "Java verification failed" }

  Start-Sleep -Milliseconds 2200
  Add-Type -AssemblyName System.Drawing
  $probeOut = (& $pcExe --probe) -join "`n"
  $monCount = 1
  if ($probeOut -match 'MONITORS=(\d+)') { $monCount = [Math]::Max(1, [int]$matches[1]) }
  Write-Host "Active monitors detected: $monCount"
  for ($m = 0; $m -lt $monCount; $m++) {
    $name = "Transcoded_{0:D3}" -f $m
    $p = Join-Path $env:APPDATA ("Microsoft\Windows\Themes\" + $name)
    if (!(Test-Path $p)) { throw "Missing $p" }
    $bmp = [System.Drawing.Bitmap]::FromFile($p)
    $px = $bmp.GetPixel([int]($bmp.Width/2), [int]($bmp.Height/2))
    Write-Host ("VERIFIED MONITOR BITMAP {0}: {1}x{2} RGB=({3},{4},{5})" -f $name, $bmp.Width, $bmp.Height, $px.R, $px.G, $px.B)
    # Final target was #7C4DFF -> Violet (111,80,246), NOT similar color (119,86,239)!
    if ($px.B -lt 200 -or $px.R -lt 90 -or $px.G -gt 120) {
      throw "Unexpected wallpaper RGB on $name : $($px.R),$($px.G),$($px.B)"
    }
    $bmp.Dispose()
  }
}
finally {
  if ($proc -and !$proc.HasExited) { $proc.Kill(); $proc.WaitForExit(2000) }
  Write-Host "Restoring original dual-monitor wallpapers..."
  & $pcExe --restore | Out-String | Write-Host
}
Write-Host "END_TO_END_VERIFICATION_PASSED"
