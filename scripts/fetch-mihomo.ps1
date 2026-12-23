<#
.SYNOPSIS
    Fetch and verify the official MetaCubeX/mihomo ARM64 core for the embedded proxy.

.DESCRIPTION
    Downloads the official release asset mihomo-android-arm64-v8-v1.19.35.gz from
    https://github.com/MetaCubeX/mihomo/releases/tag/v1.19.35, decompresses it to
    app/src/main/jniLibs/arm64-v8a/libmihomo.so and verifies the SHA-256 of the
    DECOMPRESSED binary. On mismatch the target file is deleted and the script exits 1.

.PARAMETER Force
    Re-download even when the existing local binary already matches the pinned SHA-256.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/fetch-mihomo.ps1
#>
[CmdletBinding()]
param(
    [switch]$Force
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$MihomoVersion  = '1.19.35'
$AssetName      = "mihomo-android-arm64-v8-v$MihomoVersion.gz"
$DownloadUrl    = "https://github.com/MetaCubeX/mihomo/releases/download/v$MihomoVersion/$AssetName"
$ExpectedSha256 = 'e46bfa99847ccfd88e68cd5b3afc522d90b132fd7b699ea92f4527ef13f86a79'

$ScriptDir   = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot    = Split-Path -Parent $ScriptDir
$TargetDir   = Join-Path $RepoRoot 'app\src\main\jniLibs\arm64-v8a'
$TargetFile  = Join-Path $TargetDir 'libmihomo.so'

function Get-Sha256Hex {
    param([Parameter(Mandatory = $true)][string]$Path)
    return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

function Test-VerifiedBinary {
    param([Parameter(Mandatory = $true)][string]$Path)
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return $false }
    try {
        return ((Get-Sha256Hex -Path $Path) -eq $ExpectedSha256)
    } catch {
        return $false
    }
}

if (-not $Force -and (Test-VerifiedBinary -Path $TargetFile)) {
    Write-Host "OK: $TargetFile already exists and matches SHA-256 $ExpectedSha256"
    Write-Host '    (skipping download; use -Force to re-fetch)'
    exit 0
}

if (-not (Test-Path -LiteralPath $TargetDir)) {
    New-Item -ItemType Directory -Path $TargetDir -Force | Out-Null
}

$TempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("mihomo-fetch-" + [System.Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $TempDir -Force | Out-Null
$TempGz  = Join-Path $TempDir $AssetName
$TempBin = Join-Path $TempDir 'libmihomo.so'

try {
    Write-Host "Downloading MetaCubeX/mihomo v$MihomoVersion ($AssetName) ..."
    try {
        [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    } catch { }
    $ProgressPreference = 'SilentlyContinue'
    Invoke-WebRequest -Uri $DownloadUrl -OutFile $TempGz -UseBasicParsing -MaximumRedirection 10

    if (-not (Test-Path -LiteralPath $TempGz) -or ((Get-Item -LiteralPath $TempGz).Length -le 0)) {
        throw "Downloaded archive is missing or empty: $TempGz"
    }

    Write-Host "Decompressing $AssetName ..."
    $InStream = [System.IO.File]::OpenRead($TempGz)
    try {
        $GzStream = New-Object System.IO.Compression.GZipStream($InStream, [System.IO.Compression.CompressionMode]::Decompress)
        try {
            $OutStream = [System.IO.File]::Create($TempBin)
            try {
                $GzStream.CopyTo($OutStream)
            } finally {
                $OutStream.Dispose()
            }
        } finally {
            $GzStream.Dispose()
        }
    } finally {
        $InStream.Dispose()
    }

    $ActualSha256 = Get-Sha256Hex -Path $TempBin
    if ($ActualSha256 -ne $ExpectedSha256) {
        Write-Error "SHA-256 mismatch - refusing to install the binary.`n  expected: $ExpectedSha256`n  actual:   $ActualSha256"
        if (Test-Path -LiteralPath $TargetFile) { Remove-Item -LiteralPath $TargetFile -Force }
        exit 1
    }

    Copy-Item -LiteralPath $TempBin -Destination $TargetFile -Force

    if (-not (Test-VerifiedBinary -Path $TargetFile)) {
        Write-Error 'Installed file failed final SHA-256 verification.'
        if (Test-Path -LiteralPath $TargetFile) { Remove-Item -LiteralPath $TargetFile -Force }
        exit 1
    }

    Write-Host "OK: installed $TargetFile"
    Write-Host "    SHA-256 $ExpectedSha256 verified."
    Write-Host '    Remember: this binary is intentionally git-ignored and must never be committed.'
    exit 0
}
finally {
    if (Test-Path -LiteralPath $TempDir) {
        Remove-Item -LiteralPath $TempDir -Recurse -Force -ErrorAction SilentlyContinue
    }
}
