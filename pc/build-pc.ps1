$ErrorActionPreference = 'Stop'
$pcDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$rootDir = Split-Path -Parent $pcDir
$distDir = Join-Path $rootDir 'dist'
New-Item -ItemType Directory -Force -Path $distDir | Out-Null

$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'

$srcPc = Join-Path $pcDir 'AmbientSyncPC.cs'
$outPc = Join-Path $pcDir 'AmbientSyncPC.exe'
& $csc /nologo /optimize+ /target:winexe /out:$outPc `
  /r:System.Drawing.dll /r:System.Windows.Forms.dll `
  $srcPc
if ($LASTEXITCODE -ne 0) { throw "Failed building AmbientSyncPC.exe" }
Write-Host "Built: $outPc"

$srcSetup = Join-Path $pcDir 'AmbientSyncInstaller.cs'
$outSetup = Join-Path $distDir 'MD3AmbientSyncSetup.exe'
& $csc /nologo /optimize+ /target:winexe /out:$outSetup `
  /r:System.Drawing.dll /r:System.Windows.Forms.dll /r:System.IO.Compression.FileSystem.dll `
  $srcSetup
if ($LASTEXITCODE -ne 0) { throw "Failed building MD3AmbientSyncSetup.exe" }
Write-Host "Built: $outSetup"

$zipOut = Join-Path $distDir 'AmbientSyncPC-win.zip'
$stageDir = Join-Path $distDir '_pkg_stage'
if (Test-Path $stageDir) { Remove-Item $stageDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $stageDir | Out-Null

Copy-Item $outPc (Join-Path $stageDir 'AmbientSyncPC.exe') -Force
Copy-Item $outSetup (Join-Path $stageDir 'MD3AmbientSyncSetup.exe') -Force
Copy-Item (Join-Path $pcDir 'start-pc.bat') (Join-Path $stageDir 'start-pc.bat') -Force
$apkPath = Join-Path $rootDir 'android\out\MD3AmbientSync.apk'
if (Test-Path $apkPath) {
  Copy-Item $apkPath (Join-Path $stageDir 'MD3AmbientSync.apk') -Force
}

if (Test-Path $zipOut) { Remove-Item $zipOut -Force }
Compress-Archive -Path (Join-Path $stageDir '*') -DestinationPath $zipOut -Force
Remove-Item $stageDir -Recurse -Force
Write-Host "Packaged: $zipOut ($((Get-Item $zipOut).Length) bytes)"
