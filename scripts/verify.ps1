[CmdletBinding()]
param(
    [string]$RepoRoot = '',
    [switch]$Offline,
    [switch]$SkipGradle,
    [switch]$SkipE2E,
    [switch]$SkipReleaseRehearsal,
    [switch]$NoBuildCache,
    [switch]$Rerun,
    [string]$GradleInitScript = '',
    [string]$ReleaseAppDir = '',
    [string]$SummaryPath = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
    $RepoRoot = Split-Path -Parent $scriptDir
}
$RepoRoot = [System.IO.Path]::GetFullPath($RepoRoot)
if ([string]::IsNullOrWhiteSpace($SummaryPath)) { $SummaryPath = Join-Path $RepoRoot 'build/reports/verify/verify-summary.txt' }

$script:Rows = New-Object System.Collections.Generic.List[object]
$script:AnyFailure = $false

function Add-Row([string]$Name, [string]$Status, [string]$Detail) {
    $script:Rows.Add([pscustomobject]@{ Name = $Name; Status = $Status; Detail = $Detail }) | Out-Null
    Write-Output ("[{0}] {1} - {2}" -f $Status, $Name, $Detail)
    if ($Status -eq 'FAIL') { $script:AnyFailure = $true }
}

function Invoke-Step {
    param(
        [string]$Name,
        [scriptblock]$Action,
        [switch]$Optional
    )
    try {
        $detail = & $Action
        if ($null -eq $detail) { $detail = 'ok' }
        Add-Row $Name 'PASS' ($detail.ToString())
    } catch {
        if ($Optional) {
            Add-Row $Name 'SKIP' $_.Exception.Message
        } else {
            Add-Row $Name 'FAIL' $_.Exception.Message
        }
    }
}

function Invoke-Native {
    param(
        [string]$FilePath,
        [string[]]$Arguments,
        [string]$WorkingDirectory = $RepoRoot
    )
    Push-Location -LiteralPath $WorkingDirectory
    try {
        & $FilePath @Arguments | Out-Host
        $code = $LASTEXITCODE
    } finally {
        Pop-Location
    }
    if ($code -ne 0) { throw "$FilePath exited with code $code" }
    return "exit=0"
}

$gradle = Join-Path $RepoRoot 'gradlew.bat'
# Avoid modifying a distribution that may be running in the user's session.
if (-not $SkipGradle -and -not $GradleInitScript -and -not $ReleaseAppDir) {
    $GradleInitScript = Join-Path $PSScriptRoot 'verify-desktop.gradle'
    $ReleaseAppDir = Join-Path $RepoRoot 'build/verification/desktop/compose/binaries/main/app/yiqi'
}
if (-not $SkipGradle -and ([bool]$GradleInitScript -xor [bool]$ReleaseAppDir)) {
    throw 'Supply both -GradleInitScript and -ReleaseAppDir when using a custom build directory.'
}
$gradleArgs = @()
if (-not [string]::IsNullOrWhiteSpace($GradleInitScript)) { $gradleArgs += @('-I', $GradleInitScript) }
$gradleArgs += ':shared:jvmTest'
if ($Rerun) { $gradleArgs += '--rerun' }
$gradleArgs += ':desktopApp:test'
if ($Rerun) { $gradleArgs += '--rerun' }
$gradleArgs += ':server:test'
if ($Rerun) { $gradleArgs += '--rerun' }
$gradleArgs += @(':androidApp:assembleDebug', ':desktopApp:createDistributable', ':server:installDist', '--no-parallel')
if ($NoBuildCache) { $gradleArgs += '--no-build-cache' }
if ($Offline) { $gradleArgs += '--offline' }

# 1. Documentation check (including self-test)
Invoke-Step -Name 'doc-check self-test' -Action {
    return Invoke-Native -FilePath 'powershell' -Arguments @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $RepoRoot 'scripts/doc-check.ps1'), '-SelfTest')
}
Invoke-Step -Name 'doc-check repository' -Action {
    return Invoke-Native -FilePath 'powershell' -Arguments @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $RepoRoot 'scripts/doc-check.ps1'))
}

# 2. YAML / workflow / template check (actionlint used automatically if installed)
Invoke-Step -Name 'yaml-check self-test' -Action {
    return Invoke-Native -FilePath 'powershell' -Arguments @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $RepoRoot 'scripts/yaml-check.ps1'), '-SelfTest')
}
Invoke-Step -Name 'yaml-check repository' -Action {
    return Invoke-Native -FilePath 'powershell' -Arguments @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $RepoRoot 'scripts/yaml-check.ps1'))
}

# 3. Gradle tests and builds
if ($SkipGradle) {
    Add-Row 'gradle tests/build' 'SKIP' 'SkipGradle requested'
} else {
    if (-not (Test-Path -LiteralPath $gradle -PathType Leaf)) {
        Add-Row 'gradle tests/build' 'FAIL' "missing gradlew.bat at $gradle"
    } else {
        Invoke-Step -Name 'gradle tests/build' -Action {
            return Invoke-Native -FilePath $gradle -Arguments $gradleArgs
        }
    }
}

# 4. Server HTTP E2E (reuses e2e/run-e2e.ps1)
$buildFailed = @($script:Rows | Where-Object { $_.Name -eq 'gradle tests/build' -and $_.Status -eq 'FAIL' }).Count -gt 0
if ($buildFailed) {
    Add-Row 'e2e server tier all' 'SKIP' 'Gradle failed; refusing stale binaries'
} elseif ($SkipE2E) {
    Add-Row 'e2e server tier all' 'SKIP' 'SkipE2E requested'
} elseif ($SkipGradle -and -not (Test-Path -LiteralPath (Join-Path $RepoRoot 'server/build/install/yiqi-sync/bin/yiqi-sync.bat'))) {
    Add-Row 'e2e server tier all' 'FAIL' 'server distribution missing (run :server:installDist or omit -SkipGradle)'
} else {
    Invoke-Step -Name 'e2e server tier all' -Action {
        return Invoke-Native -FilePath 'powershell' -Arguments @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $RepoRoot 'e2e/run-e2e.ps1'), '-Mode', 'server', '-Tier', 'all', '-SkipGradle')
    }
}

# 5. Release rehearsal (pack + checksum + negative cases)
if ($buildFailed) {
    Add-Row 'release rehearsal' 'SKIP' 'Gradle failed; refusing stale binaries'
} elseif ($SkipReleaseRehearsal) {
    Add-Row 'release rehearsal' 'SKIP' 'SkipReleaseRehearsal requested'
} else {
    Add-Row 'Signed APK packaging' 'SKIP' 'Portable-only rehearsal; no previously built APK is attached'
    $wixFound = $false
    if (-not [string]::IsNullOrWhiteSpace($env:WIX_PATH) -and (Test-Path -LiteralPath (Join-Path $env:WIX_PATH 'candle.exe'))) { $wixFound = $true }
    if ($null -ne (Get-Command candle.exe -ErrorAction SilentlyContinue)) { $wixFound = $true }
    foreach ($cand in @('C:\Program Files (x86)\WiX Toolset v3.11\bin\candle.exe', 'C:\Program Files (x86)\WiX Toolset v3.14\bin\candle.exe')) {
        if (Test-Path -LiteralPath $cand) { $wixFound = $true }
    }
    if ($wixFound) {
        Add-Row 'WiX MSI packaging' 'SKIP' 'Portable-only rehearsal; use the release workflow to build an MSI'
    } else {
        Add-Row 'WiX MSI packaging' 'SKIP' 'WiX Toolset 3.11+ not found; MSI is not built or attached (release notes record the skip)'
    }
    $appDir = if (-not [string]::IsNullOrWhiteSpace($ReleaseAppDir)) { $ReleaseAppDir } else { Join-Path $RepoRoot 'desktopApp/build/compose/binaries/main/app/yiqi' }
    if (-not (Test-Path -LiteralPath $appDir -PathType Container)) {
        Add-Row 'release rehearsal' 'FAIL' "distributable missing at $appDir (run :desktopApp:createDistributable)"
    } else {
        $rehearseArgs = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $RepoRoot 'scripts/release/rehearse-release.ps1'), '-RepoRoot', $RepoRoot, '-AppDir', $appDir)
        Invoke-Step -Name 'release rehearsal' -Action {
            return Invoke-Native -FilePath 'powershell' -Arguments $rehearseArgs
        }
    }
}

# 6. git diff --check
Invoke-Step -Name 'git diff --check' -Action {
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $out = & git -C $RepoRoot diff --check 2>&1
    $code = $LASTEXITCODE
    $ErrorActionPreference = $old
    if ($code -ne 0) { throw "git diff --check reported whitespace errors: $($out -join '; ')" }
    return 'clean'
}

# 7. Explicitly unverified items (recorded, never counted as pass)
Add-Row 'remote GitHub Actions' 'UNVERIFIED' 'No remote workflow run was triggered by this local script'
Add-Row 'Android instrumentation / MSI installer' 'UNVERIFIED' 'Requires a device/AVD for instrumentation and WiX Toolset for MSI; see release rehearsal log for actual SKIP/PASS status'

$summaryDir = Split-Path -Parent $SummaryPath
if (-not [string]::IsNullOrWhiteSpace($summaryDir) -and -not (Test-Path -LiteralPath $summaryDir)) {
    New-Item -ItemType Directory -Path $summaryDir -Force | Out-Null
}
$passCount = @($script:Rows | Where-Object { $_.Status -eq 'PASS' }).Count
$failCount = @($script:Rows | Where-Object { $_.Status -eq 'FAIL' }).Count
$skipCount = @($script:Rows | Where-Object { $_.Status -eq 'SKIP' }).Count
$unverifiedCount = @($script:Rows | Where-Object { $_.Status -eq 'UNVERIFIED' }).Count
$lines = New-Object System.Collections.Generic.List[string]
$lines.Add("yiqi verify summary $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')") | Out-Null
$lines.Add("RepoRoot=$RepoRoot Offline=$Offline SkipGradle=$SkipGradle SkipE2E=$SkipE2E SkipReleaseRehearsal=$SkipReleaseRehearsal") | Out-Null
$lines.Add("PASS=$passCount FAIL=$failCount SKIP=$skipCount UNVERIFIED=$unverifiedCount") | Out-Null
foreach ($r in $script:Rows) {
    $lines.Add(("[{0}] {1} - {2}" -f $r.Status, $r.Name, $r.Detail)) | Out-Null
}
[System.IO.File]::WriteAllText($SummaryPath, (($lines -join "`n") + "`n"), (New-Object System.Text.UTF8Encoding($false)))
Write-Output "Verify summary: PASS=$passCount FAIL=$failCount SKIP=$skipCount UNVERIFIED=$unverifiedCount -> $SummaryPath"
if ($script:AnyFailure) { exit 1 }
exit 0
