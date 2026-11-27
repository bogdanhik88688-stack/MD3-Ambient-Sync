$ErrorActionPreference = 'Stop'
$androidDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$rootDir = Split-Path -Parent $androidDir
$toolsDir = Join-Path $rootDir '.tools'

$jdkDir = Join-Path $toolsDir 'jdk-17'
$sdkDir = Join-Path $toolsDir 'android-sdk'
$btDir = Join-Path $sdkDir 'build-tools\34.0.0'
$platformJar = Join-Path $sdkDir 'platforms\android-34\android.jar'

$javac = Join-Path $jdkDir 'bin\javac.exe'
$jarExe = Join-Path $jdkDir 'bin\jar.exe'
$keytool = Join-Path $jdkDir 'bin\keytool.exe'
$aapt2 = Join-Path $btDir 'aapt2.exe'
$d8 = Join-Path $btDir 'd8.bat'
$zipalign = Join-Path $btDir 'zipalign.exe'
$apksigner = Join-Path $btDir 'apksigner.bat'

foreach ($req in @($javac, $keytool, $platformJar, $aapt2, $d8, $zipalign, $apksigner)) {
  if (!(Test-Path $req)) { throw "Missing build tool: $req" }
}

$env:JAVA_HOME = $jdkDir
$env:PATH = (Join-Path $jdkDir 'bin') + ';' + $env:PATH

$mainDir = Join-Path $androidDir 'app\src\main'
$manifest = Join-Path $mainDir 'AndroidManifest.xml'
$resDir = Join-Path $mainDir 'res'
$javaRoot = Join-Path $mainDir 'java'

$buildDir = Join-Path $androidDir 'build'
if (Test-Path $buildDir) { Remove-Item $buildDir -Recurse -Force }
$genDir = Join-Path $buildDir 'gen'
$objDir = Join-Path $buildDir 'obj'
$dexDir = Join-Path $buildDir 'dex'
$resFlatDir = Join-Path $buildDir 'res_flat'
New-Item -ItemType Directory -Force -Path $genDir, $objDir, $dexDir, $resFlatDir | Out-Null

$resFiles = Get-ChildItem $resDir -Recurse -File | ForEach-Object { $_.FullName }
& $aapt2 compile -o $resFlatDir @resFiles
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

$flatArchives = Get-ChildItem $resFlatDir -Filter '*.flat' | ForEach-Object { $_.FullName }
$unalignedApk = Join-Path $buildDir 'unaligned.apk'
& $aapt2 link -o $unalignedApk `
  --manifest $manifest `
  -I $platformJar `
  --java $genDir `
  --auto-add-overlay `
  @flatArchives
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

$javaSources = @()
$javaSources += Get-ChildItem $javaRoot -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
$javaSources += Get-ChildItem $genDir -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }

& $javac -source 1.8 -target 1.8 -Xlint:none -encoding UTF-8 `
  -classpath $platformJar `
  -d $objDir `
  @javaSources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

$classesJar = Join-Path $buildDir 'classes.jar'
& $jarExe cf $classesJar -C $objDir .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }
& $d8 --min-api 26 --lib $platformJar --output $dexDir $classesJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

$classesDex = Join-Path $dexDir 'classes.dex'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($unalignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
  $existing = $zip.GetEntry('classes.dex')
  if ($existing) { $existing.Delete() }
  [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
    $zip, $classesDex, 'classes.dex', [System.IO.Compression.CompressionLevel]::Optimal
  ) | Out-Null
}
finally {
  $zip.Dispose()
}

$alignedApk = Join-Path $buildDir 'aligned.apk'
& $zipalign -f -p 4 $unalignedApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$keystore = Join-Path $androidDir 'debug.keystore'
if (!(Test-Path $keystore)) {
  & $keytool -genkeypair -v -keystore $keystore -storepass android -keypass android `
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
    -dname "CN=MD3 Ambient Sync,O=Android,C=RU" | Out-Null
}

$outDir = Join-Path $androidDir 'out'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$finalApk = Join-Path $outDir 'MD3AmbientSync.apk'
& $apksigner sign --ks $keystore --ks-pass pass:android --key-pass pass:android --out $finalApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

& $apksigner verify --verbose $finalApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

Write-Host ("APK_BUILT: " + $finalApk + " (" + (Get-Item $finalApk).Length + " bytes)")
