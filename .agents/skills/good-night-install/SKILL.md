---
name: good-night-install
description: 在 Windows 上帮用户安装晚安喵（good-night，com.goodnight）正式版，检查 Android 手机的激活条件，处理安装或授权报错，并在用户明确确认后激活设备所有者权限。
---

# 晚安喵安装与激活

在连接手机的 Windows 电脑上执行命令。用中文报告当前进度，手机上的操作每次只讲一步，等用户完成再继续。不要让用户复制命令、发送账号列表或提供验证码。回复中隐藏设备编号、账号和本机路径。

## 准备正式版和 ADB

1. 以本文件所在目录的 `../../..` 为仓库根目录，在那里运行 PowerShell。若只拿到在线说明，先获取 `https://github.com/whohh12138/good-night` 的完整项目，或使用用户解压的副本。需要 `install.ps1` 和 `release/晚安喵-v1.0-Android13+-release.apk`。缺文件时停止并从同一仓库补齐。
2. **只安装仓库提供的 release 包**。不要构建或安装 debug、testOnly、未签名包或第三方 APK。无需 Android Studio、JDK 或 Gradle。
3. 用 `Get-Command adb -ErrorAction SilentlyContinue` 查找 ADB。缺少时先查 `$env:ANDROID_HOME\platform-tools` 和 `$env:LOCALAPPDATA\Android\Sdk\platform-tools`。仍找不到时，从 [Google 官方下载 Windows Platform-Tools](https://dl.google.com/android/repository/platform-tools-latest-windows.zip)，解压到本次工作目录。仅在当前 PowerShell 进程中把含 `adb.exe` 的目录加到 `$env:Path` 开头。后续命令若另开进程，需重新设置。

## 确认目标手机

请用户只连接自己有权管理的一台手机，关闭模拟器。在手机设置中搜索「开发者选项」，开启「USB 调试」。若找不到入口，根据机型引导用户打开开发者选项。只允许信任的电脑调试。

```powershell
$devices = @(adb devices | Select-Object -Skip 1 | Where-Object { $_.Trim() })
if ($devices.Count -ne 1 -or $devices[0] -notmatch '^(\S+)\s+device\s*$') {
    throw "请检查手机连接和 USB 调试授权。"
}
$serial = $Matches[1]
function Read-GoodNightDevice {
    $result = & adb -s $serial shell @args
    if ($LASTEXITCODE -ne 0) { throw "无法读取手机信息，请检查连接和调试权限。" }
    return ($result | Out-String).Trim()
}
$manufacturer = Read-GoodNightDevice getprop ro.product.manufacturer
$brand = Read-GoodNightDevice getprop ro.product.brand
$model = Read-GoodNightDevice getprop ro.product.model
$android = Read-GoodNightDevice getprop ro.build.version.release
$sdk = Read-GoodNightDevice getprop ro.build.version.sdk
"$manufacturer / $brand $model | Android $android (API $sdk)"
if ($sdk -notmatch '^\d+$' -or [int]$sdk -lt 33) { throw "无法确认系统为 Android 13 或更高版本。" }
if ("$manufacturer $brand" -match 'huawei') { throw "暂不支持华为设备。" }
Read-GoodNightDevice pm list packages --user 0 com.goodnight
```

- 没有设备或 `offline` 时，先检查数据线、USB 接口和驱动。`unauthorized` 时请用户解锁手机并点「允许 USB 调试」。多台设备时请用户只保留目标手机。
- 向用户说明机型。鸿蒙设备停止安装，荣耀设备提示可能存在厂商限制。后续代码块在同一个 PowerShell 会话中执行。若会话重开，重新识别并确认目标手机。不要把设备编号写入文件。

## 安装并检查

查询结果中没有完整一行 `package:com.goodnight` 时，运行 `.\install.ps1 -Serial $serial`，手机上的安装由用户确认。安装失败就停下。若已有此包，直接检查。遇到签名冲突或版本降级时，不要卸载、清数据或强制降级。

先检查设备管理状态和安装包。任何一步抛错都要停止，不能继续执行后面的代码块。

```powershell
$policy = Read-GoodNightDevice dumpsys device_policy
if ($policy -match '(?m)^\s*(?:Current )?Device Owner:\s*admin=ComponentInfo\{([^}]+)\}') {
    if ($Matches[1] -notin 'com.goodnight/.AdminReceiver','com.goodnight/com.goodnight.AdminReceiver') {
        throw "已有其他设备所有者。"
    }
    "晚安喵已经激活，无需再次授权。"
} elseif ($policy -notmatch 'Device Policy Manager' -or $policy -match '(?m)^\s*(?:Current )?Device Owner:') {
    throw "无法确认设备所有者。"
} elseif ($policy -match '(?m)^\s*Profile Owner\s*(?:\(User \d+\))?:') {
    throw "已有工作资料管理者。"
} else {
    $package = Read-GoodNightDevice dumpsys package com.goodnight
    if ($package -notmatch 'com\.goodnight(?:/\.|\.)AdminReceiver\b') { throw "未找到晚安喵设备管理组件。" }
    if ($package -notmatch '(?:pkgFlags|flags)=\[[^\]]*\]') { throw "无法确认安装包类型。" }
    if ($package -match '(?:pkgFlags|flags)=\[[^\]]*\b(DEBUGGABLE|TEST_ONLY)\b') { throw "检测到调试版或测试版。" }
    "安装包检查通过，尚未激活。"
}
```

若已激活，请用户确认首页状态并结束，不再检查账号或重复激活。若尚未激活且原安装包来源不明，先向用户说明，再运行 `.\install.ps1 -Serial $serial` 安装仓库正式版并重新检查。确认是正式版后继续。不要输出原始账号、用户或设备管理信息。

```powershell
if ("$manufacturer $brand" -match 'xiaomi|redmi|poco') {
    if ((Read-GoodNightDevice getprop persist.security.adbinput) -ne '1') {
        throw "请检查小米 USB 调试（安全设置）。"
    }
}
$users = [regex]::Matches((Read-GoodNightDevice pm list users), 'UserInfo\{(\d+):')
if ($users.Count -eq 0) { throw "无法读取用户列表。" }
if ($users.Count -ne 1 -or $users[0].Groups[1].Value -ne '0') { throw "检测到额外用户、分身或工作资料。" }
$accounts = Read-GoodNightDevice dumpsys account
if ($accounts -notmatch 'Accounts:\s*\d+') { throw "无法确认系统账号数量。" }
if ($accounts -match 'Accounts:\s*[1-9]\d*|Account\s*\{name=') { throw "检测到系统账号。" }
$provisioned = Read-GoodNightDevice settings get global device_provisioned
$setup = Read-GoodNightDevice settings get secure user_setup_complete
"初始化信息 device_provisioned=$provisioned, user_setup_complete=$setup"
"激活环境检查通过。"
```

## 处理检查结果

一次处理一个阻塞项。用户处理后重新检查，安装成功的手机无需重复安装。初始化信息仅供参考。

| 检查结果 | 操作 |
| --- | --- |
| 已有其他设备所有者或工作资料管理者 | 停止并建议联系管理员。 |
| 小米或 HyperOS 提示授权不足 | 引导用户在开发者选项中检查「USB 调试（安全设置）」。安装被手机拦截时检查「USB 安装」。 |
| 仍有系统账号 | 先说明移除账号会清除关联的本机邮件、联系人和设置，未同步的数据可能丢失。确认用户已有备份且能重新登录，再引导其在「设置 → 账号与同步」自行决定是否移除。 |
| 额外用户、分身或工作资料 | 说明删除可能清空其中的应用和文件。让用户先备份，自行决定是否处理。 |
| 无法识别安装包、管理组件或设备状态 | 暂停激活，说明哪一项无法确认。不要跳过检查。 |

不要替用户移除账号、删除用户或工作资料、恢复出厂设置、锁定规则或限制应用。用户不愿承担风险时停下，告知已完成的步骤。

## 确认后激活

仅当用户要求激活、正式版已安装、当前未激活且本次输出「激活环境检查通过」时，单独询问用户。

> 激活后，晚安喵可以读取应用列表、冻结应用、限制卸载和手动调整时间。以后如果你再点「锁定设置」，手机端将无法撤销锁定或移除最高权限。现在是否同意在这台手机上激活？本次不会锁定设置。

等用户明确同意后，核对仍是原手机。若连接或检查条件发生变化，重新检查。只执行一次以下命令。

```powershell
adb -s $serial shell dpm set-device-owner com.goodnight/.AdminReceiver
```

看到 `Success` 后，请用户打开晚安喵，确认首页显示「最高权限已激活」。失败时根据错误说明下一步，不要反复执行。若尚未确认首页，明确告知用户仍需确认。完成后提醒用户按需重新登录账号、检查数据并关闭 USB 调试，首次使用先不要锁定设置。
