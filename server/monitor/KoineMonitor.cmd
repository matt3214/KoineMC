@echo off
rem Opens the Koine Server Monitor (tray app). Close the window to hide it in the tray; right-click the tray icon to exit.
start "" powershell.exe -NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File "%~dp0KoineMonitor.ps1"
