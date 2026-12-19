param([string]$Serial = "")

$ErrorActionPreference = "Stop"
$apk = Join-Path $PSScriptRoot "release\晚安喵-v1.0-Android13+-release.apk"
if (-not (Test-Path -LiteralPath $apk -PathType Leaf)) {
    throw "缺少 $apk，请重新获取完整项目。"
}
if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
    throw "请先将 Android SDK 的 platform-tools 目录加入 PATH。"
}

$devices = @(adb devices | Where-Object { $_ -match '^\S+\s+(device|unauthorized|offline|recovery)\s*$' })
if ($devices.Count -ne 1 -or $devices[0] -notmatch '^(\S+)\s+device\s*$') {
    throw "请只连接一台手机，关闭模拟器，并在手机上允许 USB 调试。"
}
if ($Serial -and $Serial -cne $Matches[1]) {
    throw "当前连接的手机已变更，请重新确认。"
}
$Serial = $Matches[1]

Write-Host "正在安装晚安喵正式版，不会移除账号或自动激活。"
& adb -s $Serial install -r $apk
exit $LASTEXITCODE
