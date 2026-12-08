# build.ps1 - builds LyricBridge APK without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner
$ErrorActionPreference = "Stop"

$SDK   = "C:\Users\Administrator\AppData\Local\Android\Sdk"
$BT    = "$SDK\build-tools\35.0.1"
$PLAT  = "$SDK\platforms\android-35\android.jar"
$JDK   = "C:\Program Files\Android\Android Studio\jbr"
$ROOT  = $PSScriptRoot

$env:JAVA_HOME = $JDK
$env:PATH = "$JDK\bin;$BT;$env:PATH"

$Work = Join-Path $ROOT "build"
Remove-Item -Recurse -Force $Work -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$Work\gen","$Work\classes","$Work\dex" | Out-Null

Write-Host "== 1. aapt2 compile =="
& "$BT\aapt2.exe" compile --dir "$ROOT\res" -o "$Work\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "== 2. aapt2 link =="
& "$BT\aapt2.exe" link -o "$Work\base.apk" -I $PLAT --manifest "$ROOT\AndroidManifest.xml" --java "$Work\gen" "$Work\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "== 3. javac =="
$srcs = Get-ChildItem -Recurse -Filter *.java "$ROOT\src","$Work\gen" | ForEach-Object { $_.FullName }
& "$JDK\bin\javac.exe" -encoding UTF-8 -source 11 -target 11 -nowarn -classpath $PLAT -d "$Work\classes" $srcs
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "== 4. d8 =="
$classes = Get-ChildItem -Recurse -Filter *.class "$Work\classes" | ForEach-Object { $_.FullName }
& "$BT\d8.bat" --release --lib $PLAT --min-api 26 --output "$Work\dex" $classes
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "== 5. pack classes.dex into APK =="
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apk = "$Work\base.apk"
$zip = [System.IO.Compression.ZipFile]::Open($apk, 'Update')
$dex = Join-Path $Work "dex\classes.dex"
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dex, "classes.dex") | Out-Null
$zip.Dispose()

Write-Host "== 6. zipalign =="
& "$BT\zipalign.exe" -f 4 $apk "$Work\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "== 7. keystore + sign =="
$ks = Join-Path $ROOT "debug.keystore"
if (-not (Test-Path $ks)) {
    & "$JDK\bin\keytool.exe" -genkeypair -keystore $ks -storepass android -keypass android `
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=Android Debug,O=Android,C=US" 2>&1 | Out-Null
}
$out = Join-Path $ROOT "LyricBridge.apk"
if (Test-Path $out) { Remove-Item $out -Force }
& "$BT\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android `
    --min-sdk-version 26 --out $out "$Work\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& "$BT\apksigner.bat" verify --print-certs $out | Select-Object -First 3
Write-Host ""
Write-Host "DONE: $out  ($([math]::Round((Get-Item $out).Length/1KB,1)) KiB)"
