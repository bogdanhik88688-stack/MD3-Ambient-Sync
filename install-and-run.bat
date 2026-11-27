@echo off
cd /d "%~dp0"
echo === Building & Installing Android APK (if phone is connected via USB ADB) ===
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0android\install-apk.ps1"
echo === Starting Windows Dual-Monitor Companion ===
start "" "%~dp0pc\AmbientSyncPC.exe"
