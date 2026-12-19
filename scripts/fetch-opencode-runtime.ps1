param(
    [switch]$Force
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$work = Join-Path $root "work\opencode-runtime"
$jniDir = Join-Path $root "app\src\main\jniLibs\arm64-v8a"
$assetsDir = Join-Path $root "app\src\main\assets"

$pkgName = "opencode-2.3.2-1-aarch64.pkg.tar.xz"
$pkgUrl = "https://github.com/Hope2333/opencode-termux/releases/download/Push261128/$pkgName"
$pkgSha = "96BB4B833DC3081B8927FF67EA6FDD3792CB4404133C4964A62EE9DAA3BBD77D"

$apkName = "hi77x-app-release.apk"
$apkUrl = "https://github.com/hi77x/opencode-android/releases/download/v0.1.1/app-release.apk"
$apkSha = "49667B2B05A1CCCE782029431D898C3DE407CA3082071615F3BBA33DEE9E32E6"

function Get-File([string]$name, [string]$url, [string]$sha) {
    $path = Join-Path $work $name
    $valid = $false
    if (-not $Force -and (Test-Path -LiteralPath $path)) {
        $actual = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
        $valid = $actual -eq $sha
    }
    if (-not $valid) {
        Write-Host "Downloading $name ..."
        Invoke-WebRequest -Uri $url -OutFile $path -UseBasicParsing
        $actual = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
        if ($actual -ne $sha) {
            throw "SHA256 mismatch for $name`: expected $sha, got $actual"
        }
    }
    return $path
}

New-Item -ItemType Directory -Force -Path $work, $jniDir, $assetsDir | Out-Null

$pkg = Get-File $pkgName $pkgUrl $pkgSha
$pkgDir = Join-Path $work "v232"
if ($Force -or -not (Test-Path -LiteralPath (Join-Path $pkgDir ".PKGINFO"))) {
    if (Test-Path -LiteralPath $pkgDir) { Remove-Item -LiteralPath $pkgDir -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $pkgDir | Out-Null
    Write-Host "Extracting $pkgName ..."
    tar -xf $pkg -C $pkgDir
    if ($LASTEXITCODE -ne 0) { throw "tar failed with exit code $LASTEXITCODE" }
}

$usr = Join-Path $pkgDir "data\data\com.termux\files\usr"
$opencode = Join-Path $usr "bin\opencode"
$crhandler = Join-Path $usr "lib\opencode\libopencode-crhandler.so"
if (-not (Test-Path -LiteralPath $opencode)) { throw "opencode binary not found at $opencode" }
if (-not (Test-Path -LiteralPath $crhandler)) { throw "crhandler not found at $crhandler" }
Copy-Item -LiteralPath $opencode -Destination (Join-Path $jniDir "libopencode.so") -Force
Copy-Item -LiteralPath $crhandler -Destination (Join-Path $jniDir "libopencode-crhandler.so") -Force

$apk = Get-File $apkName $apkUrl $apkSha
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
try {
    $entries = @{
        "lib/arm64-v8a/librg.so" = (Join-Path $jniDir "librg.so")
        "lib/arm64-v8a/libgit.so" = (Join-Path $jniDir "libgit.so")
        "lib/arm64-v8a/libgit-remote-http.so" = (Join-Path $jniDir "libgit-remote-http.so")
        "lib/arm64-v8a/libbun.so" = (Join-Path $jniDir "libbun.so")
        "assets/git-runtime.zip" = (Join-Path $assetsDir "git-runtime.zip")
    }
    foreach ($entryName in $entries.Keys) {
        $entry = $zip.GetEntry($entryName)
        if ($null -eq $entry) { throw "Missing $entryName in $apkName" }
        $destination = $entries[$entryName]
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $destination, $true)
    }
} finally {
    $zip.Dispose()
}

Write-Host "OpenCode runtime ready:"
Get-ChildItem -LiteralPath $jniDir, $assetsDir -File | ForEach-Object {
    "{0,12}  {1}" -f $_.Length, $_.FullName.Substring($root.Length + 1)
}
