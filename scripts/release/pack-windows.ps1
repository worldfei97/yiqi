[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$RepoRoot = '',
    [string]$OutDir = '',
    [string]$AppDir = '',
    [string]$MsiPath = '',
    [string]$SignedApkPath = '',
    [string]$ReleaseNotesPath = ''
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

function Find-ApkSigner([string]$root) {
    if (-not [string]::IsNullOrWhiteSpace($env:APKSIGNER) -and (Test-Path -LiteralPath $env:APKSIGNER)) { return $env:APKSIGNER }
    $sdks = @()
    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_HOME)) { $sdks += $env:ANDROID_HOME }
    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_SDK_ROOT)) { $sdks += $env:ANDROID_SDK_ROOT }
    $lp = Join-Path $root 'local.properties'
    if (Test-Path -LiteralPath $lp) {
        foreach ($line in [System.IO.File]::ReadAllLines($lp, [System.Text.Encoding]::UTF8)) {
            if ($line -match '^\s*sdk\.dir\s*=\s*(.+)$') {
                $raw = $Matches[1].Trim().Replace('\\', '\').Replace('\:', ':')
                $sdks += $raw
            }
        }
    }
    foreach ($sdk in $sdks) {
        if ([string]::IsNullOrWhiteSpace($sdk)) { continue }
        $bt = Join-Path $sdk 'build-tools'
        if (-not (Test-Path -LiteralPath $bt)) { continue }
        $dirs = @(Get-ChildItem -LiteralPath $bt -Directory | Sort-Object Name -Descending)
        foreach ($d in $dirs) {
            foreach ($name in @('apksigner.bat', 'apksigner')) {
                $cand = Join-Path $d.FullName $name
                if (Test-Path -LiteralPath $cand) { return $cand }
            }
        }
    }
    $cmd = Get-Command apksigner -ErrorAction SilentlyContinue
    if ($null -ne $cmd) { return $cmd.Source }
    return $null
}

function Get-RelativeHashes([string]$RootDir) {
    $map = @{}
    $rootFull = [System.IO.Path]::GetFullPath($RootDir).TrimEnd('\', '/')
    foreach ($f in Get-ChildItem -LiteralPath $rootFull -Recurse -File -Force) {
        $rel = $f.FullName.Substring($rootFull.Length).TrimStart('\', '/').Replace('\', '/')
        $map[$rel] = Get-Sha256 $f.FullName
    }
    return $map
}

try {
    if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
        $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
        $RepoRoot = Split-Path -Parent (Split-Path -Parent $scriptDir)
    }
    $RepoRoot = [System.IO.Path]::GetFullPath($RepoRoot)

    # Validate version against gradle.properties and format (reuse validation script in dry-run mode).
    $validate = Join-Path $PSScriptRoot 'validate-release.ps1'
    $oldPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $vOut = & powershell -NoProfile -ExecutionPolicy Bypass -File $validate -Version $Version -Mode 'dry-run' -RepoRoot $RepoRoot -Quiet 2>&1
    $vCode = $LASTEXITCODE
    $ErrorActionPreference = $oldPref
    if ($vCode -ne 0) { Fail "version validation failed: $($vOut -join '; ')" }

    if ([string]::IsNullOrWhiteSpace($OutDir)) { $OutDir = Join-Path $RepoRoot "build/release/yiqi-$Version" }
    $OutDir = [System.IO.Path]::GetFullPath($OutDir)
    if ([string]::IsNullOrWhiteSpace($AppDir)) { $AppDir = Join-Path $RepoRoot 'desktopApp/build/compose/binaries/main/app/yiqi' }
    $AppDir = [System.IO.Path]::GetFullPath($AppDir)

    if (-not (Test-Path -LiteralPath $AppDir -PathType Container)) {
        Fail "missing distributable directory: $AppDir (run :desktopApp:createDistributable first)"
    }
    $required = @(
        (Join-Path $AppDir 'yiqi.exe'),
        (Join-Path $AppDir 'app'),
        (Join-Path $AppDir 'runtime')
    )
    foreach ($r in $required) {
        if (-not (Test-Path -LiteralPath $r)) { Fail "missing required portable item: $r" }
    }
    $runtimeJava = Join-Path $AppDir 'runtime/bin/java.exe'
    if (-not (Test-Path -LiteralPath $runtimeJava -PathType Leaf)) { Fail "missing required portable file: $runtimeJava" }
    if (-not (Test-Path -LiteralPath (Join-Path $AppDir 'app') -PathType Container)) { Fail 'app directory missing' }
    if (@(Get-ChildItem -LiteralPath (Join-Path $AppDir 'app') -Force).Count -eq 0) { Fail 'app directory is empty' }

    $config = Join-Path $AppDir 'app/yiqi.cfg'
    if (-not (Test-Path -LiteralPath $config -PathType Leaf) -or
        (Get-Content -LiteralPath $config) -cnotcontains "java-options=-Djpackage.app-version=$Version") {
        Fail 'portable app version mismatch: check app/yiqi.cfg and rebuild the distribution'
    }

    if (Test-Path -LiteralPath $OutDir) {
        $existing = @(Get-ChildItem -LiteralPath $OutDir -Force)
        if ($existing.Count -gt 0) {
            Fail "output directory is not empty: $OutDir (choose a fresh directory)"
        }
    }
    New-Item -ItemType Directory -Path $OutDir -Force | Out-Null

    $tmpRoot = Join-Path ([System.IO.Path]::GetTempPath()) ("yiqi-pack-" + [Guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $tmpRoot -Force | Out-Null
    try {
        $stage = Join-Path $tmpRoot 'portable'
        New-Item -ItemType Directory -Path $stage -Force | Out-Null
        Copy-Item -Path (Join-Path $AppDir '*') -Destination $stage -Recurse -Force
        $license = Join-Path $RepoRoot 'LICENSE'
        if (Test-Path -LiteralPath $license) { Copy-Item -LiteralPath $license -Destination (Join-Path $stage 'LICENSE') -Force }
        $versionText = "yiqi $Version`r`nWindows x64 portable preview build.`r`nSource commit: $(try { (& git -C $RepoRoot rev-parse --short HEAD 2>$null | Select-Object -First 1) } catch { 'unknown' })`r`n"
        [System.IO.File]::WriteAllText((Join-Path $stage 'VERSION.txt'), $versionText, (New-Object System.Text.UTF8Encoding($false)))

        $zipName = "yiqi-$Version-portable-win-x64.zip"
        $zipPath = Join-Path $OutDir $zipName
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        [System.IO.Compression.ZipFile]::CreateFromDirectory($stage, $zipPath, [System.IO.Compression.CompressionLevel]::Optimal, $false)
        if (-not (Test-Path -LiteralPath $zipPath)) { Fail "failed to create portable zip: $zipPath" }
        $zipSize = (Get-Item -LiteralPath $zipPath).Length
        if ($zipSize -lt 1048576) { Fail "portable zip unexpectedly small ($zipSize bytes): $zipPath" }

        # Verify extraction: file set and hashes must match staging directory.
        $extractDir = Join-Path $tmpRoot 'extract'
        Expand-Archive -LiteralPath $zipPath -DestinationPath $extractDir -Force
        foreach ($must in @('yiqi.exe', 'app', 'runtime/bin/java.exe')) {
            if (-not (Test-Path -LiteralPath (Join-Path $extractDir $must))) { Fail "portable zip missing required entry: $must" }
        }
        $stageHashes = Get-RelativeHashes $stage
        $extractHashes = Get-RelativeHashes $extractDir
        if ($stageHashes.Count -ne $extractHashes.Count) {
            Fail "portable zip entry count mismatch: staged=$($stageHashes.Count) extracted=$($extractHashes.Count)"
        }
        foreach ($k in $stageHashes.Keys) {
            if (-not $extractHashes.ContainsKey($k)) { Fail "portable zip missing staged entry: $k" }
            if ($stageHashes[$k] -ne $extractHashes[$k]) { Fail "portable zip hash mismatch for $k" }
        }
        Write-Output "[PASS] portable zip created and extraction verified: $zipName ($zipSize bytes, $($stageHashes.Count) files)"

        $artifactNames = New-Object System.Collections.Generic.List[string]
        $artifactNames.Add($zipName)
        $statusLines = New-Object System.Collections.Generic.List[string]
        $statusLines.Add("- ``$zipName``：Windows x64 便携包（$([math]::Round($zipSize / 1MB, 2)) MB），解压内容与哈希已复核。")

        # Optional MSI: explicit -MsiPath must exist; never auto-attach previous builds.
        $shortVersion = $Version -replace '\.0$', ''
        $msiCandidate = $MsiPath
        if (-not [string]::IsNullOrWhiteSpace($msiCandidate)) {
            if (-not (Test-Path -LiteralPath $msiCandidate -PathType Leaf)) { Fail "missing MSI file: $msiCandidate" }
            if ((Get-Item -LiteralPath $msiCandidate).Length -lt 1048576) { Fail "MSI unexpectedly small: $msiCandidate" }
            $msiName = "yiqi-$Version.msi"
            Copy-Item -LiteralPath $msiCandidate -Destination (Join-Path $OutDir $msiName) -Force
            $artifactNames.Add($msiName)
            Write-Output "[PASS] MSI copied with unified release name: $msiName (source: $msiCandidate)"
            $statusLines.Add("- ``$msiName``：品牌化中文 MSI（源命名 ``yiqi-$shortVersion.msi`` 已复制为统一发布命名）。")
        } else {
            Write-Output '[SKIP] MSI not built (WiX Toolset unavailable or packageYiqiMsi not run); not included'
            $statusLines.Add('- MSI：未提供（构建环境缺少 WiX Toolset 3.11+ 或未执行 `packageYiqiMsi`），本次未包含。')
        }

        # Optional signed Android APK: only include when explicitly provided AND apksigner verification passes.
        $apkCandidate = $SignedApkPath
        if (-not [string]::IsNullOrWhiteSpace($apkCandidate)) {
            if (-not (Test-Path -LiteralPath $apkCandidate -PathType Leaf)) { Fail "missing signed APK file: $apkCandidate" }
            if ((Get-Item -LiteralPath $apkCandidate).Length -lt 1048576) { Fail "APK unexpectedly small: $apkCandidate" }
            $apkSigner = Find-ApkSigner $RepoRoot
            if ($null -eq $apkSigner) { Fail 'apksigner not found; cannot verify signed APK; refusing to attach it' }
            $old = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            $sigOut = & $apkSigner verify --verbose $apkCandidate 2>&1
            $sigCode = $LASTEXITCODE
            $ErrorActionPreference = $old
            if ($sigCode -ne 0) { Fail "apksigner verify failed for $apkCandidate (exit=$sigCode): $($sigOut -join '; ')" }
            $aapt = Join-Path (Split-Path -Parent $apkSigner) 'aapt.exe'
            if (-not (Test-Path -LiteralPath $aapt)) { Fail 'aapt.exe missing; cannot validate Android package' }
            $badging = & $aapt dump badging $apkCandidate
            $code = $LASTEXITCODE
            $vc = (Get-Content -LiteralPath (Join-Path $RepoRoot 'gradle.properties') | Where-Object { $_ -match '^yiqi\.versionCode=' }) -replace '^yiqi\.versionCode=', ''
            $expected = "package: name='io.github.wufei.yiqi' versionCode='$vc' versionName='$Version'"
            if ($code -ne 0 -or ($badging -match '^application-debuggable') -or -not ($badging -match ('^' + [regex]::Escape($expected)))) {
                Fail 'APK is debuggable or does not match release identity/version'
            }
            $apkName = "yiqi-$Version.apk"
            Copy-Item -LiteralPath $apkCandidate -Destination (Join-Path $OutDir $apkName) -Force
            $artifactNames.Add($apkName)
            Write-Output "[PASS] signed APK verified with apksigner and included as $apkName"
            $statusLines.Add("- ``$apkName``：Android 正式 APK（已通过 ``apksigner verify`` 签名校验）。")
        } else {
            Write-Output '[SKIP] signed Android APK not available (no signing environment or not built); Debug APK is never attached'
            $statusLines.Add('- Android APK：未具备签名环境或未构建正式包，**已跳过**；不会以 Debug 包替代。')
        }

        # SHA256SUMS.txt
        $sumLines = New-Object System.Collections.Generic.List[string]
        foreach ($name in ($artifactNames | Sort-Object -Unique)) {
            $hash = Get-Sha256 (Join-Path $OutDir $name)
            $sumLines.Add("$hash  $name")
        }
        $sumsPath = Join-Path $OutDir 'SHA256SUMS.txt'
        [System.IO.File]::WriteAllText($sumsPath, (($sumLines -join "`n") + "`n"), (New-Object System.Text.UTF8Encoding($false)))
        Write-Output "[PASS] SHA256SUMS.txt written with $($sumLines.Count) entries"

        # Release notes
        $notesPath = Join-Path $OutDir 'RELEASE_NOTES.md'
        if (-not [string]::IsNullOrWhiteSpace($ReleaseNotesPath)) { $notesPath = $ReleaseNotesPath }
        $notesParent = Split-Path -Parent $notesPath
        if (-not [string]::IsNullOrWhiteSpace($notesParent) -and -not (Test-Path -LiteralPath $notesParent)) {
            New-Item -ItemType Directory -Path $notesParent -Force | Out-Null
        }
        $notes = @"
# 意栖 $Version 发布说明

> 生成时间（UTC）：$((Get-Date).ToUniversalTime().ToString('yyyy-MM-dd HH:mm')) · 版本：$Version · 数据库 Schema v9 · 离线备份 schema 19 · 同步协议 v2

## 重要提示

- **Windows v1.1.0 含项目清理和任务解绑逻辑；请勿用它打开已有项目数据。** 升级或恢复前先保留独立 ZIP 备份。
- 维护者创建草稿并核对全部测试与产物后再手动发布。

## 附件与状态

$($statusLines -join "`n")

校验文件：``SHA256SUMS.txt``（在下载附件所在目录执行 ``sha256sum -c SHA256SUMS.txt`` 或 PowerShell 逐项比对）。

## 已知限制

- 详见仓库 ``CHANGELOG.md`` 与验收报告；请勿上传数据库、备份 ZIP、令牌或 keystore。
"@
        [System.IO.File]::WriteAllText($notesPath, $notes, (New-Object System.Text.UTF8Encoding($false)))
        Write-Output "[PASS] release notes written: $notesPath"

        # Final verification of output hashes + extraction
        $verify = Join-Path $PSScriptRoot 'verify-release.ps1'
        $vOut = & powershell -NoProfile -ExecutionPolicy Bypass -File $verify -ReleaseDir $OutDir -Version $Version 2>&1
        if ($LASTEXITCODE -ne 0) { Fail "post-pack verification failed: $($vOut -join '; ')" }
        Write-Output ($vOut | ForEach-Object { $_.ToString() })
        Write-Output "PACK OK version=$Version out=$OutDir"
        exit 0
    } finally {
        if (Test-Path -LiteralPath $tmpRoot) { Remove-Item -LiteralPath $tmpRoot -Recurse -Force -ErrorAction SilentlyContinue }
    }
} catch {
    [Console]::Error.WriteLine("[FAIL] pack error: $($_.Exception.Message)")
    exit 1
}
