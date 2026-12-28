[CmdletBinding()]
param(
    [int]$VersionCode,
    [string]$VersionName,
    [Parameter(Mandatory = $true)][string]$ApkPath,
    [Parameter(Mandatory = $true)][string]$PackageBaseUrl,
    [string]$ReleaseNotesZhCn,
    [string]$ReleaseNotesEnUs,
    [string]$OutputPath,
    [string]$AssetUrlSuffix = "/download",
    # SHA-256 fingerprint of the official release signing certificate (hex, colons optional). Optional: defaults to
    # MYCODEX_ANDROID_RELEASE_CERT_SHA256, then to the registered official certificate; any value must match the latter.
    [string]$ExpectedCertificateSha256,
    # Allows a stable manifest for an APK whose cloud_api_origin is not the production origin.
    [switch]$AllowNonProductionCloudOrigin
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$versionFile = Join-Path $repoRoot "version.properties"
if (-not (Test-Path -LiteralPath $versionFile)) { throw "version.properties was not found." }
$properties = @{}
Get-Content -LiteralPath $versionFile -Encoding UTF8 | ForEach-Object {
    if ($_ -match '^\s*([^#=]+?)\s*=\s*(.*?)\s*$') { $properties[$matches[1]] = $matches[2] }
}
$sourceCode = 0
if (-not [int]::TryParse($properties.VERSION_CODE, [ref]$sourceCode) -or $sourceCode -le 0) { throw "VERSION_CODE is invalid." }
$sourceName = [string]$properties.VERSION_NAME
if ([string]::IsNullOrWhiteSpace($sourceName)) { throw "VERSION_NAME is invalid." }
if ($VersionCode -eq 0) { $VersionCode = $sourceCode }
if ([string]::IsNullOrWhiteSpace($VersionName)) { $VersionName = $sourceName }
if ($VersionCode -ne $sourceCode -or $VersionName -ne $sourceName) { throw "Requested version does not match version.properties." }
if ($VersionName.Length -gt 64 -or $VersionName -notmatch '^[A-Za-z0-9._-]+$') {
    throw "VERSION_NAME is not safe for Android release naming. Use 1-64 ASCII letters, digits, dots, underscores, or hyphens."
}
if ([string]::IsNullOrWhiteSpace($ReleaseNotesZhCn)) { throw "Stable releases require Chinese release notes." }
$productionCloudOrigin = "https://api.mycodex.zdyi.net"
# The public certificate pin is documented in docs/android-online-update-requirements.md.
# A supplied fingerprint must match this pin.
$officialCertificateSha256 = "a676faf63c3216406bab7727cbb82a6cd1e72b247496c99e5d2ad31623fff855"
if ([string]::IsNullOrWhiteSpace($ExpectedCertificateSha256)) { $ExpectedCertificateSha256 = $env:MYCODEX_ANDROID_RELEASE_CERT_SHA256 }
if ([string]::IsNullOrWhiteSpace($ExpectedCertificateSha256)) { $ExpectedCertificateSha256 = $officialCertificateSha256 }
if (($ExpectedCertificateSha256 -replace '[\s:]', '').ToLowerInvariant() -ne $officialCertificateSha256) {
    throw "The expected signing certificate SHA-256 does not match the registered official release certificate."
}
$expectedCertificate = ($ExpectedCertificateSha256 -replace '[\s:]', '').ToLowerInvariant()
if ($expectedCertificate -notmatch '^[0-9a-f]{64}$') {
    throw "The expected signing certificate SHA-256 must be 64 hexadecimal characters."
}

$apk = (Resolve-Path -LiteralPath $ApkPath).Path
$expectedName = "MyCodex-Android-v$VersionName-c$VersionCode.apk"
if ($expectedName.Length -gt 128) { throw "The Android release APK file name exceeds the client limit." }
if ((Split-Path -Leaf $apk) -ne $expectedName) { throw "APK file name must be $expectedName." }
if ($PackageBaseUrl -notmatch '^https://api\.gitcode\.com/api/v5/repos/gcw_SpGZ48lW/mycodex-updates/releases/android-v[^/]+-c[1-9][0-9]*/attach_files/$') {
    throw "PackageBaseUrl is not an allowed GitCode release attachment URL."
}

$sdkRoot = $env:ANDROID_SDK_ROOT
if ([string]::IsNullOrWhiteSpace($sdkRoot)) { $sdkRoot = $env:ANDROID_HOME }
if ([string]::IsNullOrWhiteSpace($sdkRoot)) {
    $localProperties = Join-Path $repoRoot "local.properties"
    if (Test-Path -LiteralPath $localProperties) {
        $sdkLine = Get-Content -LiteralPath $localProperties | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
        if ($sdkLine) { $sdkRoot = ($sdkLine -replace '^sdk\.dir=', '') -replace '\\\\', '\' }
    }
}
if (-not (Test-Path -LiteralPath $sdkRoot)) { throw "Android SDK was not found." }
$apkanalyzer = Get-ChildItem -Path (Join-Path $sdkRoot "cmdline-tools") -Recurse -Filter "apkanalyzer.bat" | Select-Object -First 1 -ExpandProperty FullName
$apksigner = Get-ChildItem -Path (Join-Path $sdkRoot "build-tools") -Directory | Sort-Object Name -Descending | ForEach-Object {
    Join-Path $_.FullName "apksigner.bat"
} | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (-not $apkanalyzer -or -not $apksigner) { throw "apkanalyzer or apksigner was not found in the Android SDK." }

function Invoke-ApkAnalyzer([string]$Field) {
    $value = (& $apkanalyzer manifest $Field $apk 2>&1 | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($value)) { throw "Unable to read APK $Field." }
    return $value
}

$apkApplicationId = Invoke-ApkAnalyzer "application-id"
$apkVersionCode = [long](Invoke-ApkAnalyzer "version-code")
$apkVersionName = Invoke-ApkAnalyzer "version-name"
$apkMinSdk = [int](Invoke-ApkAnalyzer "min-sdk")
$origin = (& $apkanalyzer resources value --config default --type string --name cloud_api_origin $apk | Out-String).Trim()
$uri = $null
if ($LASTEXITCODE -ne 0 -or -not [uri]::TryCreate($origin, [UriKind]::Absolute, [ref]$uri) -or
    $uri.Scheme -ne 'https' -or $uri.IsLoopback -or $uri.UserInfo -or $uri.Query -or $uri.Fragment -or $uri.AbsolutePath -ne '/') {
    throw "The release APK needs a public HTTPS cloud_api_origin. Rebuild with the mycodexApiOrigin Gradle property."
}
if ($origin.TrimEnd('/') -ne $productionCloudOrigin) {
    if (-not $AllowNonProductionCloudOrigin) {
        throw "The release APK cloud_api_origin is not the production origin $productionCloudOrigin. Rebuild without mycodexApiOrigin, or pass -AllowNonProductionCloudOrigin for a deliberate non-production stable release."
    }
    Write-Warning "Generating a stable manifest for an APK that uses the non-production cloud origin $origin."
}
if ($apkApplicationId -ne "com.mycodex.mobile") { throw "APK application ID mismatch." }
if ($apkVersionCode -ne $VersionCode -or $apkVersionName -ne $VersionName) { throw "APK version does not match version.properties." }
$stableManifestUrl = "https://api.gitcode.com/api/v5/repos/gcw_SpGZ48lW/mycodex-updates/releases/updates-android-stable/attach_files/android-stable.json/download"
$apkManifestUrl = (& $apkanalyzer resources value --config default --name update_manifest_url --type string $apk 2>&1 | Out-String).Trim()
if ($LASTEXITCODE -ne 0 -or $apkManifestUrl -ne $stableManifestUrl) { throw "APK stable manifest URL is invalid." }
$signatureOutput = (& $apksigner verify --print-certs $apk 2>&1 | Out-String)
if ($LASTEXITCODE -ne 0) { throw "APK signature verification failed." }
$signerCertificates = @([regex]::Matches($signatureOutput, '(?im)^(?:Signer #\d+ |V\d+(?:\.\d+)* Signer: )certificate SHA-256 digest:[ \t]*([0-9a-f]{64})[ \t]*\r?$') |
    ForEach-Object { $_.Groups[1].Value.ToLowerInvariant() } | Select-Object -Unique)
if ($signerCertificates.Count -eq 0) { throw "Unable to read the APK signing certificate SHA-256 fingerprint." }
if ($signerCertificates.Count -ne 1 -or $signerCertificates[0] -ne $expectedCertificate) {
    throw "APK signing certificate does not match the expected official release certificate SHA-256."
}
$certificateSha256 = $signerCertificates[0]

$size = (Get-Item -LiteralPath $apk).Length
$sha256 = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
$manifest = [ordered]@{
    schemaVersion = "1"
    channel = "stable"
    generatedAt = [DateTimeOffset]::UtcNow.ToString("yyyy-MM-dd'T'HH:mm:ss'Z'")
    packageBaseUrl = $PackageBaseUrl
    app = [ordered]@{
        applicationId = $apkApplicationId
        versionCode = $apkVersionCode
        versionName = $apkVersionName
        minimumAndroidApi = $apkMinSdk
        releaseDate = [DateTime]::UtcNow.ToString("yyyy-MM-dd")
        releaseNotes = [ordered]@{ "zh-CN" = [string]$ReleaseNotesZhCn; "en-US" = [string]$ReleaseNotesEnUs }
        asset = [ordered]@{
            url = "$expectedName$AssetUrlSuffix"
            fileName = $expectedName
            sha256 = $sha256
            size = $size
        }
    }
}
if ([string]::IsNullOrWhiteSpace($OutputPath)) { $OutputPath = Join-Path $repoRoot "artifacts\update\android-stable.json" }
$output = [IO.Path]::GetFullPath($OutputPath)
[IO.Directory]::CreateDirectory((Split-Path -Parent $output)) | Out-Null
$json = $manifest | ConvertTo-Json -Depth 8
[IO.File]::WriteAllText($output, $json + "`n", [Text.UTF8Encoding]::new($false))
$roundTrip = Get-Content -Raw -LiteralPath $output -Encoding UTF8 | ConvertFrom-Json
if ($roundTrip.schemaVersion -ne "1" -or $roundTrip.channel -ne "stable" -or $roundTrip.app.asset.sha256 -ne $sha256) {
    throw "Generated manifest verification failed."
}
Write-Host "Android update manifest generated: $output"
Write-Host "APK: $expectedName ($size bytes)"
Write-Host "SHA-256: $sha256"
Write-Host "Signing certificate SHA-256: $certificateSha256"
