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
    Start-Sleep -Seconds 8
    & $adb shell cmd package compile -m speed-profile -f $app; Assert-Ok "Compile"
    $state = (& $adb shell dumpsys package dexopt | Select-String -SimpleMatch "[$app]" -Context 0, 3 | Out-String)
    if ($state -notmatch "status=speed-profile") { throw "Android did not compile the app. Open it once, then run this script again." }
    Write-Host "Installed and optimised."
} finally { Pop-Location }
