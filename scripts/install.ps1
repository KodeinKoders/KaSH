# Builds KaSH's installer for Windows and installs it for the current user, in %LOCALAPPDATA%\KaSH, with an entry in the Start menu (no
# administrator rights needed): scripts/install.sh's counterpart for Windows.
# Usage, from any folder: powershell -ExecutionPolicy Bypass -File scripts\install.ps1
# KaSH keeps its services and settings in %APPDATA%\KaSH, which installing, upgrading or uninstalling never touches.
$ErrorActionPreference = 'Stop'

function Fail([string]$message) {
    Write-Error "install.ps1: $message"
    exit 1
}

# Gradle's tasks are those of the project, whatever the folder that the script is started from.
Set-Location (Join-Path $PSScriptRoot '..')

# The build makes JCEF from this submodule. It is not initialized here: the script does not change the checkout. What the build needs (Visual
# Studio's C++ workload, Git) is checked by the build.
if (-not (Test-Path 'jcef\CMakeLists.txt')) { Fail "the jcef submodule is missing: run 'git submodule update --init --recursive'" }

$installed = Join-Path $env:LOCALAPPDATA 'KaSH'

# Replacing the application under a KaSH that runs from it would break it (KaSH, and Chromium's helpers, which are in it too). Nothing is stopped
# for the user: KaSH has to quit by itself to keep what its services write. Checked before the build, and again before the installation: KaSH
# may have been opened while it built.
function Refuse-IfRunning {
    $running = Get-CimInstance Win32_Process | Where-Object { $_.ExecutablePath -and $_.ExecutablePath.StartsWith("$installed\", 'OrdinalIgnoreCase') }
    if ($running) { Fail "KaSH is running from $installed`: quit it and run this again" }
}
Refuse-IfRunning

& .\gradlew.bat :app:packageMsi
if ($LASTEXITCODE -ne 0) { Fail 'the build failed' }

$msi = Get-ChildItem 'app\build\compose\binaries\main\msi\*.msi' | Sort-Object LastWriteTime | Select-Object -Last 1
if (-not $msi) { Fail 'the build did not make an installer' }
$version = [regex]::Match($msi.Name, 'KaSH-(.+)\.msi').Groups[1].Value

Refuse-IfRunning
# An installer replaces an installed KaSH of a lower version by itself (its upgrade code), but not one of the same version (a build of the same
# commit, or of a working tree that is not committed): that one is uninstalled first.
# Its uninstall key may be the user's or the machine's (jpackage's per-user installer was seen writing it under HKLM).
$same = Get-ChildItem 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall', 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall' -ErrorAction SilentlyContinue |
    ForEach-Object { Get-ItemProperty $_.PSPath } |
    Where-Object { $_.DisplayName -eq 'KaSH' -and $_.DisplayVersion -eq $version }
foreach ($product in $same) {
    $code = $product.PSChildName
    $uninstall = Start-Process msiexec.exe -ArgumentList "/x $code /qn" -Wait -PassThru
    if ($uninstall.ExitCode -ne 0) { Fail "the installed KaSH $version could not be uninstalled (msiexec: $($uninstall.ExitCode))" }
}

$log = Join-Path $env:TEMP 'kash-install.log'
$install = Start-Process msiexec.exe -ArgumentList "/i `"$($msi.FullName)`" /qn /l*v `"$log`"" -Wait -PassThru
if ($install.ExitCode -ne 0) { Fail "the installation failed (msiexec: $($install.ExitCode), see $log)" }

Write-Output "Installed KaSH $version in $installed"
Write-Output "Open it from the Start menu, or with: & `"$installed\KaSH.exe`""
