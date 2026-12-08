# build_one.ps1 - единая сборка LyricBridge и загрузка на телефон
$ROOT = $PSScriptRoot
$ADB  = "C:\Users\Administrator\AppData\Local\Android\Sdk\platform-tools\adb.exe"
$MAN  = Join-Path $ROOT "AndroidManifest.xml"
$APK  = Join-Path $ROOT "LyricBridge.apk"

# единый вариант: один пакет, одно название, одна иконка
$s = Get-Content $MAN -Raw
$s = [regex]::Replace($s, 'package="[^"]*"', 'package="com.netease.cloudmusic"')
$s = [regex]::Replace($s, 'android:label="[^"]*"', 'android:label="LyricBridge"')
$s = [regex]::Replace($s, 'android:icon="@drawable/[^"]*"', 'android:icon="@drawable/ic_all"')
Set-Content -Path $MAN -Value $s -Encoding UTF8

if (Test-Path $APK) { Remove-Item $APK -Force }
& powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $ROOT "build.ps1") 2>&1 | Out-Null

if (-not (Test-Path $APK)) {
    Write-Host "BUILD FAILED"
    exit 1
}

Copy-Item $APK (Join-Path $ROOT "LyricBridge-single.apk") -Force
$size = [math]::Round((Get-Item $APK).Length / 1KB, 1)
Write-Host "built: LyricBridge.apk  $size KiB"

# старые две папки убираем, кладём одну
& $ADB shell "rm -rf /sdcard/Download/LyricBridge-Tidal /sdcard/Download/LyricBridge-All"
& $ADB shell "mkdir -p /sdcard/Download/LyricBridge"
& $ADB push $APK "/sdcard/Download/LyricBridge/LyricBridge.apk" | Out-Null
& $ADB shell "ls -l /sdcard/Download/LyricBridge"
