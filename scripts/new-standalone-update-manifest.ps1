param(
    [Parameter(Mandatory = $true)][string]$ApkPath,
    [Parameter(Mandatory = $true)][string]$BuildToolsPath
)

$ErrorActionPreference = 'Stop'
$apk = Get-Item -LiteralPath $ApkPath
if ($apk.Name -cne 'app-standalone-release.apk') {
    throw 'Expected app-standalone-release.apk.'
}
if ($apk.Length -le 0 -or $apk.Length -gt 512MB) {
    throw 'The APK size is outside the supported update range.'
}

$apksigner = Join-Path $BuildToolsPath 'apksigner.bat'
$aapt = Join-Path $BuildToolsPath 'aapt.exe'
& $apksigner verify $apk.FullName
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }

$badging = & $aapt dump badging $apk.FullName
if ($LASTEXITCODE -ne 0) { throw 'Cannot read APK metadata.' }
$packageLine = $badging | Where-Object { $_.StartsWith('package: ') } | Select-Object -First 1
if ($packageLine -cnotmatch "name='com\.aiplayer\.android' versionCode='([1-9][0-9]*)' versionName='([^']+)'") {
    throw 'Cannot read AI Player package and version from APK.'
}
$versionCode = [long]$Matches[1]
$versionName = $Matches[2]
if ($badging -match '^application-debuggable') { throw 'A debug APK is not a release update.' }

# Reject a stale artifact before overwriting the release metadata.
$build = Get-Content -LiteralPath (Join-Path $PSScriptRoot '../app/build.gradle') -Raw
if ($build -notmatch '(?m)^\s*versionCode\s*=\s*(\d+)\s*$') {
    throw 'Cannot read versionCode from app/build.gradle.'
}
$expectedCode = [long]$Matches[1]
if ($build -notmatch '(?m)^\s*versionName\s*=\s*"([^"]+)"\s*$') {
    throw 'Cannot read versionName from app/build.gradle.'
}
$expectedName = $Matches[1]
if ($versionCode -ne $expectedCode -or $versionName -cne $expectedName) {
    throw "APK version $versionName ($versionCode) differs from project $expectedName ($expectedCode)."
}

$manifest = [ordered]@{
    versionCode = $versionCode
    versionName = $versionName
    apk         = $apk.Name
    sha256      = (Get-FileHash -LiteralPath $apk.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
}
$output = Join-Path $apk.DirectoryName 'update.json'
[IO.File]::WriteAllText($output, ($manifest | ConvertTo-Json) + [Environment]::NewLine)
Get-Item -LiteralPath $output
