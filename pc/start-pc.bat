@echo off
cd /d "%~dp0"
if not exist "AmbientSyncPC.exe" (
  powershell -ExecutionPolicy Bypass -File "%~dp0build-pc.ps1"
)
start "" "%~dp0AmbientSyncPC.exe"
