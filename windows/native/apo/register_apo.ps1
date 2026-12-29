<#
.SYNOPSIS
  Registers or unregisters the Equiliser Pro Native Windows Audio Processing Object (APO) DLL.
.DESCRIPTION
  Installs or removes the EquiliserProAPO.dll COM class ({A7E914C2-58B3-4F6E-91D4-7B82C3E10505}).
  NOTE: Registering the COM class makes the APO available to Windows, but binding it to a specific
  audio endpoint's FxProperties requires a signed APO driver/INF package (not modified automatically here).
  Requires an elevated (Administrator) PowerShell session.
#>
param(
  [ValidateSet("Install", "Uninstall")]
  [string]$Action = "Install",
  [string]$DllPath = "$PSScriptRoot\build\Release\EquiliserProAPO.dll"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
  throw "Administrator privileges are required to register/unregister EquiliserProAPO.dll. Re-run PowerShell as Administrator."
}

$clsid = "{A7E914C2-58B3-4F6E-91D4-7B82C3E10505}"
$regKeyPath = "Registry::HKEY_CLASSES_ROOT\CLSID\$clsid"

function Invoke-RegSvr32 {
  param([string[]]$Arguments)
  $proc = Start-Process -FilePath "regsvr32.exe" -ArgumentList $Arguments -Wait -PassThru -NoNewWindow
  return $proc.ExitCode
}

if ($Action -eq "Install") {
  if (-not (Test-Path $DllPath)) {
    throw "EquiliserProAPO.dll not found at: $DllPath"
  }
  $resolved = (Resolve-Path $DllPath).Path
  Write-Host "==> Registering Equiliser Pro COM APO ($clsid) from $resolved..."
  $exitCode = Invoke-RegSvr32 -Arguments @("/s", "`"$resolved`"")
  if ($exitCode -ne 0) {
    throw "regsvr32.exe failed with exit code $exitCode while registering $resolved"
  }
  Write-Host "==> Restarting Windows Audio service (Audiosrv) to refresh COM APO registration..."
  try {
    Restart-Service -Name "Audiosrv" -Force -ErrorAction Stop
  } catch {
    Write-Warning "Could not restart Audiosrv automatically: $($_.Exception.Message). Reboot or restart Windows Audio manually."
  }
  Write-Host "PASS Equiliser Pro COM APO registered successfully (endpoint FxProperties binding requires signed INF)."
} else {
  if (Test-Path $DllPath) {
    $resolved = (Resolve-Path $DllPath).Path
    $exitCode = Invoke-RegSvr32 -Arguments @("/u", "/s", "`"$resolved`"")
    if ($exitCode -ne 0) {
      Write-Warning "regsvr32.exe /u returned exit code $exitCode for $resolved; cleaning registry entry directly."
    }
  }
  if (Test-Path $regKeyPath) {
    Remove-Item -Path $regKeyPath -Recurse -Force -ErrorAction Stop
  }
  try {
    Restart-Service -Name "Audiosrv" -Force -ErrorAction Stop
  } catch {
    Write-Warning "Could not restart Audiosrv automatically: $($_.Exception.Message). Reboot or restart Windows Audio manually."
  }
  Write-Host "PASS Equiliser Pro COM APO unregistered cleanly."
}
