[CmdletBinding()]
param(
    [string]$RepoRoot = '',
    [switch]$SelfTest
)

Set-StrictMode -Version Latest
if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
    $RepoRoot = Split-Path -Parent $scriptDir
}
$ErrorActionPreference = 'Stop'

$script:Errors = New-Object System.Collections.Generic.List[string]

function Add-CheckError {
    param([string]$File, [string]$Message)
    $script:Errors.Add("${File}: $Message") | Out-Null
}

function Read-TextFile {
    param([string]$Path)
    return [System.IO.File]::ReadAllText($Path, [System.Text.Encoding]::UTF8)
}

function Get-RepoRelativePath {
    param([string]$Root, [string]$FullPath)
    $rootFull = [System.IO.Path]::GetFullPath($Root).TrimEnd('\', '/')
    $full = [System.IO.Path]::GetFullPath($FullPath)
    if ($full.StartsWith($rootFull, [System.StringComparison]::OrdinalIgnoreCase)) {
        $rel = $full.Substring($rootFull.Length).TrimStart('\', '/')
        return $rel.Replace('\', '/')
    }
    return $full.Replace('\', '/')
}

function Get-RelativePathFrom {
    param([string]$BaseDir, [string]$TargetFull)
    $baseFull = [System.IO.Path]::GetFullPath($BaseDir).TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
    $baseUri = New-Object System.Uri ($baseFull)
    $targetUri = New-Object System.Uri ([System.IO.Path]::GetFullPath($TargetFull))
    $rel = $baseUri.MakeRelativeUri($targetUri).ToString()
    return [System.Uri]::UnescapeDataString($rel).Replace('\', '/')
}

function Resolve-ExactCasePath {
    param([string]$Root, [string]$RelativePath)
    # Returns @{ Ok = $bool; FullPath = $string; Error = $string }
    $clean = $RelativePath.Replace('\', '/')
    if ($clean -eq '' -or $clean -eq '.') { return @{ Ok = $true; FullPath = $Root; Error = '' } }
    $segments = $clean.Split('/') | Where-Object { $_ -ne '' -and $_ -ne '.' }
    $current = $Root
    foreach ($seg in $segments) {
        if ($seg -eq '..') {
            $parent = Split-Path -Parent $current
            if ($null -eq $parent) { return @{ Ok = $false; FullPath = $current; Error = 'path escapes repository root' } }
            $current = $parent
            continue
        }
        if (-not (Test-Path -LiteralPath $current -PathType Container)) {
            return @{ Ok = $false; FullPath = $current; Error = "missing directory segment '$seg'" }
        }
        $entries = Get-ChildItem -LiteralPath $current -Force -ErrorAction Stop
        $match = $entries | Where-Object { $_.Name -ceq $seg } | Select-Object -First 1
        if ($null -eq $match) {
            $ci = $entries | Where-Object { $_.Name -ieq $seg } | Select-Object -First 1
            if ($null -ne $ci) {
                return @{ Ok = $false; FullPath = (Join-Path $current $ci.Name); Error = "path case mismatch: '$seg' should be '$($ci.Name)'" }
            }
            return @{ Ok = $false; FullPath = (Join-Path $current $seg); Error = "missing path segment '$seg'" }
        }
        $current = $match.FullName
    }
    return @{ Ok = $true; FullPath = $current; Error = '' }
}

function Get-Headings {
    param([string]$Text)
    $anchors = New-Object System.Collections.Generic.List[string]
    $counts = @{}
    $inFence = $false
    foreach ($line in ($Text -split "`r?`n")) {
        $trim = $line.TrimStart()
        if ($trim.StartsWith('```') -or $trim.StartsWith('~~~')) {
            $inFence = -not $inFence
            continue
        }
        if ($inFence) { continue }
        $m = [regex]::Match($line, '^(#{1,6})\s+(.+?)\s*#*\s*$')
        if ($m.Success) {
            $raw = $m.Groups[2].Value
            $raw = [regex]::Replace($raw, '!\[([^\]]*)\]\([^)]*\)', '$1')
            $raw = [regex]::Replace($raw, '\[([^\]]*)\]\([^)]*\)', '$1')
            $raw = $raw.Replace('`', '').Replace('*', '').Replace('_', '_')
            $lower = $raw.ToLowerInvariant()
            $slug = [regex]::Replace($lower, '[^\p{L}\p{Nd}\s\-_]', '')
            $slug = $slug.Trim()
            $slug = [regex]::Replace($slug, '\s+', '-')
            if ($slug -eq '') { continue }
            $base = $slug
            if ($counts.ContainsKey($base)) {
                $n = $counts[$base]
                $counts[$base] = $n + 1
                $slug = "$base-$n"
            } else {
                $counts[$base] = 1
            }
            $anchors.Add($slug) | Out-Null
        }
        foreach ($am in [regex]::Matches($line, '<a[^>]*\s+(?:name|id)="([^"]+)"')) {
            $anchors.Add($am.Groups[1].Value.ToLowerInvariant()) | Out-Null
        }
    }
    return $anchors
}

function Get-LinksFromMarkdown {
    param([string]$Text)
    # Returns list of @{ Target = ...; IsImage = $bool }
    $result = New-Object System.Collections.Generic.List[object]
    $lines = $Text -split "`r?`n"
    $out = New-Object System.Collections.Generic.List[string]
    $inFence = $false
    foreach ($line in $lines) {
        $trim = $line.TrimStart()
        if ($trim.StartsWith('```') -or $trim.StartsWith('~~~')) {
            $inFence = -not $inFence
            continue
        }
        if ($inFence) { continue }
        $out.Add($line) | Out-Null
    }
    $clean = ($out -join "`n")
    # Remove HTML comments
    $clean = [regex]::Replace($clean, '<!--.*?-->', '', [System.Text.RegularExpressions.RegexOptions]::Singleline)
    # Inline code spans
    $clean = [regex]::Replace($clean, '`[^`\n]*`', '')

    $mdPattern = '(!?)\[([^\]]*)\]\(\s*(<[^>]+>|[^)\s]+)(?:\s+"[^"]*")?\s*\)'
    foreach ($m in [regex]::Matches($clean, $mdPattern)) {
        $target = $m.Groups[3].Value.Trim()
        if ($target.StartsWith('<') -and $target.EndsWith('>')) { $target = $target.Substring(1, $target.Length - 2) }
        $result.Add(@{ Target = $target; IsImage = ($m.Groups[1].Value -eq '!') }) | Out-Null
    }
    foreach ($m in [regex]::Matches($clean, '<img\b[^>]*\bsrc="([^"]+)"', [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)) {
        $result.Add(@{ Target = $m.Groups[1].Value; IsImage = $true }) | Out-Null
    }
    foreach ($m in [regex]::Matches($clean, '<a\b[^>]*\bhref="([^"]+)"', [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)) {
        $result.Add(@{ Target = $m.Groups[1].Value; IsImage = $false }) | Out-Null
    }
    return $result
}

function Is-HistoricalDoc {
    param([string]$RelPath)
    $p = $RelPath.Replace('\', '/').ToLowerInvariant()
    if ($p.StartsWith('docs/archive/')) { return $true }
    if ($p -in @('docs/legacy.md', 'docs/phase-a.md', 'docs/phase-b.md', 'docs/phase-c.md', 'docs/phase-d.md', 'docs/android-ui-ux-polish.md', 'docs/desktop-ui-ux-polish.md')) { return $true }
    return $false
}

function Get-VersionInfo {
    param([string]$Root)
    $info = @{}
    $propsPath = Join-Path $Root 'gradle.properties'
    $props = Read-TextFile $propsPath
    $m = [regex]::Match($props, '(?m)^\s*yiqi\.version\s*=\s*([^\s#]+)')
    if (-not $m.Success) { throw "Cannot read yiqi.version from $propsPath" }
    $info.Version = $m.Groups[1].Value.Trim()
    $m = [regex]::Match($props, '(?m)^\s*yiqi\.versionCode\s*=\s*(\d+)')
    if (-not $m.Success) { throw "Cannot read yiqi.versionCode from $propsPath" }
    $info.VersionCode = $m.Groups[1].Value

    $schemaPath = Join-Path $Root 'shared/src/commonMain/kotlin/io/github/wufei/yiqi/db/SchemaMigrations.kt'
    $schemaText = Read-TextFile $schemaPath
    $m = [regex]::Match($schemaText, 'CURRENT_VERSION(?:\s*:\s*Long)?\s*=\s*(\d+)L?')
    if (-not $m.Success) { throw "Cannot read CURRENT_VERSION from $schemaPath" }
    $info.Schema = $m.Groups[1].Value

    $backupPath = Join-Path $Root 'shared/src/jvmCommon/kotlin/io/github/wufei/yiqi/backup/Backup.kt'
    $backupText = Read-TextFile $backupPath
    $m = [regex]::Match($backupText, 'const\s+val\s+SCHEMA\s*=\s*(\d+)L?')
    if (-not $m.Success) { throw "Cannot read Backup.SCHEMA from $backupPath" }
    $info.Backup = $m.Groups[1].Value

    $syncPath = Join-Path $Root 'shared/src/jvmCommon/kotlin/io/github/wufei/yiqi/sync/SyncEngine.kt'
    $syncText = Read-TextFile $syncPath
    $m = [regex]::Match($syncText, 'SYNC_PROTOCOL_VERSION(?:\s*:\s*Long)?\s*=\s*(\d+)L?')
    if (-not $m.Success) { throw "Cannot read SYNC_PROTOCOL_VERSION from $syncPath" }
    $info.Protocol = $m.Groups[1].Value

    $serverPath = Join-Path $Root 'server/src/main/kotlin/io/github/wufei/yiqi/server/YiqiServer.kt'
    $serverText = Read-TextFile $serverPath
    $m = [regex]::Match($serverText, 'PROTOCOL_VERSION(?:\s*:\s*Long)?\s*=\s*(\d+)L?')
    if (-not $m.Success) { throw "Cannot read server PROTOCOL_VERSION from $serverPath" }
    $info.ServerProtocol = $m.Groups[1].Value
    if ($info.ServerProtocol -ne $info.Protocol) {
        throw "Protocol mismatch between client ($($info.Protocol)) and server ($($info.ServerProtocol))"
    }
    return $info
}

function Test-VersionStatements {
    param([string]$Root, [string]$RelPath, [string]$Text, [hashtable]$VersionInfo)
    $patterns = @(
        @{ Regex = 'Backup\.SCHEMA\s*=\s*(\d+)L?'; Expected = $VersionInfo.Backup; Label = 'Backup.SCHEMA' },
        @{ Regex = 'CURRENT_VERSION(?:\s*:\s*Long)?\s*=\s*(\d+)L?'; Expected = $VersionInfo.Schema; Label = 'SchemaMigrations.CURRENT_VERSION' },
        @{ Regex = 'protocol_version\s*=\s*(\d+)L?'; Expected = $VersionInfo.Protocol; Label = 'protocol_version' },
        @{ Regex = 'yiqi\.version\s*=\s*([0-9]+\.[0-9]+\.[0-9]+)'; Expected = $VersionInfo.Version; Label = 'yiqi.version' },
        @{ Regex = 'yiqi\.versionCode\s*=\s*(\d+)'; Expected = $VersionInfo.VersionCode; Label = 'yiqi.versionCode' }
    )
    foreach ($p in $patterns) {
        foreach ($m in [regex]::Matches($Text, $p.Regex)) {
            $actual = $m.Groups[1].Value
            if ($actual -ne $p.Expected) {
                Add-CheckError $RelPath "version statement mismatch: $($p.Label) = $actual, expected $($p.Expected)"
            }
        }
    }
    $stale = @(
        '数据库 Schema 升至 \*\*v8\*\*',
        'Schema v8 · 12 张同步事实表',
        'CURRENT_VERSION = 8L',
        'Backup\.SCHEMA = 17',
        'Backup v17 与兼容',
        'SCHEMA = 17'
    )
    foreach ($s in $stale) {
        if ([regex]::IsMatch($Text, $s)) {
            Add-CheckError $RelPath "stale version statement found: $s"
        }
    }
    if ($RelPath -eq 'README.md' -or $RelPath -eq 'README_EN.md') {
        if ($Text -notmatch [regex]::Escape($VersionInfo.Version)) {
            Add-CheckError $RelPath "missing current source version $($VersionInfo.Version)"
        }
        if ($Text -notmatch 'v1\.1\.0') {
            Add-CheckError $RelPath "missing warning about published v1.1.0 package"
        }
        if ($RelPath -eq 'README.md') {
            if ($Text -notmatch '尚未发布') { Add-CheckError $RelPath "missing 'not yet released' warning" }
            if ($Text -notmatch '未排期') { Add-CheckError $RelPath "missing unscheduled task rule" }
        } else {
            if ($Text -notmatch '(?i)(not yet|has not been)') { Add-CheckError $RelPath "missing 'not yet released' warning" }
            if ($Text -notmatch '(?i)unscheduled') { Add-CheckError $RelPath "missing unscheduled task rule" }
        }
        if ($Text -match 'releases/download/') {
            Add-CheckError $RelPath "direct release asset download link is not allowed while old packages are unsafe"
        }
    }
    if ($RelPath -eq 'docs/architecture/overview.md') {
        if ($Text -notmatch 'CURRENT_VERSION = 9L') { Add-CheckError $RelPath "missing Schema v9 statement" }
        if ($Text -notmatch 'Backup\.SCHEMA = 19') { Add-CheckError $RelPath "missing Backup schema 19 statement" }
        if ($Text -notmatch 'protocol_version = 2') { Add-CheckError $RelPath "missing protocol v2 statement" }
    }
    if ($RelPath -eq 'docs/windows-migration.md') {
        if ($Text -notmatch 'Schema \*\*v9\*\*') { Add-CheckError $RelPath "missing Schema v9 statement" }
        if ($Text -notmatch 'Backup\.SCHEMA = 19') { Add-CheckError $RelPath "missing Backup schema 19 statement" }
        if ($Text -notmatch 'protocol_version = 2') { Add-CheckError $RelPath "missing protocol v2 statement" }
    }
    if ($RelPath -eq 'CHANGELOG.md') {
        $unreleased = ''
        $um = [regex]::Match($Text, '(?ms)## Unreleased.*?(?=^## )')
        if ($um.Success) { $unreleased = $um.Value }
        if ($unreleased -notmatch 'v9') { Add-CheckError $RelPath "Unreleased section missing Schema v9" }
        if ($unreleased -notmatch 'Backup\.SCHEMA = 19') { Add-CheckError $RelPath "Unreleased section missing Backup.SCHEMA = 19" }
        if ($unreleased -notmatch '(协议\s*v2|protocol_version\s*=\s*2)') { Add-CheckError $RelPath "Unreleased section missing sync protocol v2" }
    }
}

function Test-Docs {
    param(
        [string]$Root,
        [string[]]$Files,
        [hashtable]$VersionInfo,
        [bool]$CheckGitIgnore
    )
    $script:Errors.Clear()
    $rootFull = [System.IO.Path]::GetFullPath($Root).TrimEnd('\', '/')
    $anchorCache = @{}
    $linkCount = 0
    foreach ($rel in $Files) {
        $relNorm = $rel.Replace('\', '/')
        $full = Join-Path $rootFull $relNorm
        if (-not (Test-Path -LiteralPath $full -PathType Leaf)) {
            Add-CheckError $relNorm "markdown file missing"
            continue
        }
        $text = Read-TextFile $full
        $links = Get-LinksFromMarkdown $text
        foreach ($link in $links) {
            $linkCount++
            $targetRaw = $link.Target.Trim()
            if ($targetRaw -eq '') { Add-CheckError $relNorm "empty link target"; continue }
            if ($targetRaw -match '^(https?:|mailto:|data:|tel:)') { continue }
            $hashIdx = $targetRaw.IndexOf('#')
            $pathPart = if ($hashIdx -ge 0) { $targetRaw.Substring(0, $hashIdx) } else { $targetRaw }
            $anchorPart = if ($hashIdx -ge 0) { $targetRaw.Substring($hashIdx + 1) } else { '' }
            $pathPart = [System.Uri]::UnescapeDataString($pathPart)
            $anchorPart = [System.Uri]::UnescapeDataString($anchorPart)

            if ($pathPart -eq '') {
                $targetRel = $relNorm
                $targetFull = $full
            } else {
                if ($pathPart.StartsWith('/')) {
                    $combined = $pathPart.TrimStart('/')
                } else {
                    $docDir = [System.IO.Path]::GetDirectoryName($full)
                    $combined = Get-RelativePathFrom -BaseDir $rootFull -TargetFull ([System.IO.Path]::GetFullPath((Join-Path $docDir $pathPart)))
                }
                $combined = $combined.Replace('\', '/')
                if ($combined.StartsWith('..')) {
                    Add-CheckError $relNorm "link escapes repository: $targetRaw"
                    continue
                }
                $resolved = Resolve-ExactCasePath -Root $rootFull -RelativePath $combined
                if (-not $resolved.Ok) {
                    Add-CheckError $relNorm "broken local link '$targetRaw': $($resolved.Error)"
                    continue
                }
                $targetFull = $resolved.FullPath
                $targetRel = Get-RepoRelativePath $rootFull $targetFull
            }
            if (-not (Test-Path -LiteralPath $targetFull)) {
                Add-CheckError $relNorm "broken local link '$targetRaw': target does not exist"
                continue
            }
            if ($link.IsImage) {
                if ($targetFull.EndsWith('.md', [System.StringComparison]::OrdinalIgnoreCase)) {
                    Add-CheckError $relNorm "image link points to markdown: $targetRaw"
                }
                if ($targetRel -match '(^|/)build/' -or $targetRel -match '^dist/') {
                    Add-CheckError $relNorm "image points into build/dist output: $targetRaw"
                }
                if ($CheckGitIgnore) {
                    $gi = & git -C $rootFull check-ignore -q -- $targetRel 2>$null
                    if ($LASTEXITCODE -eq 0) {
                        Add-CheckError $relNorm "image is ignored by git: $targetRaw"
                    }
                }
            }
            if ($anchorPart -ne '') {
                if (-not $targetFull.EndsWith('.md', [System.StringComparison]::OrdinalIgnoreCase)) {
                    Add-CheckError $relNorm "anchor used on non-markdown target: $targetRaw"
                } else {
                    if (-not $anchorCache.ContainsKey($targetFull)) {
                        $anchorCache[$targetFull] = Get-Headings (Read-TextFile $targetFull)
                    }
                    $needle = $anchorPart.ToLowerInvariant()
                    $found = $false
                    foreach ($a in $anchorCache[$targetFull]) {
                        if ($a -eq $needle -or $a -eq ($needle -replace '^user-content-', '')) { $found = $true; break }
                    }
                    if (-not $found) {
                        Add-CheckError $relNorm "broken anchor '$targetRaw': heading '#$anchorPart' not found in $targetRel"
                    }
                }
            }
        }
        if (-not (Is-HistoricalDoc $relNorm)) {
            Test-VersionStatements -Root $rootFull -RelPath $relNorm -Text $text -VersionInfo $VersionInfo
        }
    }
    return @{ LinkCount = $linkCount; Errors = @($script:Errors) }
}

function Get-RepMarkdownFiles {
    param([string]$Root)
    $git = Get-Command git -ErrorAction SilentlyContinue
    if ($null -ne $git) {
        $old = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        $out = & git -C $Root ls-files --cached --others --exclude-standard "*.md" 2>$null
        $code = $LASTEXITCODE
        $ErrorActionPreference = $old
        if ($code -eq 0 -and $null -ne $out) {
            return @($out | ForEach-Object { $_.ToString() } | Sort-Object -Unique)
        }
    }
    $all = Get-ChildItem -Path $Root -Recurse -Filter '*.md' -File | Where-Object {
        $p = $_.FullName.Replace('\', '/')
        return ($p -notmatch '/(build|dist|\.git|\.gradle|\.kotlin|node_modules|\.probe-profile)/')
    }
    return @($all | ForEach-Object { Get-RepoRelativePath $Root $_.FullName } | Sort-Object -Unique)
}

if ($SelfTest) {
    $versionInfo = Get-VersionInfo -Root $RepoRoot
    $tmp = Join-Path ([System.IO.Path]::GetTempPath()) ("yiqi-doccheck-" + [Guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $tmp | Out-Null
    try {
        $files = @('doc.md', 'docs/guide.md')
        $good = @"
# Test

[guide](docs/guide.md#section-one) and [self](#test)
<img src="design/showcase/a.svg" alt="a">
"@
        $guide = @"
# Guide

## Section one

Back to [doc](../doc.md).
"@
        [System.IO.File]::WriteAllText((Join-Path $tmp 'doc.md'), $good, [System.Text.Encoding]::UTF8)
        New-Item -ItemType Directory -Path (Join-Path $tmp 'docs') -Force | Out-Null
        [System.IO.File]::WriteAllText((Join-Path $tmp 'docs/guide.md'), $guide, [System.Text.Encoding]::UTF8)
        New-Item -ItemType Directory -Path (Join-Path $tmp 'design/showcase') -Force | Out-Null
        [System.IO.File]::WriteAllText((Join-Path $tmp 'design/showcase/a.svg'), '<svg xmlns="http://www.w3.org/2000/svg"/>', [System.Text.Encoding]::UTF8)

        $ok = Test-Docs -Root $tmp -Files $files -VersionInfo $versionInfo -CheckGitIgnore $false
        if ($ok.Errors.Count -ne 0) {
            throw "SelfTest valid fixture failed: $($ok.Errors -join '; ')"
        }
        Write-Host "[PASS] doc-check self-test: valid fixture accepted ($($ok.LinkCount) links)"

        $cases = @(
            @{ Name = 'broken-link'; Content = "# T`n`n[missing](docs/nope.md)`n"; Expect = 'broken local link'; File = 'doc.md' },
            @{ Name = 'broken-anchor'; Content = "# T`n`n[bad](docs/guide.md#no-such-heading)`n"; Expect = 'broken anchor'; File = 'doc.md' },
            @{ Name = 'case-mismatch'; Content = "# T`n`n[case](Docs/Guide.md)`n"; Expect = 'case mismatch'; File = 'doc.md' },
            @{ Name = 'missing-image'; Content = "# T`n`n![x](design/showcase/missing.png)`n"; Expect = 'broken local link'; File = 'doc.md' },
            @{ Name = 'version-mismatch'; Content = "# T`n`nBackup.SCHEMA = 17`n"; Expect = 'version statement mismatch'; File = 'docs/guide.md' }
        )
        foreach ($c in $cases) {
            $orig = Read-TextFile (Join-Path $tmp $c.File)
            [System.IO.File]::WriteAllText((Join-Path $tmp $c.File), $c.Content, [System.Text.Encoding]::UTF8)
            $res = Test-Docs -Root $tmp -Files $files -VersionInfo $versionInfo -CheckGitIgnore $false
            $joined = $res.Errors -join ' | '
            if ($joined -notmatch [regex]::Escape($c.Expect)) {
                throw "SelfTest negative case '$($c.Name)' did not fail with '$($c.Expect)'; got: $joined"
            }
            Write-Host "[PASS] doc-check self-test: $($c.Name) rejected"
            [System.IO.File]::WriteAllText((Join-Path $tmp $c.File), $orig, [System.Text.Encoding]::UTF8)
        }
        Write-Host "doc-check SelfTest passed."
        exit 0
    } catch {
        [Console]::Error.WriteLine("doc-check SelfTest failed: $($_.Exception.Message)")
        exit 1
    } finally {
        if (Test-Path $tmp) { Remove-Item -Path $tmp -Recurse -Force -ErrorAction SilentlyContinue }
    }
}

try {
    $root = [System.IO.Path]::GetFullPath($RepoRoot)
    $versionInfo = Get-VersionInfo -Root $root
    $files = Get-RepMarkdownFiles -Root $root
    $result = Test-Docs -Root $root -Files $files -VersionInfo $versionInfo -CheckGitIgnore $true
    $current = @($files | Where-Object { -not (Is-HistoricalDoc $_) }).Count
    $historical = @($files | Where-Object { Is-HistoricalDoc $_ }).Count
    Write-Host "doc-check: $($files.Count) markdown files (current=$current, historical=$historical), $($result.LinkCount) local links/images checked"
    Write-Host "detected versions: app=$($versionInfo.Version) (code $($versionInfo.VersionCode)), schema=v$($versionInfo.Schema), backup=$($versionInfo.Backup), protocol=v$($versionInfo.Protocol)"
    if ($result.Errors.Count -gt 0) {
        foreach ($e in $result.Errors) {
            [Console]::Error.WriteLine("[FAIL] $e")
        }
        Write-Host "doc-check FAILED: $($result.Errors.Count) problem(s)"
        exit 1
    }
    Write-Host "doc-check PASSED"
    exit 0
} catch {
    [Console]::Error.WriteLine("doc-check ERROR: $($_.Exception.Message)")
    exit 1
}
