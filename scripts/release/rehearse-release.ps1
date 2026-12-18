[CmdletBinding()]
param(
    [string]$RepoRoot = '',
    [string]$OutRoot = '',
    [string]$AppDir = '',
    [switch]$KeepLogs
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$script:Failures = New-Object System.Collections.Generic.List[string]
$script:Passed = 0
$script:SummaryLines = New-Object System.Collections.Generic.List[string]

function Record([string]$Status, [string]$Name, [string]$Detail) {
    $line = "[$Status] $Name - $Detail"
    Write-Output $line
    $script:SummaryLines.Add($line) | Out-Null
    if ($Status -eq 'PASS') { $script:Passed++ }
    if ($Status -eq 'FAIL') { $script:Failures.Add($line) | Out-Null }
}

function Invoke-ChildPowerShell {
    param(
        [string]$ScriptPath,
        [string[]]$Arguments,
        [string]$LogPath
    )
    $logDir = Split-Path -Parent $LogPath
    if (-not [string]::IsNullOrWhiteSpace($logDir) -and -not (Test-Path -LiteralPath $logDir)) {
        New-Item -ItemType Directory -Path $logDir -Force | Out-Null
    }
    $oldPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $out = & powershell -NoProfile -ExecutionPolicy Bypass -File $ScriptPath @Arguments 2>&1
    $code = $LASTEXITCODE
    $ErrorActionPreference = $oldPref
    $text = ($out | ForEach-Object { $_.ToString() }) -join "`n"
    [System.IO.File]::WriteAllText($LogPath, ($text + "`n[exit=$code]`n"), (New-Object System.Text.UTF8Encoding($false)))
    return @{ Code = $code; Output = $text }
}

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
    $RepoRoot = Split-Path -Parent (Split-Path -Parent $scriptDir)
}
$RepoRoot = [System.IO.Path]::GetFullPath($RepoRoot)
if ([string]::IsNullOrWhiteSpace($OutRoot)) { $OutRoot = Join-Path $RepoRoot 'build/reports/verify/release-rehearsal' }
$OutRoot = [System.IO.Path]::GetFullPath($OutRoot)
if ([string]::IsNullOrWhiteSpace($AppDir)) { $AppDir = Join-Path $RepoRoot 'desktopApp/build/compose/binaries/main/app/yiqi' }
$AppDir = [System.IO.Path]::GetFullPath($AppDir)

# Never purge a caller-supplied directory. Preserve previous evidence on reruns.
if (Test-Path -LiteralPath $OutRoot) {
    $OutRoot = Join-Path $OutRoot ('run-' + [Guid]::NewGuid().ToString('N'))
}
Write-Output "Release rehearsal: $OutRoot"
$logDir = Join-Path $OutRoot 'logs'
New-Item -ItemType Directory -Path $logDir -Force | Out-Null

$propsPath = Join-Path $RepoRoot 'gradle.properties'
$version = ''
foreach ($line in [System.IO.File]::ReadAllLines($propsPath, [System.Text.Encoding]::UTF8)) {
    if ($line -match '^\s*yiqi\.version\s*=\s*(.+)$') { $version = $Matches[1].Trim() }
}
if ([string]::IsNullOrWhiteSpace($version)) { [Console]::Error.WriteLine('[FAIL] cannot read yiqi.version'); exit 1 }

$validateScript = Join-Path $PSScriptRoot 'validate-release.ps1'
$packScript = Join-Path $PSScriptRoot 'pack-windows.ps1'
$verifyScript = Join-Path $PSScriptRoot 'verify-release.ps1'

try {
    # 1. dry-run validation positive
    $notesDry = Join-Path $OutRoot 'release-notes-dryrun.md'
    $r = Invoke-ChildPowerShell -ScriptPath $validateScript -Arguments @('-Version', $version, '-Mode', 'dry-run', '-RepoRoot', $RepoRoot, '-ReleaseNotesPath', $notesDry) -LogPath (Join-Path $logDir '01-validate-dryrun.log')
    if ($r.Code -eq 0 -and (Test-Path -LiteralPath $notesDry)) { Record 'PASS' 'validate dry-run' "version=$version accepted without requiring tag" }
    else { Record 'FAIL' 'validate dry-run' "exit=$($r.Code): $($r.Output)" }

    if (-not (Test-Path -LiteralPath $AppDir -PathType Container)) {
        Record 'FAIL' 'pack-windows' "missing distributable dir $AppDir (run :desktopApp:createDistributable first)"
    } else {
        # 2. pack positive
        $outDir = Join-Path $OutRoot 'out'
        $r = Invoke-ChildPowerShell -ScriptPath $packScript -Arguments @('-Version', $version, '-RepoRoot', $RepoRoot, '-OutDir', $outDir, '-AppDir', $AppDir, '-ReleaseNotesPath', (Join-Path $OutRoot 'RELEASE_NOTES.md')) -LogPath (Join-Path $logDir '02-pack.log')
        if ($r.Code -eq 0) { Record 'PASS' 'pack-windows' "portable zip/SHA256SUMS verified in $outDir" }
        else { Record 'FAIL' 'pack-windows' "exit=$($r.Code): $($r.Output)" }

        # 3. verify positive
        if ($r.Code -eq 0) {
            $rv = Invoke-ChildPowerShell -ScriptPath $verifyScript -Arguments @('-ReleaseDir', $outDir, '-Version', $version, '-ExpectedAppDir', $AppDir) -LogPath (Join-Path $logDir '03-verify.log')
            if ($rv.Code -eq 0) { Record 'PASS' 'verify-release positive' 'all checksums and zip contents verified' }
            else { Record 'FAIL' 'verify-release positive' "exit=$($rv.Code): $($rv.Output)" }
        }
    }

    # 4. version mismatch rejected
    $r = Invoke-ChildPowerShell -ScriptPath $validateScript -Arguments @('-Version', '9.9.9', '-Mode', 'dry-run', '-RepoRoot', $RepoRoot) -LogPath (Join-Path $logDir '10-version-mismatch.log')
    if ($r.Code -ne 0 -and $r.Output -match 'version mismatch') { Record 'PASS' 'reject version mismatch' '9.9.9 != gradle.properties' }
    else { Record 'FAIL' 'reject version mismatch' "exit=$($r.Code): $($r.Output)" }

    # A custom rehearsal must not silently use a distributable from another build.
    if ($null -ne (Get-Variable -Name outDir -ErrorAction SilentlyContinue) -and (Test-Path -LiteralPath $outDir)) {
        $wrong = Join-Path $OutRoot 'wrong-build'
        New-Item -ItemType Directory -Path $wrong | Out-Null
        Set-Content -LiteralPath (Join-Path $wrong 'yiqi.exe') -Value 'different build'
        $r = Invoke-ChildPowerShell -ScriptPath $verifyScript -Arguments @('-ReleaseDir', $outDir, '-Version', $version, '-ExpectedAppDir', $wrong) -LogPath (Join-Path $logDir '10-wrong-build.log')
        if ($r.Code -ne 0 -and $r.Output -match 'build mismatch') { Record 'PASS' 'reject different build' 'wrong source directory rejected' }
        else { Record 'FAIL' 'reject different build' "exit=$($r.Code): $($r.Output)" }
    }

    # 5. illegal tag input rejected (no shell interpolation)
    $badTag = "v$version;echo hacked"
    $r = Invoke-ChildPowerShell -ScriptPath $validateScript -Arguments @('-Version', $version, '-Tag', $badTag, '-Mode', 'dry-run', '-RepoRoot', $RepoRoot) -LogPath (Join-Path $logDir '11-bad-tag.log')
    if ($r.Code -ne 0 -and $r.Output -match 'invalid tag format') { Record 'PASS' 'reject invalid tag input' "tag '$badTag' rejected" }
    else { Record 'FAIL' 'reject invalid tag input' "exit=$($r.Code): $($r.Output)" }

    # 6. tag/version mismatch rejected
    $r = Invoke-ChildPowerShell -ScriptPath $validateScript -Arguments @('-Version', $version, '-Tag', 'v9.9.9', '-Mode', 'dry-run', '-RepoRoot', $RepoRoot) -LogPath (Join-Path $logDir '12-tag-version-mismatch.log')
    if ($r.Code -ne 0 -and $r.Output -match 'does not match version') { Record 'PASS' 'reject tag/version mismatch' "v9.9.9 != v$version" }
    else { Record 'FAIL' 'reject tag/version mismatch' "exit=$($r.Code): $($r.Output)" }

    # 7. draft gating in a temporary git repository (does not touch real repo tags)
    $tmpRepo = Join-Path $OutRoot 'temp-git-repo'
    New-Item -ItemType Directory -Path $tmpRepo -Force | Out-Null
    Copy-Item -LiteralPath $propsPath -Destination (Join-Path $tmpRepo 'gradle.properties') -Force
    $git = Get-Command git -ErrorAction SilentlyContinue
    if ($null -eq $git) {
        Record 'SKIP' 'draft gating' 'git command not available'
    } else {
        $old = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        $null = & git -C $tmpRepo init -q 2>&1
        $null = & git -C $tmpRepo config user.email 'rehearsal@example.invalid' 2>&1
        $null = & git -C $tmpRepo config user.name 'Rehearsal' 2>&1
        $null = & git -C $tmpRepo add gradle.properties 2>&1
        $null = & git -C $tmpRepo commit -q -m 'fixture' 2>&1
        $ErrorActionPreference = $old
        $draftTag = "v$version"
        $r = Invoke-ChildPowerShell -ScriptPath $validateScript -Arguments @('-Version', $version, '-Tag', $draftTag, '-Mode', 'draft', '-RepoRoot', $tmpRepo) -LogPath (Join-Path $logDir '13-draft-missing-tag.log')
        if ($r.Code -ne 0 -and $r.Output -match 'does not exist') { Record 'PASS' 'draft requires existing tag' 'missing tag rejected' }
        else { Record 'FAIL' 'draft requires existing tag' "exit=$($r.Code): $($r.Output)" }

        $null = & git -C $tmpRepo tag $draftTag 2>&1
        $r = Invoke-ChildPowerShell -ScriptPath $validateScript -Arguments @('-Version', $version, '-Tag', $draftTag, '-Mode', 'draft', '-RepoRoot', $tmpRepo) -LogPath (Join-Path $logDir '14-draft-positive.log')
        if ($r.Code -eq 0) { Record 'PASS' 'draft positive fixture' 'tag matches HEAD commit' }
        else { Record 'FAIL' 'draft positive fixture' "exit=$($r.Code): $($r.Output)" }

        Set-Content -LiteralPath (Join-Path $tmpRepo 'extra.txt') -Value 'new commit' -Encoding UTF8
        $old = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        $null = & git -C $tmpRepo add extra.txt 2>&1
        $null = & git -C $tmpRepo commit -q -m 'second' 2>&1
        $ErrorActionPreference = $old
        $r = Invoke-ChildPowerShell -ScriptPath $validateScript -Arguments @('-Version', $version, '-Tag', $draftTag, '-Mode', 'draft', '-RepoRoot', $tmpRepo) -LogPath (Join-Path $logDir '15-draft-tag-commit-mismatch.log')
        if ($r.Code -ne 0 -and $r.Output -match 'points to') { Record 'PASS' 'draft rejects tag on old commit' 'tag/HEAD commit mismatch rejected' }
        else { Record 'FAIL' 'draft rejects tag on old commit' "exit=$($r.Code): $($r.Output)" }
    }

    # 8. pack version mismatch rejected
    $r = Invoke-ChildPowerShell -ScriptPath $packScript -Arguments @('-Version', '9.9.9', '-RepoRoot', $RepoRoot, '-OutDir', (Join-Path $OutRoot 'tmp-version-out'), '-AppDir', $AppDir) -LogPath (Join-Path $logDir '16-pack-version-mismatch.log')
    if ($r.Code -ne 0 -and $r.Output -match 'validation failed') { Record 'PASS' 'pack rejects version mismatch' '9.9.9 rejected' }
    else { Record 'FAIL' 'pack rejects version mismatch' "exit=$($r.Code): $($r.Output)" }

    # 9. pack missing required file rejected
    $partialApp = Join-Path $OutRoot 'partial-app'
    New-Item -ItemType Directory -Path (Join-Path $partialApp 'app') -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $partialApp 'runtime/bin') -Force | Out-Null
    Set-Content -LiteralPath (Join-Path $partialApp 'app/dummy.txt') -Value 'x' -Encoding UTF8
    $r = Invoke-ChildPowerShell -ScriptPath $packScript -Arguments @('-Version', $version, '-RepoRoot', $RepoRoot, '-OutDir', (Join-Path $OutRoot 'tmp-missing-out'), '-AppDir', $partialApp) -LogPath (Join-Path $logDir '17-pack-missing-file.log')
    if ($r.Code -ne 0 -and $r.Output -match 'missing required portable') { Record 'PASS' 'pack rejects missing app file' 'missing yiqi.exe/runtime java rejected' }
    else { Record 'FAIL' 'pack rejects missing app file' "exit=$($r.Code): $($r.Output)" }

    # Detect stale builds even if their directory structure looks complete.
    foreach ($rel in @('yiqi.exe', 'runtime/bin/java.exe', 'app/yiqi.cfg')) {
        Set-Content -LiteralPath (Join-Path $partialApp $rel) -Value 'java-options=-Djpackage.app-version=0.0.0' -Encoding ascii
    }
    $r = Invoke-ChildPowerShell -ScriptPath $packScript -Arguments @('-Version', $version, '-RepoRoot', $RepoRoot, '-OutDir', (Join-Path $OutRoot 'invalid-version'), '-AppDir', $partialApp) -LogPath (Join-Path $logDir '17-stale-config.log')
    if ($r.Code -ne 0 -and $r.Output -match 'portable app version mismatch') { Record 'PASS' 'reject stale app version' 'old app/yiqi.cfg rejected' }
    else { Record 'FAIL' 'reject stale app version' "exit=$($r.Code): $($r.Output)" }

    # 10. checksum mismatch rejected
    $realOut = Join-Path $OutRoot 'out'
    if (Test-Path -LiteralPath $realOut) {
        $tampered = Join-Path $OutRoot 'tampered'
        Copy-Item -LiteralPath $realOut -Destination $tampered -Recurse -Force
        $zipName = "yiqi-$version-portable-win-x64.zip"
        $zipPath = Join-Path $tampered $zipName
        $bytes = [System.IO.File]::ReadAllBytes($zipPath)
        $bytes[$bytes.Length - 1] = [byte]($bytes[$bytes.Length - 1] -bxor 0xFF)
        [System.IO.File]::WriteAllBytes($zipPath, $bytes)
        $r = Invoke-ChildPowerShell -ScriptPath $verifyScript -Arguments @('-ReleaseDir', $tampered, '-Version', $version) -LogPath (Join-Path $logDir '18-checksum-mismatch.log')
        if ($r.Code -ne 0 -and $r.Output -match 'checksum mismatch') { Record 'PASS' 'verify rejects checksum mismatch' 'tampered zip detected' }
        else { Record 'FAIL' 'verify rejects checksum mismatch' "exit=$($r.Code): $($r.Output)" }

        $missingArtifact = Join-Path $OutRoot 'missing-artifact'
        Copy-Item -LiteralPath $realOut -Destination $missingArtifact -Recurse -Force
        Remove-Item -LiteralPath (Join-Path $missingArtifact $zipName) -Force
        $r = Invoke-ChildPowerShell -ScriptPath $verifyScript -Arguments @('-ReleaseDir', $missingArtifact, '-Version', $version) -LogPath (Join-Path $logDir '19-missing-artifact.log')
        if ($r.Code -ne 0 -and $r.Output -match 'missing') { Record 'PASS' 'verify rejects missing artifact' 'listed zip removed detected' }
        else { Record 'FAIL' 'verify rejects missing artifact' "exit=$($r.Code): $($r.Output)" }
    } else {
        Record 'FAIL' 'verify rejects checksum mismatch' 'pack output missing'
    }
} catch {
    Record 'FAIL' 'rehearsal exception' $_.Exception.Message
}

$summaryPath = Join-Path $OutRoot 'rehearsal-summary.txt'
[System.IO.File]::WriteAllText($summaryPath, (($script:SummaryLines -join "`n") + "`nPassed=$($script:Passed) Failed=$($script:Failures.Count)`n"), (New-Object System.Text.UTF8Encoding($false)))
Write-Output "Rehearsal summary: Passed=$($script:Passed) Failed=$($script:Failures.Count) -> $summaryPath"
if ($script:Failures.Count -gt 0) {
    foreach ($f in $script:Failures) { [Console]::Error.WriteLine($f) }
    exit 1
}
exit 0
