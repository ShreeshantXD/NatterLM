# Builds the optimised app and installs it on the connected phone, keeping its data.
$ErrorActionPreference = "Stop"
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$app = "dev.natter.mobile"
function Assert-Ok($step) { if ($LASTEXITCODE -ne 0) { throw "$step failed" } }

Push-Location (Split-Path $PSScriptRoot)
try {
    & .\gradlew.bat assembleRelease --console=plain; Assert-Ok "Build"
    & $adb install -r app\build\outputs\apk\release\app-release.apk; Assert-Ok "Install"
    # Android only sees the app's startup profile after the first launch, so compiling before it does nothing.
    & $adb shell am start -W -n "$app/.MainActivity"; Assert-Ok "Launch"
    # The profile is saved some seconds after launch, later on a busy phone, so retry until it is used.
    foreach ($try in 1..8) {
        Start-Sleep -Seconds 5
        & $adb shell cmd package compile -m speed-profile -f $app | Out-Null; Assert-Ok "Compile"
        $state = (& $adb shell dumpsys package dexopt | Select-String -SimpleMatch "[$app]" -Context 0, 3 | Out-String)
        if ($state -match "status=speed-profile") { break }
    }
    if ($state -notmatch "status=speed-profile") { throw "Installed, but Android did not optimise the app. Run this script again." }
    Write-Host "Installed and optimised."
} finally { Pop-Location }
