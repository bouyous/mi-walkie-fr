# Script de compilation autonome (sans Gradle) pour Mi Walkie FR
# Prérequis : Android SDK (build-tools + platform android-36) et JDK 11+
param(
    [string]$SdkPath = "$env:LOCALAPPDATA\Android\Sdk",
    [string]$BuildTools = "36.0.0",
    [string]$Platform = "android-36",
    [string]$JavaHome = "C:\Program Files\Android\Android Studio\jbr",
    [string]$Keystore = "$PSScriptRoot\debug.keystore",
    [switch]$Install
)

$ErrorActionPreference = "Stop"

if (Test-Path $JavaHome) {
    $env:JAVA_HOME = $JavaHome
    $env:PATH = "$JavaHome\bin;$env:PATH"
}

$bt = Join-Path $SdkPath "build-tools\$BuildTools"
$androidJar = Join-Path $SdkPath "platforms\$Platform\android.jar"
$adb = Join-Path $SdkPath "platform-tools\adb.exe"
$build = Join-Path $PSScriptRoot "build"

if (-not (Test-Path $Keystore)) {
    Write-Host "Création d'un keystore de debug local ($Keystore)..."
    & keytool -genkeypair -v -keystore $Keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=MiWalkieFR,O=Local,C=FR"
}

Remove-Item -Recurse -Force "$build\classes","$build\dex","$build\app-unaligned.apk","$build\app-aligned.apk","$build\mi-walkie-fr.apk" -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$build\classes","$build\dex" | Out-Null

& "$bt\aapt2.exe" link -o "$build\app-unaligned.apk" -I $androidJar --manifest "$PSScriptRoot\AndroidManifest.xml" --auto-add-overlay
& javac -source 11 -target 11 -classpath $androidJar -d "$build\classes" "$PSScriptRoot\src\fr\seal1s\offline\SealProtocol.java" "$PSScriptRoot\src\fr\seal1s\offline\MainActivity.java"
$classFiles = Get-ChildItem "$build\classes" -Recurse -Filter '*.class' | Select-Object -ExpandProperty FullName
& "$bt\d8.bat" --lib $androidJar --min-api 33 --output "$build\dex" @classFiles

Push-Location "$build\dex"
& jar uf "$build\app-unaligned.apk" classes.dex
Pop-Location

& "$bt\zipalign.exe" -f 4 "$build\app-unaligned.apk" "$build\app-aligned.apk"
& "$bt\apksigner.bat" sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --out "$build\mi-walkie-fr.apk" "$build\app-aligned.apk"

Write-Host "APK généré : $build\mi-walkie-fr.apk"

if ($Install) {
    & $adb install -r "$build\mi-walkie-fr.apk"
}
