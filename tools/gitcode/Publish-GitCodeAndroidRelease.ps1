[CmdletBinding()]
param(
    [string]$ReleaseNotesZhCn,
    [string]$ReleaseNotesEnUs,
    [string]$Token,
    # SHA-256 fingerprint of the official release signing certificate (hex, colons optional). Optional: defaults to
    # MYCODEX_ANDROID_RELEASE_CERT_SHA256, then to the registered official certificate; any value must match the latter.
    [string]$ExpectedCertificateSha256,
    # Allows a release APK whose cloud API origin is not https://api.mycodex.zdyi.net (Gradle and manifest checks).
    [switch]$AllowNonProductionCloudOrigin,
    [switch]$PrepareOnly,
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$remotes = @(& git -C $repoRoot remote 2>$null)
if ($remotes -contains "gitcode") { throw "Refusing to run while the Android source repository has a gitcode remote." }
if ([string]::IsNullOrWhiteSpace($ReleaseNotesZhCn)) { throw "Stable releases require Chinese release notes." }
# The public certificate pin is documented in docs/android-online-update-requirements.md.
# A supplied fingerprint must match this pin.
$officialCertificateSha256 = "a676faf63c3216406bab7727cbb82a6cd1e72b247496c99e5d2ad31623fff855"
if ([string]::IsNullOrWhiteSpace($ExpectedCertificateSha256)) { $ExpectedCertificateSha256 = $env:MYCODEX_ANDROID_RELEASE_CERT_SHA256 }
if ([string]::IsNullOrWhiteSpace($ExpectedCertificateSha256)) { $ExpectedCertificateSha256 = $officialCertificateSha256 }
if (($ExpectedCertificateSha256 -replace '[\s:]', '').ToLowerInvariant() -ne $officialCertificateSha256) {
    throw "The expected signing certificate SHA-256 does not match the registered official release certificate."
}

$properties = @{}
Get-Content -LiteralPath (Join-Path $repoRoot "version.properties") -Encoding UTF8 | ForEach-Object {
    if ($_ -match '^\s*([^#=]+?)\s*=\s*(.*?)\s*$') { $properties[$matches[1]] = $matches[2] }
}
$versionCode = [int]$properties.VERSION_CODE
$versionName = [string]$properties.VERSION_NAME
if ($versionCode -le 0 -or [string]::IsNullOrWhiteSpace($versionName)) { throw "version.properties is invalid." }
if ($versionName.Length -gt 64 -or $versionName -notmatch '^[A-Za-z0-9._-]+$') {
    throw "VERSION_NAME is not safe for Android release naming. Use 1-64 ASCII letters, digits, dots, underscores, or hyphens."
}
$releaseTag = "android-v$versionName-c$versionCode"
$assetName = "MyCodex-Android-v$versionName-c$versionCode.apk"
if ($assetName.Length -gt 128) { throw "The Android release APK file name exceeds the client limit." }
$artifactDir = Join-Path $repoRoot "artifacts\update"
$versionedApk = Join-Path $artifactDir $assetName
$manifestPath = Join-Path $artifactDir "android-stable.json"
$apiBase = "https://api.gitcode.com/api/v5/repos/gcw_SpGZ48lW/mycodex-updates"
$publicRepository = "https://gitcode.com/gcw_SpGZ48lW/mycodex-updates.git"
$packageBaseUrl = "$apiBase/releases/$releaseTag/attach_files/"
$publicApk = "$packageBaseUrl$assetName/download"
$pointerTag = "updates-android-stable"
$manifestUrl = "$apiBase/releases/$pointerTag/attach_files/android-stable.json/download"
$gradleArguments = @("-p", $repoRoot, "assembleRelease")
if ($AllowNonProductionCloudOrigin) { $gradleArguments += "-PmycodexAllowNonProductionApiOrigin=true" }
[IO.Directory]::CreateDirectory($artifactDir) | Out-Null

function Test-PublicTag([string]$Tag) {
    $text = (& git ls-remote --tags $publicRepository "refs/tags/$Tag" | Out-String).Trim()
    if ($LASTEXITCODE -ne 0) { throw "Unable to query the GitCode release tag." }
    return -not [string]::IsNullOrWhiteSpace($text)
}
# Every public build needs a unique versionCode that is higher than every versionCode already released,
# including release tags whose publication stopped before the stable pointer moved.
function Assert-VersionCodeIsUnpublished {
    $lines = @(& git ls-remote --tags $publicRepository "refs/tags/android-v*")
    if ($LASTEXITCODE -ne 0) { throw "Unable to list the GitCode Android release tags." }
    foreach ($line in $lines) {
        if ($line -notmatch '\trefs/tags/(android-v[^\s^]+-c([1-9][0-9]*))(?:\^\{\})?$') { continue }
        $tag = $matches[1]
        $publishedCode = [long]$matches[2]
        if ($publishedCode -eq $versionCode -and $tag -cne $releaseTag) {
            throw "versionCode $versionCode is already used by release tag $tag; increase versionCode."
        }
        if ($publishedCode -gt $versionCode) {
            throw "A higher versionCode $publishedCode is already published as $tag; increase versionCode."
        }
    }
}
# Returns $true when the live stable pointer already serves exactly this APK (a retried publication).
function Test-LiveStableManifest([string]$CandidateSha256) {
    if (-not (Test-PublicTag $pointerTag)) { return $false }
    $live = $null
    try {
        $live = Invoke-RestMethod -Uri $manifestUrl -TimeoutSec 120
        if ($live -is [string]) { $live = $live | ConvertFrom-Json }
    } catch {
        $status = 0
        try { $status = [int]$_.Exception.Response.StatusCode } catch { $status = 0 }
        if ($status -ne 404) { throw "Unable to read the live Android stable manifest; refusing to publish." }
        Write-Warning "The stable pointer has no manifest attachment; relying on the release tag check."
        return $false
    }
    $liveCode = 0L
    if ($live.channel -ne "stable" -or -not [long]::TryParse([string]$live.app.versionCode, [ref]$liveCode) -or $liveCode -le 0) {
        throw "The live Android stable manifest is invalid; refusing to publish."
    }
    if ($liveCode -gt $versionCode) {
        throw "The live stable versionCode $liveCode is higher than $versionCode; increase versionCode."
    }
    if ($liveCode -lt $versionCode) { return $false }
    if ([string]$live.app.asset.fileName -cne $assetName -or [string]$live.app.asset.sha256 -cne $CandidateSha256) {
        throw "versionCode $versionCode is already live with a different APK; increase versionCode."
    }
    return $true
}
function Confirm-PublicAsset([string]$Url, [string]$ExpectedPath) {
    $temporary = [IO.Path]::GetTempFileName()
    try {
        try {
            Invoke-WebRequest -Uri $Url -OutFile $temporary -TimeoutSec 900 -UseBasicParsing
        } catch {
            throw "Unable to download the public Android release asset."
        }
        if ((Get-Item $temporary).Length -ne (Get-Item $ExpectedPath).Length) {
            throw "Published APK differs from the candidate; increase versionCode."
        }
        if ((Get-FileHash $temporary -Algorithm SHA256).Hash -ne (Get-FileHash $ExpectedPath -Algorithm SHA256).Hash) {
            throw "Published APK differs from the candidate; increase versionCode."
        }
    } finally {
        Remove-Item -LiteralPath $temporary -Force -ErrorAction SilentlyContinue
    }
}

if ($PrepareOnly) {
    if (-not $SkipBuild) {
        & (Join-Path $repoRoot "gradlew.bat") @gradleArguments
        if ($LASTEXITCODE -ne 0) { throw "Android stable release build failed." }
    }
    $builtApk = Join-Path $repoRoot "app\build\outputs\apk\release\app-release.apk"
    if (-not (Test-Path -LiteralPath $builtApk)) { throw "Release APK was not found: $builtApk" }
    Copy-Item -LiteralPath $builtApk -Destination $versionedApk -Force
} else {
    $worktreeStatus = (& git -C $repoRoot status --porcelain | Out-String).Trim()
    if (-not [string]::IsNullOrWhiteSpace($worktreeStatus)) { throw "Live publication requires a clean working tree." }
    if ([string]::IsNullOrWhiteSpace($Token)) { $Token = $env:GITCODE_TOKEN }
    if ([string]::IsNullOrWhiteSpace($Token)) { throw "GitCode token is required for live publication." }
    Assert-VersionCodeIsUnpublished
    if (-not $SkipBuild) {
        & (Join-Path $repoRoot "gradlew.bat") @gradleArguments
        if ($LASTEXITCODE -ne 0) { throw "Android stable release build failed." }
    }
    $builtApk = Join-Path $repoRoot "app\build\outputs\apk\release\app-release.apk"
    if (-not (Test-Path -LiteralPath $builtApk)) { throw "Release APK was not found: $builtApk" }
    Copy-Item -LiteralPath $builtApk -Destination $versionedApk -Force
}

& (Join-Path $repoRoot "tools\update\New-MyCodexAndroidUpdateManifest.ps1") `
    -ApkPath $versionedApk -PackageBaseUrl $packageBaseUrl `
    -ReleaseNotesZhCn $ReleaseNotesZhCn -ReleaseNotesEnUs $ReleaseNotesEnUs -OutputPath $manifestPath `
    -ExpectedCertificateSha256 $ExpectedCertificateSha256 -AllowNonProductionCloudOrigin:$AllowNonProductionCloudOrigin
if ($LASTEXITCODE -ne 0) { throw "Manifest generation failed." }

if ($PrepareOnly) {
    Write-Host "Prepared stable-channel APK without publishing:"
    Write-Host "  Pointer channel: stable"
    Write-Host "  APK: $versionedApk"
    Write-Host "  Manifest: $manifestPath"
    return
}

function Invoke-GitCodeApi([string]$Method, [string]$Path, [hashtable]$Body) {
    $request = @{} + $Body
    $request.access_token = $Token
    try {
        Invoke-RestMethod -Method $Method -Uri "$apiBase/$Path" -Body $request -TimeoutSec 120
    } catch {
        throw "GitCode release operation failed."
    }
}
function New-Release([string]$Tag, [string]$Name, [string]$Body) {
    Invoke-GitCodeApi "Post" "releases" @{ tag_name = $Tag; name = $Name; body = $Body; target_commitish = "main" } | Out-Null
}
function Send-Asset([string]$Tag, [string]$Path) {
    $name = Split-Path -Leaf $Path
    $tokenEncoded = [Uri]::EscapeDataString($Token)
    $nameEncoded = [Uri]::EscapeDataString($name)
    try {
        $upload = Invoke-RestMethod -Uri "$apiBase/releases/$Tag/upload_url?access_token=$tokenEncoded&file_name=$nameEncoded" -TimeoutSec 120
    } catch {
        throw "Unable to request GitCode asset upload authorization."
    }
    $headers = @{}
    $upload.headers.PSObject.Properties | ForEach-Object { $headers[$_.Name] = [string]$_.Value }
    try {
        Invoke-WebRequest -Method Put -Uri $upload.url -Headers $headers -InFile $Path -ContentType "application/octet-stream" -TimeoutSec 900 -UseBasicParsing | Out-Null
    } catch {
        throw "Unable to upload the GitCode release asset."
    }
}
function Remove-Pointer([string]$Tag) {
    if (-not (Test-PublicTag $Tag)) { return }
    $askPass = Join-Path $env:TEMP "mycodex-gitcode-askpass-$PID.cmd"
    # Git passes the whole prompt, such as "Username for 'https://gitcode.com': ", as one quoted argument.
    $askPassScript = @(
        '@echo off',
        'setlocal',
        'set "MYCODEX_ASKPASS_PROMPT=%~1"',
        'if /I "%MYCODEX_ASKPASS_PROMPT:~0,8%"=="Username" (echo gcw_SpGZ48lW) else (echo %GITCODE_TOKEN%)'
    ) -join "`r`n"
    try {
        [IO.File]::WriteAllText($askPass, $askPassScript + "`r`n", [Text.Encoding]::ASCII)
        $oldAsk = $env:GIT_ASKPASS; $oldPrompt = $env:GIT_TERMINAL_PROMPT; $oldToken = $env:GITCODE_TOKEN
        $env:GIT_ASKPASS = $askPass; $env:GIT_TERMINAL_PROMPT = "0"; $env:GITCODE_TOKEN = $Token
        & git -c credential.helper= push https://gitcode.com/gcw_SpGZ48lW/mycodex-updates.git ":refs/tags/$Tag"
        if ($LASTEXITCODE -ne 0) { throw "Unable to replace the Android update pointer." }
    } finally {
        $env:GIT_ASKPASS = $oldAsk; $env:GIT_TERMINAL_PROMPT = $oldPrompt; $env:GITCODE_TOKEN = $oldToken
        Remove-Item -LiteralPath $askPass -Force -ErrorAction SilentlyContinue
    }
}

Assert-VersionCodeIsUnpublished
$alreadyLive = Test-LiveStableManifest (Get-FileHash -LiteralPath $versionedApk -Algorithm SHA256).Hash.ToLowerInvariant()
$releaseExists = Test-PublicTag $releaseTag
if ($releaseExists) {
    Confirm-PublicAsset $publicApk $versionedApk
} else {
    New-Release $releaseTag "MyCodex Android $versionName" (($ReleaseNotesZhCn + "`n`n" + $ReleaseNotesEnUs).Trim())
    Send-Asset $releaseTag $versionedApk
    Confirm-PublicAsset $publicApk $versionedApk
}

if ($alreadyLive) {
    Write-Host "The stable pointer already serves this APK for $releaseTag; verifying without replacing it."
} else {
    Remove-Pointer $pointerTag
    New-Release $pointerTag "Android stable update manifest" "MyCodex Android stable update pointer."
    Send-Asset $pointerTag $manifestPath
}
try {
    $published = Invoke-RestMethod -Uri $manifestUrl -TimeoutSec 120
} catch {
    throw "Unable to verify the published Android update manifest."
}
if ([long]$published.app.versionCode -ne $versionCode -or $published.channel -ne "stable") { throw "Published manifest verification failed." }
Confirm-PublicAsset $publicApk $versionedApk
Write-Host "Published $releaseTag; stable pointer updated last: $manifestUrl"
