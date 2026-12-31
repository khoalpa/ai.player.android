[CmdletBinding()]
param(
    [string]$Apk,
    [string]$Serial,
    [switch]$CheckOnly,
    [switch]$RestartIfEmpty,
    [switch]$VerifyInstalled,
    [switch]$Smoke,
    [ValidateSet(1,60)][int]$EnduranceMinutes,
    [switch]$UsePush
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
if ($EnduranceMinutes) { $Smoke = $true }
if ($Smoke) {
    if ($VerifyInstalled -or $CheckOnly -or $Apk) { throw 'Use -Smoke without -Apk, -VerifyInstalled or -CheckOnly.' }
    $Apk = Join-Path $root '.gradle\check026\app-debug-androidTest.apk'
} elseif (!$Apk) {
    $Apk = Join-Path $root '.gradle\check026\app-debug.apk'
}
$adb = (Get-Command adb.exe -ErrorAction Stop).Source
$package = 'com.aiplayer.android'
function Invoke-AdbCommand([string[]]$Parts, [int]$Seconds = 15) {
    $command = ($Parts | ForEach-Object { '"' + $_ + '"' }) -join ' '
    Write-Host "ADB ($Seconds s) $($Parts -join ' ')"
    $client = New-Object System.Diagnostics.Process
    $client.StartInfo.FileName = $adb
    $client.StartInfo.Arguments = $command
    $client.StartInfo.UseShellExecute = $false
    $client.StartInfo.CreateNoWindow = $true
    $client.StartInfo.RedirectStandardInput = $true
    $client.StartInfo.RedirectStandardOutput = $true
    $client.StartInfo.StandardOutputEncoding = [Text.Encoding]::UTF8
    $client.StartInfo.RedirectStandardError = $true
    try {
        [void]$client.Start()
        $client.StandardInput.Close()
        $stdout = $client.StandardOutput.ReadToEndAsync()
        $stderr = $client.StandardError.ReadToEndAsync()
        if (!$client.WaitForExit($Seconds * 1000)) {
            if (!$client.HasExited) { $client.Kill() }
            throw "ADB quá thời gian chờ sau $Seconds giây. Lệnh $command"
        }
        $output = $stdout.GetAwaiter().GetResult()
        $message = $stderr.GetAwaiter().GetResult()
        if ($client.ExitCode) { throw "ADB $command ($($client.ExitCode)) $message $output" }
        if ($message.Trim()) { Write-Host $message.Trim() }
        $output -split '\r?\n' | Where-Object { $_.Trim() }
    } finally {
        $client.Dispose()
    }
}
Write-Host "ADB: $adb"
$timer = [Diagnostics.Stopwatch]::StartNew()
$restarted = $false
while ($true) {
    $devices = @(Invoke-AdbCommand -Parts @('devices', '-l'))
    $devices | Write-Host
    $states = @{}
    foreach ($line in $devices) {
        if ($line -match '^(\S+)\s+(device|offline|unauthorized|recovery|sideload|bootloader)(?:\s|$)') {
            $states[$Matches[1]] = $Matches[2]
        }
    }
    if (!$Serial -and $states.Count -gt 1) { throw 'Có nhiều thiết bị. Hãy chỉ định -Serial.' }
    if (!$Serial -and $states.Count -eq 1) { $Serial = @($states.Keys)[0] }
    $state = if ($Serial) { $states[$Serial] }
    if ($state -eq 'device') { break }
    $hint = switch ($state) {
        'unauthorized' { 'Mở khóa và chấp nhận yêu cầu gỡ lỗi USB trên điện thoại.' }
        'offline' { 'Điện thoại đang offline. Rút và cắm lại cáp USB.' }
        default { "ADB chưa thấy thiết bị sẵn sàng $Serial. Kiểm tra cáp và chế độ gỡ lỗi USB." }
    }
    if ($timer.Elapsed.TotalSeconds -ge 45) { throw $hint }
    Write-Warning $hint
    if ($RestartIfEmpty -and !$restarted -and $devices.Count -eq 1 -and
        $devices[0] -match '^List of devices attached' -and $timer.Elapsed.TotalSeconds -ge 3) {
        $restarted = $true
        Invoke-AdbCommand -Parts @('kill-server') | Write-Host
        Invoke-AdbCommand -Parts @('start-server') | Write-Host
    }
    Start-Sleep -Seconds 3
}
$shellMode = @('shell', '-n', '-T')
function Invoke-PhoneAdb {
    $seconds = if ($args[0] -eq 'push' -or $args[1] -eq 'pm') { 120 }
               elseif ($args[1] -eq 'am') { 45 } else { 15 }
    $parts = @('-s', $Serial)
    if ($args[0] -eq 'shell') {
        $parts += $shellMode + $args[1..($args.Count - 1)]
    } else {
        $parts += $args
    }
    Invoke-AdbCommand -Parts $parts -Seconds $seconds
}
$model = $Serial
foreach ($line in $devices) {
    if ($line -match ('^' + [regex]::Escape($Serial) + '\s+device\s+.*?\bmodel:(\S+)')) {
        $model = $Matches[1]
    }
}
Write-Host "Thiết bị $model"
# Probe read-only commands before transferring the APK. Never retry an installation.
$abis = $null
foreach ($attempt in 1..3) {
    if ($attempt -eq 2) { $shellMode = @('exec-out') }
    if ($attempt -eq 3) {
        Write-Warning "Đang kết nối lại ADB cho $Serial."
        Invoke-PhoneAdb reconnect | Write-Host
        Start-Sleep -Seconds 2
        Invoke-PhoneAdb wait-for-device | Write-Host
        $shellMode = @('shell', '-n', '-T')
    }
    try {
        $reply = (Invoke-PhoneAdb shell getprop ro.product.cpu.abilist) -join ''
        if ($reply.Trim() -match '^[a-zA-Z0-9_,-]+$') {
            $abis = $reply.Trim()
            break
        }
        Write-Warning "Phản hồi ABI không hợp lệ: $reply"
    } catch { Write-Warning $_.Exception.Message }
}
if (!$abis) { throw 'ADB không đọc được dữ liệu từ điện thoại. Rút và cắm lại cáp USB, mở khóa máy rồi thử lại.' }
Write-Host "ABI $abis"
if ($CheckOnly) { return }
function Send-PhoneApk([string]$Source, [string]$Destination) {
    # ASCII only across adb shell. Encode multiples of three bytes so only EOF has padding.
    $proc = New-Object System.Diagnostics.Process
    $proc.StartInfo.FileName = $adb
    $proc.StartInfo.Arguments = "-s `"$Serial`" shell -T -e none `"toybox base64 -d > $Destination`""
    $proc.StartInfo.UseShellExecute = $false
    $proc.StartInfo.RedirectStandardInput = $true
    $file = [IO.File]::OpenRead((Resolve-Path -LiteralPath $Source).Path)
    try {
        $started = $proc.Start()
        $pipe = $proc.StandardInput.BaseStream
        $buffer = New-Object byte[] 49152
        $next = 0
        while ($file.Position -lt $file.Length) {
            $count = 0
            while ($count -lt $buffer.Length -and $file.Position -lt $file.Length) {
                $read = $file.Read($buffer, $count, $buffer.Length - $count)
                if (!$read) { throw 'Không đọc được APK.' }
                $count += $read
            }
            $encoded = [Text.Encoding]::ASCII.GetBytes([Convert]::ToBase64String($buffer, 0, $count))
            if (!$pipe.WriteAsync($encoded, 0, $encoded.Length).Wait(15000)) {
                throw "USB ngừng truyền ở byte $($file.Position - $count)."
            }
            if ($file.Position -ge $next -or $file.Position -eq $file.Length) {
                Write-Host ("Đã gửi {0:N1}/{1:N1} MiB" -f ($file.Position / 1MB), ($file.Length / 1MB))
                $next = $file.Position + 4MB
            }
            Start-Sleep -Milliseconds 25
        }
        $pipe.Close()
        if (!$proc.WaitForExit(20000) -or $proc.ExitCode) { throw 'Không hoàn tất truyền APK.' }
    } finally {
        $file.Dispose()
        if ($started -and !$proc.HasExited) { $proc.Kill() }
        $proc.Dispose()
    }
}
if (!$VerifyInstalled) {
if (!(Test-Path -LiteralPath $Apk -PathType Leaf)) { throw "Thiếu APK $Apk" }
if ('arm64-v8a' -notin ($abis -split ',')) {
    throw 'Thiết bị cần hỗ trợ ARM64.'
}
# Keep user data. Never uninstall or downgrade if Android rejects the update.
$remote = '/data/local/tmp/aiplayer-' + [guid]::NewGuid().ToString('N') + '.apk'
try {
    if ($UsePush) { Invoke-PhoneAdb push -Z $Apk $remote }
    else { Send-PhoneApk $Apk $remote }
    $received = (Invoke-PhoneAdb shell sha256sum $remote) -join [Environment]::NewLine
    $expected = (Get-FileHash -LiteralPath $Apk -Algorithm SHA256).Hash
    # Android sha256sum prints the digest followed by whitespace and the file path.
    if ($received.Trim() -notmatch '^([0-9a-fA-F]{64})(?:[ \t]+\*?(.+))?$') {
        throw "Không đọc được SHA-256 từ điện thoại: $received"
    }
    $digest = $Matches[1]
    if ($Matches[2] -and $Matches[2] -cne $remote) {
        throw "Đường dẫn trong kết quả SHA-256 không đúng: $received"
    }
    if ($digest -ine $expected) {
        $size = Invoke-PhoneAdb shell stat -c %s $remote
        Write-Warning "Kích thước APK (byte) trên máy tính $((Get-Item -LiteralPath $Apk).Length), trên điện thoại $size."
        throw "SHA-256 không khớp. Máy tính: $expected. Điện thoại: $digest. Đã dừng trước khi cài đặt."
    }
    Write-Host "SHA-256 khớp: $expected"
    $install = if ($Smoke) { Invoke-PhoneAdb shell pm install -r -t $remote }
               else { Invoke-PhoneAdb shell pm install -r $remote }
    $install | Write-Host
    if (!($install -match '^Success')) { throw 'Android chưa xác nhận cài đặt.' }
} finally {
    try { Invoke-PhoneAdb shell rm -f $remote }
    catch { Write-Warning $_.Exception.Message }
}
}
$info = Invoke-PhoneAdb shell dumpsys package $package
if (!($info -match 'versionCode=26\b') -or !($info -match 'versionName=0\.2\.6\s*$')) {
    throw 'Không xác nhận được phiên bản 0.2.6 (26).'
}
if ($Smoke) {
    $runner = "$package.test/$package.VietnameseModelBenchmark"
    if ($EnduranceMinutes) {
        $path = Join-Path $root ".gradle\check026\endurance-$EnduranceMinutes.txt"
        "Started $(Get-Date -Format o)" | Set-Content -Encoding UTF8 $path
        Write-Host "Endurance $EnduranceMinutes min. $path"
        $parts = @('-s', $Serial) + $shellMode +
            @('am','instrument','-w','-r','-e','endurance',"$EnduranceMinutes",$runner)
        & $adb @parts | ForEach-Object {
            $_ | Write-Host
            $_ | Add-Content -Encoding UTF8 $path
        }
        if ($LASTEXITCODE) { throw 'ADB disconnected during endurance test.' }
        $result = @(Get-Content -Encoding UTF8 $path)
        $checks = @('telegram','playback')
    } else {
        $result = Invoke-AdbCommand -Parts (@('-s', $Serial) + $shellMode +
            @('am','instrument','-w','-r','-e','smoke','true',$runner)) -Seconds 360
        $result | Write-Host
        $result | Set-Content -Encoding UTF8 (Join-Path $root '.gradle\check026\phone-smoke.txt')
        $checks = @('manual','video','interruptions','telegramPagination','translation','tts')
    }
    $row = @($result -match '^INSTRUMENTATION_RESULT: benchmark=')
    if ($row.Count -ne 1 -or !($result -match '^INSTRUMENTATION_CODE: -1$')) {
        throw 'Instrumentation did not complete.'
    }
    $report = ($row[0] -replace '^INSTRUMENTATION_RESULT: benchmark=', '') | ConvertFrom-Json
    foreach ($name in $checks) {
        if ($report.$name -like 'SKIP *') { Write-Warning "$name $($report.$name)" }
        elseif ($report.$name -notlike 'PASS *') { throw "$name $($report.$name)" }
    }
}
$launch = Invoke-PhoneAdb shell am start -W -n "$package/.MainActivity"
$launch | Write-Host
Start-Sleep -Seconds 5
$processId = Invoke-PhoneAdb shell pidof $package
if (!($launch -match 'Status: ok') -or !(($processId -join ' ') -match '^\d+( \d+)*$')) {
    throw 'Không xác nhận được ứng dụng đã khởi động.'
}
Write-Host "AI Player 0.2.6 (26) đang chạy trên $model, PID $processId."
