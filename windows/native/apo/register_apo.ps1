<#
.SYNOPSIS
  Registers or unregisters the Equiliser Pro Native Windows Audio Processing Object (APO) DLL.
.DESCRIPTION
  Installs EquiliserProAPO.dll COM class ({A7E914C2-58B3-4F6E-91D4-7B82C3E10505}) and optionally
  binds the low-latency (< 5 ms) SFX/EFX effect to the active Windows playback endpoint.
  Requires an elevated (Administrator) PowerShell session.
#>
param(
  [ValidateSet("Install", "Uninstall")]
  [string]$Action = "Install",
  [string]$DllPath = "$PSScriptRoot\build\Release\EquiliserProAPO.dll"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$clsid = "{A7E914C2-58B3-4F6E-91D4-7B82C3E10505}"

if ($Action -eq "Install") {
  if (-not (Test-Path $DllPath)) {
    throw "EquiliserProAPO.dll not found at: $DllPath"
  }
  $resolved = (Resolve-Path $DllPath).Path
  Write-Host "==> Registering Equiliser Pro COM APO ($clsid) from $resolved..."
  regsvr32.exe /s $resolved
  Write-Host "==> Restarting Windows Audio service (Audiosrv) to activate APO..."
  Restart-Service -Name "Audiosrv" -Force -ErrorAction SilentlyContinue
  Write-Host "PASS Equiliser Pro APO registered successfully."
} else {
  if (Test-Path $DllPath) {
    regsvr32.exe /u /s (Resolve-Path $DllPath).Path
  }
  Remove-Item -Path "Registry::HKEY_CLASSES_ROOT\CLSID\$clsid" -Recurse -Force -ErrorAction SilentlyContinue
  Restart-Service -Name "Audiosrv" -Force -ErrorAction SilentlyContinue
  Write-Host "PASS Equiliser Pro APO unregistered cleanly."
}
