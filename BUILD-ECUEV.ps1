param(
    [Parameter(Mandatory=$true)][string]$Keystore,
    [string]$PreviousApk = "",
    [string]$Sdk = $env:ANDROID_HOME
)
$ErrorActionPreference = 'Stop'
if (-not $Sdk) { $Sdk = $env:ANDROID_SDK_ROOT }
if (-not $Sdk) { throw 'Set ANDROID_HOME to an installed Android SDK.' }
$ks = (Resolve-Path -LiteralPath $Keystore).Path
$signer = Join-Path $Sdk 'build-tools\35.0.0\apksigner.bat'
if (-not (Test-Path $signer)) { throw 'Install Android SDK Build Tools 35.0.0.' }
if ($PreviousApk) { $PreviousApk = (Resolve-Path -LiteralPath $PreviousApk).Path }
Push-Location $PSScriptRoot
try {
    if (Test-Path '.\gradlew.bat') { & .\gradlew.bat --no-daemon :app:assembleRelease }
    else { & gradle --no-daemon :app:assembleRelease }
    if ($LASTEXITCODE -ne 0) { throw 'Gradle build failed.' }
    $unsigned = 'app\build\outputs\apk\release\app-release-unsigned.apk'
    if (-not (Test-Path $unsigned)) { throw 'Unsigned release APK missing.' }
    $out = 'CityrayFloatingClock-1.2.7-ecuev.apk'
    & $signer sign --ks $ks --ks-type PKCS12 --ks-key-alias ecuev-android --v4-signing-enabled false --out $out $unsigned
    if ($LASTEXITCODE -ne 0) { throw 'Signing failed.' }
    $verified = & $signer verify --min-sdk-version 30 --max-sdk-version 30 --print-certs $out
    if ($LASTEXITCODE -ne 0) { throw 'APK verification failed.' }
    $verified | Write-Host
    if ($PreviousApk) {
        $old = & $signer verify --min-sdk-version 30 --max-sdk-version 30 --print-certs $PreviousApk
        if ($LASTEXITCODE -ne 0) { throw 'Previous APK verification failed.' }
        $oldHash = @($old | Where-Object { $_ -match '^Signer #\d+ certificate SHA-256 digest:' })
        $newHash = @($verified | Where-Object { $_ -match '^Signer #\d+ certificate SHA-256 digest:' })
        if ($oldHash.Count -eq 0 -or $newHash.Count -eq 0 -or (Compare-Object $oldHash $newHash)) { throw 'Signing certificates differ; do not install as an update.' }
        Write-Host 'Signing certificates match.'
    }
    Write-Host "APK: $PSScriptRoot\$out"
} finally { Pop-Location }
