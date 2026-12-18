[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$Tag = '',
    [ValidateSet('dry-run', 'draft')][string]$Mode = 'dry-run',
    [string]$RepoRoot = '',
    [string]$ReleaseNotesPath = '',
    [switch]$RequireRemoteTag,
    [switch]$Quiet
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Fail($msg) {
    [Console]::Error.WriteLine("[FAIL] $msg")
    exit 1
}

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
    $RepoRoot = Split-Path -Parent (Split-Path -Parent $scriptDir)
}
$RepoRoot = [System.IO.Path]::GetFullPath($RepoRoot)

function Read-GradleProps([string]$root) {
    $path = Join-Path $root 'gradle.properties'
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { Fail "missing gradle.properties at $path" }
    $map = @{}
    foreach ($line in [System.IO.File]::ReadAllLines($path, [System.Text.Encoding]::UTF8)) {
        $t = $line.Trim()
        if ($t -eq '' -or $t.StartsWith('#')) { continue }
        $i = $t.IndexOf('=')
        if ($i -gt 0) { $map[$t.Substring(0, $i).Trim()] = $t.Substring($i + 1).Trim() }
    }
    return $map
}

try {
    if ($Version -notmatch '^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)\z') {
        Fail "invalid version format '$Version' (expected MAJOR.MINOR.PATCH without v prefix)"
    }
    $props = Read-GradleProps $RepoRoot
    if (-not $props.ContainsKey('yiqi.version')) { Fail 'gradle.properties missing yiqi.version' }
    $propVersion = $props['yiqi.version']
    if ($Version -ne $propVersion) {
        Fail "version mismatch: requested '$Version' but gradle.properties yiqi.version is '$propVersion'"
    }
    if (-not $props.ContainsKey('yiqi.packageVersion')) { Fail 'gradle.properties missing yiqi.packageVersion' } else {
        $pv = $props['yiqi.packageVersion']
        if ($pv -cne $Version) {
            Fail "yiqi.packageVersion '$pv' does not match requested version '$Version'"
        }
    }
    if (-not $props.ContainsKey('yiqi.versionCode')) { Fail 'gradle.properties missing yiqi.versionCode' } else {
        $vc = 0
        if (-not [int]::TryParse($props['yiqi.versionCode'], [ref]$vc) -or $vc -lt 1) {
            Fail "invalid yiqi.versionCode '$($props['yiqi.versionCode'])'"
        }
    }

    if (-not [string]::IsNullOrWhiteSpace($Tag)) {
        if ($Tag -cnotmatch '^v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)\z') {
            Fail "invalid tag format '$Tag' (expected vMAJOR.MINOR.PATCH)"
        }
        if ($Tag -ne "v$Version") {
            Fail "tag '$Tag' does not match version '$Version' (expected 'v$Version')"
        }
    }

    if ($Mode -eq 'draft') {
        if ([string]::IsNullOrWhiteSpace($Tag)) {
            Fail 'draft mode requires an explicit existing tag matching v<version>'
        }
        if (-not (Test-Path -LiteralPath (Join-Path $RepoRoot '.git'))) {
            Fail "draft mode requires a git repository at $RepoRoot"
        }
        $git = Get-Command git -ErrorAction SilentlyContinue
        if ($null -eq $git) { Fail 'git command not found' }
        $old = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        $tagRaw = & git -C $RepoRoot rev-parse --verify --quiet "refs/tags/$Tag^{commit}" 2>$null
        $tagCode = $LASTEXITCODE
        $tagCommit = if ($null -ne $tagRaw) { @($tagRaw)[0] } else { $null }
        $headRaw = & git -C $RepoRoot rev-parse HEAD 2>$null
        $headCode = $LASTEXITCODE
        $headCommit = if ($null -ne $headRaw) { @($headRaw)[0] } else { $null }
        $ErrorActionPreference = $old
        if ($tagCode -ne 0 -or [string]::IsNullOrWhiteSpace($tagCommit)) {
            Fail "tag '$Tag' does not exist in $RepoRoot"
        }
        if ($headCode -ne 0 -or [string]::IsNullOrWhiteSpace($headCommit)) {
            Fail 'cannot determine current HEAD commit'
        }
        if ($tagCommit.Trim() -ne $headCommit.Trim()) {
            Fail "tag '$Tag' points to $($tagCommit.Trim()) but current HEAD is $($headCommit.Trim())"
        }
        if ($RequireRemoteTag) {
            $old = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            $remoteRaw = & git -C $RepoRoot ls-remote --exit-code origin "refs/tags/$Tag" 2>$null
            $remoteCode = $LASTEXITCODE
            $remote = if ($null -ne $remoteRaw) { @($remoteRaw)[0] } else { $null }
            $ErrorActionPreference = $old
            if ($remoteCode -ne 0 -or [string]::IsNullOrWhiteSpace($remote)) {
                Fail "remote tag '$Tag' not found on origin"
            }
            $remoteSha = ($remote.ToString().Trim() -split '\s+')[0]
            if ($remoteSha -ne $headCommit.Trim()) {
                # annotated tags may return tag object; compare peeled commit if needed
                $old = $ErrorActionPreference
                $ErrorActionPreference = 'Continue'
                $peeledRaw = & git -C $RepoRoot ls-remote origin "refs/tags/$Tag^{}" 2>$null
                $peeled = if ($null -ne $peeledRaw) { @($peeledRaw)[0] } else { $null }
                $ErrorActionPreference = $old
                if (-not [string]::IsNullOrWhiteSpace($peeled)) {
                    $remoteSha = ($peeled.ToString().Trim() -split '\s+')[0]
                }
            }
            if ($remoteSha -ne $headCommit.Trim()) {
                Fail "remote tag '$Tag' points to $remoteSha but current HEAD is $($headCommit.Trim())"
            }
        }
    } elseif (-not [string]::IsNullOrWhiteSpace($Tag)) {
        # dry-run: format and version match already validated; tag existence is not required.
    }

    if (-not [string]::IsNullOrWhiteSpace($ReleaseNotesPath)) {
        $notesDir = Split-Path -Parent $ReleaseNotesPath
        if (-not [string]::IsNullOrWhiteSpace($notesDir) -and -not (Test-Path -LiteralPath $notesDir)) {
            New-Item -ItemType Directory -Path $notesDir -Force | Out-Null
        }
        $tagLine = if ([string]::IsNullOrWhiteSpace($Tag)) { "v$Version（演练，不要求真实标签）" } else { $Tag }
        $notes = @"
# 意栖 $Version 发布说明（草稿）

> 状态：$(if ($Mode -eq 'draft') { '受控草稿' } else { '演练（dry-run）' }) · 目标标签：$tagLine · 生成时间（UTC）：$((Get-Date).ToUniversalTime().ToString('yyyy-MM-dd HH:mm'))。

## 版本与数据契约

- 源码版本：$Version（``yiqi.version`` / ``yiqi.versionCode = $($props['yiqi.versionCode'])``）
- 数据库 Schema：v9；离线备份：``Backup.SCHEMA = 19``；同步协议：v2（``protocol_version = 2``）

## 重要升级提示

- **旧版 Windows 包（v1.1.0 / v1.2.0 源码）含旧项目清理逻辑，可能解绑项目任务、软删除项目。请勿用它打开已有项目数据；升级或恢复前先保留独立 ZIP 备份。**
- 旧库升级前客户端会自动生成 ``pre-upgrade-*`` 一致性快照；导入旧备份时会识别并保护旧版清理受损记录。

## 附件

- ``yiqi-$Version-portable-win-x64.zip``：Windows x64 免安装便携包（含 ``yiqi.exe``、``app/``、``runtime/``），下载后先校验 ``SHA256SUMS.txt``。
- ``yiqi-$Version.msi``：仅在具备 WiX Toolset 的构建环境提供；否则不附带并在产物状态中标注跳过。
- ``yiqi-$Version.apk``：仅签名验证通过的 Android 正式包；缺少签名环境时跳过，绝不以 Debug 包替代。
- ``SHA256SUMS.txt``：全部附件的 SHA-256 校验值。

## 已知限制

- 完整已知限制见仓库 ``CHANGELOG.md``；发布前请核对最新验收报告。
- 本说明由脚本生成，维护者在创建草稿后应补充实际校验和与验证结论再手动发布。
"@
        [System.IO.File]::WriteAllText($ReleaseNotesPath, $notes, (New-Object System.Text.UTF8Encoding($false)))
    }

    if (-not $Quiet) {
        Write-Output "VALIDATION OK version=$Version tag=$Tag mode=$Mode repo=$RepoRoot"
    }
    exit 0
} catch {
    [Console]::Error.WriteLine("[FAIL] validation error: $($_.Exception.Message)")
    exit 1
}
