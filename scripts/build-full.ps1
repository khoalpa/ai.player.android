[CmdletBinding()]
param(
    [switch]$Offline,
    [string]$GradleHome,
    [string]$JdkHome
)
$ErrorActionPreference = 'Stop'
$original = @{}
foreach ($key in 'JAVA_HOME','GRADLE_USER_HOME','GRADLE_RO_DEP_CACHE') {
    $original[$key] = [Environment]::GetEnvironmentVariable($key)
}
if (!$GradleHome) { $GradleHome = "$PSScriptRoot\..\.gradle\full-build" }
$GradleHome = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($GradleHome)
Push-Location "$PSScriptRoot\.."
try {
    $cache = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { "$HOME\.gradle" }
    $candidates = @($JdkHome)
    if (!$JdkHome) {
        $candidates = @($env:JAVA_HOME, "$env:ProgramFiles\Android\Android Studio\jbr")
        $candidates += Get-ChildItem "$cache\jdks","$HOME\.jdks","$HOME\.gradle\jdks" -Directory -ErrorAction SilentlyContinue |
            Select-Object -ExpandProperty FullName
    }
    $jdk = $candidates | Where-Object {
        $_ -and (Test-Path "$_\bin\javac.exe") -and (Test-Path "$_\release") -and
            (Select-String -LiteralPath "$_\release" -Pattern '^JAVA_VERSION="21[."]' -Quiet)
    } | Select-Object -First 1
    if (!$jdk) { throw 'JDK 21 required. Specify -JdkHome or set JAVA_HOME.' }
    $env:JAVA_HOME = $jdk
    if (!(Test-Path 'local.properties') -and !$env:ANDROID_HOME -and !$env:ANDROID_SDK_ROOT) {
        throw 'Configure sdk.dir in local.properties or set ANDROID_HOME.'
    }
    $env:GRADLE_USER_HOME = (New-Item -ItemType Directory -Force -Path $GradleHome).FullName
    if (!(Test-Path 'app/src/main/jniLibs/arm64-v8a/libtdjsonjava.so')) {
        throw 'Missing ARM64 TDLib. See scripts/build-tdlib-jsonjava.sh or use Android build CI.'
    }
    $launcher = '.\gradlew.bat'
    $options = @('--no-daemon','--stacktrace','--continue','--console=plain')
    if ($Offline) {
        $options += '--offline'
        if (!$env:GRADLE_RO_DEP_CACHE -and (Test-Path "$cache\caches\modules-2") -and
            ((Get-Item "$cache\caches").Parent.FullName -ne $env:GRADLE_USER_HOME)) {
            $env:GRADLE_RO_DEP_CACHE = "$cache\caches"
        }
        # Wrapper bootstrap may access the network even with --offline.
        $url = Get-Content gradle/wrapper/gradle-wrapper.properties | Where-Object { $_ -like 'distributionUrl=*' }
        if ($url -notmatch '/(gradle-[0-9.]+)-(bin|all)\.zip$') { throw 'Unknown wrapper distribution.' }
        $dist = $Matches[1]
        $folder = "$dist-$($Matches[2])"
        $launcher = @($GradleHome,$cache) | ForEach-Object {
            Get-Item "$_\wrapper\dists\$folder\*\$dist\bin\gradle.bat" -ErrorAction SilentlyContinue
        } | Where-Object { Test-Path "$($_.Directory.Parent.Parent.FullName)\$folder.zip.ok" } |
            Select-Object -First 1 -ExpandProperty FullName
        if (!$launcher) { throw "Missing cached $dist. Run once without -Offline." }
    }
    Write-Host "JDK $jdk / Gradle home $env:GRADLE_USER_HOME / launcher $launcher"
    & $launcher @options :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:lintRelease :app:assembleRelease :app:bundleRelease
    if ($LASTEXITCODE) { throw "Gradle failed with exit code $LASTEXITCODE." }
    foreach ($file in 'apk/debug/app-debug.apk','apk/release/app-release-unsigned.apk','bundle/release/app-release.aab') {
        Get-Item "app/build/outputs/$file" | Select-Object FullName,Length
    }
} finally {
    Pop-Location
    foreach ($key in $original.Keys) { [Environment]::SetEnvironmentVariable($key, $original[$key]) }
}
