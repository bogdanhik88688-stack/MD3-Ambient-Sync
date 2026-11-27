$ErrorActionPreference = 'Stop'
$pcDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$src = Join-Path $pcDir 'AmbientSyncPC.cs'
$outExe = Join-Path $pcDir 'AmbientSyncPC.exe'

& $csc /nologo /optimize+ /target:winexe /out:$outExe `
  /r:System.Drawing.dll /r:System.Windows.Forms.dll `
  $src

Write-Host "Built: $outExe"
