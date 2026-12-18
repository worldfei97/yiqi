[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$ReleaseDir,
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$ExpectedAppDir = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Fail($msg) {
    [Console]::Error.WriteLine("[FAIL] $msg")
    exit 1
}

function Get-Sha256([string]$Path) {
    return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

try {
    $ReleaseDir = [System.IO.Path]::GetFullPath($ReleaseDir)
    if (-not (Test-Path -LiteralPath $ReleaseDir -PathType Container)) { Fail "release directory missing: $ReleaseDir" }
    $sumsPath = Join-Path $ReleaseDir 'SHA256SUMS.txt'
    if (-not (Test-Path -LiteralPath $sumsPath -PathType Leaf)) { Fail "missing SHA256SUMS.txt in $ReleaseDir" }
    $lines = [System.IO.File]::ReadAllLines($sumsPath, [System.Text.Encoding]::UTF8) | Where-Object { $_.Trim() -ne '' }
    if (@($lines).Count -eq 0) { Fail 'SHA256SUMS.txt is empty' }
    $listed = New-Object System.Collections.Generic.HashSet[string]
    $count = 0
    foreach ($line in $lines) {
        if ($line -notmatch '^([0-9a-f]{64})  ([^/\\]+)$') {
            Fail "invalid SHA256SUMS line: $line"
        }
        $expected = $Matches[1]
        $name = $Matches[2]
        if (-not $listed.Add($name)) { Fail "duplicate entry in SHA256SUMS.txt: $name" }
        if ($name -cnotin @("yiqi-$Version-portable-win-x64.zip", "yiqi-$Version.msi", "yiqi-$Version.apk")) {
            Fail "unexpected release asset: $name"
        }
        $file = Join-Path $ReleaseDir $name
        if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { Fail "artifact listed in SHA256SUMS.txt is missing: $name" }
        $actual = Get-Sha256 $file
        if ($actual -ne $expected) { Fail "checksum mismatch for $name (expected $expected, got $actual)" }
        $count++
    }
    # Every artifact-like file (excluding checksum and notes) must be listed.
    foreach ($f in Get-ChildItem -LiteralPath $ReleaseDir -File -Force) {
        if ($f.Name -eq 'SHA256SUMS.txt' -or $f.Name -eq 'RELEASE_NOTES.md') { continue }
        if (-not $listed.Contains($f.Name)) { Fail "unlisted file in release directory: $($f.Name)" }
    }
    if (-not [string]::IsNullOrWhiteSpace($Version)) {
        $zipName = "yiqi-$Version-portable-win-x64.zip"
        if (-not $listed.Contains($zipName)) { Fail "required portable zip missing from release: $zipName" }
        $zipPath = Join-Path $ReleaseDir $zipName
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $tmp = Join-Path ([System.IO.Path]::GetTempPath()) ("yiqi-verify-" + [Guid]::NewGuid().ToString('N'))
        New-Item -ItemType Directory -Path $tmp -Force | Out-Null
        try {
            [System.IO.Compression.ZipFile]::ExtractToDirectory($zipPath, $tmp)
            foreach ($must in @('yiqi.exe', 'app', 'runtime/bin/java.exe')) {
                if (-not (Test-Path -LiteralPath (Join-Path $tmp $must))) { Fail "portable zip missing required entry: $must" }
            }
            if (-not (Test-Path -LiteralPath (Join-Path $tmp 'app') -PathType Container)) { Fail 'portable app directory missing' }
            if (@(Get-ChildItem -LiteralPath (Join-Path $tmp 'app') -Force).Count -eq 0) { Fail 'portable app directory is empty' }
            if ($ExpectedAppDir) {
                $source = (Resolve-Path -LiteralPath $ExpectedAppDir -ErrorAction Stop).Path.TrimEnd('\','/')
                $originals = @(Get-ChildItem -LiteralPath $source -Recurse -File -Force)
                foreach ($src in $originals) {
                    $relative = $src.FullName.Substring($source.Length + 1)
                    $copy = Join-Path $tmp $relative
                    if (-not (Test-Path -LiteralPath $copy -PathType Leaf) -or (Get-Sha256 $copy) -ne (Get-Sha256 $src.FullName)) {
                        Fail "build mismatch: $relative"
                    }
                }
                $extra = @(Get-ChildItem -LiteralPath $tmp -Recurse -File -Force | Where-Object {
                    $relative = $_.FullName.Substring($tmp.Length + 1)
                    $relative -notin @('LICENSE','VERSION.txt') -and -not (Test-Path -LiteralPath (Join-Path $source $relative) -PathType Leaf)
                })
                if ($extra.Count) { Fail "build mismatch: unexpected file $($extra[0].Name)" }
                Write-Output "[PASS] matched $($originals.Count) files against $source"
            }
        } finally {
            if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue }
        }
        if ($listed.Contains("yiqi-$Version.apk")) {
            $apk = Join-Path $ReleaseDir "yiqi-$Version.apk"
            if ((Get-Item -LiteralPath $apk).Length -lt 1048576) { Fail 'included APK is unexpectedly small' }
        }
        if ($listed.Contains("yiqi-$Version.msi")) {
            $msi = Join-Path $ReleaseDir "yiqi-$Version.msi"
            if ((Get-Item -LiteralPath $msi).Length -lt 1048576) { Fail 'included MSI is unexpectedly small' }
        }
    }
    Write-Output "[PASS] release verification OK: $count artifact(s), SHA256SUMS verified, portable contents verified"
    exit 0
} catch {
    [Console]::Error.WriteLine("[FAIL] verify error: $($_.Exception.Message)")
    exit 1
}
