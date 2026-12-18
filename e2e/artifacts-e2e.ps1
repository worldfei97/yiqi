param(
    [ValidateSet('1', '2', '3', '4', 'all')]
    [string]$Tier = 'all',
    [string]$RepoRoot = (Split-Path -Parent $PSScriptRoot),
    [string]$DesktopBuildDir = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if (-not $DesktopBuildDir) { $DesktopBuildDir = Join-Path $RepoRoot 'desktopApp/build' }
$DesktopBuildDir = [IO.Path]::GetFullPath($DesktopBuildDir)

$script:Passed = 0
$script:Failed = 0
$script:Failures = New-Object System.Collections.Generic.List[string]

function Assert-True {
    param(
        [bool]$Condition,
        [string]$Message
    )
    if (-not $Condition) {
        throw "Assertion failed: $Message"
    }
}

function Assert-Equal {
    param(
        $Expected,
        $Actual,
        [string]$Message
    )
    if ($Expected -ne $Actual) {
        throw "Assertion failed ($Message): expected '$Expected', got '$Actual'"
    }
}

function Invoke-ArtifactCheck {
    param(
        [string]$Id,
        [string]$Title,
        [scriptblock]$Action
    )
    try {
        & $Action
        $script:Passed++
        Write-Host "[PASS] $Id - $Title"
    } catch {
        $script:Failed++
        $msg = "$Id - $Title :: $($_.Exception.Message)"
        $script:Failures.Add($msg)
        Write-Host "[FAIL] $msg"
    }
}

function Read-GradleProperties {
    param([string]$PropsPath)
    Assert-True (Test-Path $PropsPath) "Missing gradle.properties at $PropsPath"
    $map = @{}
    foreach ($line in Get-Content -Path $PropsPath -Encoding UTF8) {
        $trimmed = $line.Trim()
        if ($trimmed -eq '' -or $trimmed.StartsWith('#')) { continue }
        $idx = $trimmed.IndexOf('=')
        if ($idx -gt 0) {
            $k = $trimmed.Substring(0, $idx).Trim()
            $v = $trimmed.Substring($idx + 1).Trim()
            $map[$k] = $v
        }
    }
    return $map
}

$script:ReleaseProps = Read-GradleProperties -PropsPath (Join-Path $RepoRoot 'gradle.properties')
$script:ClientVersion = $script:ReleaseProps['yiqi.version']
$script:PackageVersion = $script:ReleaseProps['yiqi.packageVersion']
# MSI naming mirrors desktopApp/build.gradle.kts: packageVersion minus trailing ".0" (1.1.0 -> 1.1)
$script:MsiVersion = $script:PackageVersion -replace '\.0$', ''

function Resolve-AndroidSdkRoot {
    param([string]$Root)
    foreach ($cand in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)) {
        if (-not [string]::IsNullOrWhiteSpace($cand) -and (Test-Path $cand)) {
            return $cand
        }
    }
    $localProps = Join-Path $Root 'local.properties'
    if (Test-Path $localProps) {
        foreach ($line in Get-Content -Path $localProps -Encoding UTF8) {
            if ($line -match '^\s*sdk\.dir\s*=\s*(.+)$') {
                $raw = $Matches[1].Trim().Replace('\\', '\').Replace('\:', ':')
                if (Test-Path $raw) { return $raw }
            }
        }
    }
    return $null
}

function Find-ApkSigner {
    $sdkRoot = Resolve-AndroidSdkRoot -Root $RepoRoot
    if (-not [string]::IsNullOrWhiteSpace($sdkRoot)) {
        $buildToolsRoot = Join-Path $sdkRoot 'build-tools'
        if (Test-Path $buildToolsRoot) {
            $preferred = Join-Path $buildToolsRoot '35.0.0\apksigner.bat'
            if (Test-Path $preferred) { return $preferred }
            $dirs = @(Get-ChildItem -Path $buildToolsRoot -Directory | Sort-Object Name -Descending)
            foreach ($d in $dirs) {
                $cand = Join-Path $d.FullName 'apksigner.bat'
                if (Test-Path $cand) { return $cand }
            }
        }
    }
    $cmd = Get-Command apksigner -ErrorAction SilentlyContinue
    if ($null -ne $cmd) { return $cmd.Source }
    return $null
}

function Find-ServerDockerFiles {
    param([string]$Root)
    $dockerfileCandidates = @(
        (Join-Path $Root 'server\Dockerfile'),
        (Join-Path $Root 'Dockerfile')
    )
    $composeCandidates = @(
        (Join-Path $Root 'server\docker-compose.yml'),
        (Join-Path $Root 'docker-compose.yml'),
        (Join-Path $Root 'server\compose.yml'),
        (Join-Path $Root 'compose.yml')
    )
    $df = $dockerfileCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
    $dc = $composeCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
    return @{
        Dockerfile    = $df
        DockerCompose = $dc
    }
}

function Test-WavFixture {
    param([string]$WavPath)
    Assert-True (Test-Path $WavPath) "Missing WAV fixture: $WavPath"
    $bytes = [System.IO.File]::ReadAllBytes($WavPath)
    Assert-True ($bytes.Length -gt 44) "WAV too short: $($bytes.Length) bytes"
    $riff = [System.Text.Encoding]::ASCII.GetString($bytes, 0, 4)
    $wave = [System.Text.Encoding]::ASCII.GetString($bytes, 8, 4)
    $fmt  = [System.Text.Encoding]::ASCII.GetString($bytes, 12, 4)
    $data = [System.Text.Encoding]::ASCII.GetString($bytes, 36, 4)
    Assert-Equal 'RIFF' $riff 'RIFF magic'
    Assert-Equal 'WAVE' $wave 'WAVE magic'
    Assert-Equal 'fmt ' $fmt 'fmt chunk'
    Assert-Equal 'data' $data 'data chunk'

    $audioFormat = [BitConverter]::ToUInt16($bytes, 20)
    $channels    = [BitConverter]::ToUInt16($bytes, 22)
    $sampleRate  = [BitConverter]::ToUInt32($bytes, 24)
    $bitsPerSample = [BitConverter]::ToUInt16($bytes, 34)
    $dataSize    = [BitConverter]::ToUInt32($bytes, 40)

    Assert-Equal ([uint16]1) $audioFormat 'PCM audioFormat=1'
    Assert-Equal ([uint16]1) $channels 'mono channels=1'
    Assert-Equal ([uint32]16000) $sampleRate '16000 Hz sample rate'
    Assert-Equal ([uint16]16) $bitsPerSample '16-bit PCM'
    Assert-True ($dataSize -gt 0) 'non-zero audio payload'
    Assert-Equal ([uint32]($bytes.Length - 44)) $dataSize 'WAV data chunk size matches file length'
}

$runTier1 = ($Tier -eq '1' -or $Tier -eq 'all')
$runTier2 = ($Tier -eq '2' -or $Tier -eq 'all')
$runTier3 = ($Tier -eq '3' -or $Tier -eq 'all')
$runTier4 = ($Tier -eq '4' -or $Tier -eq 'all')

Write-Host "Running Group 8 Artifact & Packaging E2E checks against $RepoRoot (Tier=$Tier)"

if ($runTier1) {
    Invoke-ArtifactCheck -Id 'T1-8.1' -Title 'gradle.properties Version Alignment' -Action {
        $props = $script:ReleaseProps
        Assert-True (-not [string]::IsNullOrWhiteSpace($props['yiqi.version'])) 'yiqi.version missing'
        Assert-True (-not [string]::IsNullOrWhiteSpace($props['yiqi.packageVersion'])) 'yiqi.packageVersion missing'
        Assert-True ($props['yiqi.packageVersion'].StartsWith("$($props['yiqi.version'])")) "yiqi.packageVersion '$($props['yiqi.packageVersion'])' does not start with yiqi.version '$($props['yiqi.version'])'"
        $vc = 0
        Assert-True ([int]::TryParse($props['yiqi.versionCode'], [ref]$vc) -and $vc -ge 2) "invalid yiqi.versionCode: $($props['yiqi.versionCode'])"
    }

    Invoke-ArtifactCheck -Id 'T1-8.2' -Title "Signed Android Release APK (yiqi-$($script:ClientVersion).apk) & apksigner verify" -Action {
        $apk = Join-Path $RepoRoot "androidApp\build\outputs\apk\release\yiqi-$($script:ClientVersion).apk"
        Assert-True (Test-Path $apk) "Missing signed APK: $apk"
        Assert-True ((Get-Item $apk).Length -gt 1048576) 'APK unexpectedly small (< 1MB)'
        $apksigner = Find-ApkSigner
        Assert-True ($null -ne $apksigner) 'apksigner.bat not found in Android SDK build-tools'
        $out = & $apksigner verify --verbose $apk 2>&1
        if ($LASTEXITCODE -ne 0) {
            throw "apksigner verify failed (exit=$LASTEXITCODE): $($out -join '; ')"
        }
    }

    Invoke-ArtifactCheck -Id 'T1-8.3' -Title "Windows Branded MSI (yiqi-$($script:MsiVersion).msi) & UpgradeCode Check" -Action {
        $msi = Join-Path $DesktopBuildDir "compose\binaries\main\msi\yiqi-$($script:MsiVersion).msi"
        Assert-True (Test-Path $msi) "Missing MSI installer: $msi"
        Assert-True ((Get-Item $msi).Length -gt 1048576) 'MSI unexpectedly small (< 1MB)'
        $wxs = Join-Path $RepoRoot 'desktopApp\installer\yiqi.wxs'
        Assert-True (Test-Path $wxs) "Missing WiX source: $wxs"
        $wxsText = Get-Content -Path $wxs -Raw -Encoding UTF8
        Assert-True ($wxsText -match 'UpgradeCode="8F4B3E2A-9C1D-4E5B-A6F0-123456789ABC"') 'yiqi.wxs missing expected UpgradeCode'
    }

    Invoke-ArtifactCheck -Id 'T1-8.4' -Title ':server Runnable Distribution, Dockerfile, and docker-compose.yml' -Action {
        $distCandidates = @(
            (Join-Path $RepoRoot 'server\build\install\yiqi-sync\bin\yiqi-sync.bat'),
            (Join-Path $RepoRoot 'server\build\install\server\bin\server.bat')
        )
        $distFound = $distCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
        Assert-True ($null -ne $distFound) "Missing :server runnable dist (checked $($distCandidates -join ', '))"
        $docker = Find-ServerDockerFiles -Root $RepoRoot
        Assert-True ($null -ne $docker.Dockerfile) 'Missing Dockerfile (checked server\Dockerfile and Dockerfile)'
        Assert-True ($null -ne $docker.DockerCompose) 'Missing docker-compose.yml (checked server\docker-compose.yml and docker-compose.yml)'
        Assert-True ((Get-Item $docker.Dockerfile).Length -gt 0) 'Dockerfile is empty'
        Assert-True ((Get-Item $docker.DockerCompose).Length -gt 0) 'docker-compose.yml is empty'
    }

    Invoke-ArtifactCheck -Id 'T1-8.5' -Title 'Audio (.wav) & Legacy Schema=13 Backup Fixtures Integrity' -Action {
        $fixDir = Join-Path $PSScriptRoot 'fixtures'
        Test-WavFixture -WavPath (Join-Path $fixDir 'sample-16k-mono.wav')

        $jsonPath = Join-Path $fixDir 'legacy-schema13-backup.json'
        Assert-True (Test-Path $jsonPath) "Missing JSON fixture: $jsonPath"
        $parsed = (Get-Content -Path $jsonPath -Raw -Encoding UTF8) | ConvertFrom-Json
        Assert-Equal 'yiqi' $parsed.app 'legacy backup app'
        Assert-Equal 1 ([int]$parsed.format) 'legacy backup format'
        Assert-Equal 13 ([int]$parsed.schema) 'legacy backup schema'
        Assert-True (@($parsed.tables.tasks).Count -ge 1) 'legacy backup tasks present'

        $zipPath = Join-Path $fixDir 'legacy-schema13-backup.zip'
        Assert-True (Test-Path $zipPath) "Missing ZIP fixture: $zipPath"
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [System.IO.Compression.ZipFile]::OpenRead($zipPath)
        try {
            $entryNames = @($zip.Entries | ForEach-Object { $_.FullName })
            Assert-True ($entryNames -contains 'data.json') 'ZIP missing data.json'
            Assert-True ($entryNames -contains 'media/sample-16k-mono.wav') 'ZIP missing media/sample-16k-mono.wav'
        } finally {
            $zip.Dispose()
        }
    }
}

if ($runTier2) {
    Invoke-ArtifactCheck -Id 'T2-8.1' -Title 'Desktop jlink Runtime Includes java.sql Module' -Action {
        $runtimeJava = Join-Path $DesktopBuildDir 'compose\binaries\main\app\yiqi\runtime\bin\java.exe'
        Assert-True (Test-Path $runtimeJava) "Missing packaged jlink java.exe: $runtimeJava"
        $modulesRaw = & $runtimeJava --list-modules 2>&1
        if ($LASTEXITCODE -ne 0) {
            throw "java.exe --list-modules failed (exit=$LASTEXITCODE): $($modulesRaw -join '; ')"
        }
        $modulesText = ($modulesRaw | ForEach-Object { $_.ToString().Trim() }) -join "`n"
        foreach ($reqMod in @('java.sql', 'java.naming', 'java.management', 'jdk.crypto.ec', 'jdk.unsupported')) {
            Assert-True ($modulesText -match "(?m)^$([regex]::Escape($reqMod))(@|$)") "Missing required jlink module: $reqMod"
        }
    }

    Invoke-ArtifactCheck -Id 'T2-8.2' -Title 'MSI Downgrade Protection, Per-User Scope & Running App Close Contract' -Action {
        $wxs = Join-Path $RepoRoot 'desktopApp\installer\yiqi.wxs'
        Assert-True (Test-Path $wxs) "Missing WiX source: $wxs"
        $wxsText = Get-Content -Path $wxs -Raw -Encoding UTF8
        Assert-True ($wxsText -match 'InstallScope="perUser"') 'yiqi.wxs missing perUser InstallScope'
        Assert-True ($wxsText -match 'AllowSameVersionUpgrades="yes"') 'yiqi.wxs missing AllowSameVersionUpgrades'
        Assert-True ($wxsText -match 'DowngradeErrorMessage="[^"]+"') 'yiqi.wxs missing DowngradeErrorMessage'
        Assert-True ($wxsText -match 'Target="yiqi\.exe"') 'yiqi.wxs missing CloseApplication for yiqi.exe'
    }

    Invoke-ArtifactCheck -Id 'T2-8.3' -Title 'Android Release Signing Material & Keystore Verification' -Action {
        $androidGradle = Get-Content -Path (Join-Path $RepoRoot 'androidApp\build.gradle.kts') -Raw -Encoding UTF8
        Assert-True ($androidGradle -match 'applicationId\s*=\s*"io\.github\.wufei\.yiqi"') 'applicationId mismatch'
        $ksPropsPath = Join-Path $RepoRoot 'keystore.properties'
        $ksPath = Join-Path $RepoRoot 'yiqi.keystore'
        if (-not (Test-Path $ksPropsPath) -or -not (Test-Path $ksPath)) {
            Write-Host '[SKIP] T2-8.3 - Missing local signing keystore (expected in clean open-source checkout)'
            return
        }

        $apk = Join-Path $RepoRoot "androidApp\build\outputs\apk\release\yiqi-$($script:ClientVersion).apk"
        Assert-True (Test-Path $apk) "Missing signed APK for cert check: $apk"
        $apksigner = Find-ApkSigner
        Assert-True ($null -ne $apksigner) 'apksigner.bat not found'
        $certsOut = & $apksigner verify --print-certs $apk 2>&1
        if ($LASTEXITCODE -ne 0) {
            throw "apksigner verify --print-certs failed: $($certsOut -join '; ')"
        }
        $certsText = $certsOut -join "`n"
        Assert-True ($certsText -match 'SHA-256 digest:\s*([0-9a-fA-F]+)') 'apksigner output missing SHA-256 cert digest'
        $apkCertSha = $Matches[1].ToLowerInvariant()

        $ksProps = Read-GradleProperties -PropsPath $ksPropsPath
        $keytool = $null
        if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
            $cand = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
            if (Test-Path $cand) { $keytool = $cand }
        }
        if ($null -eq $keytool) {
            $ktCmd = Get-Command keytool -ErrorAction SilentlyContinue
            if ($null -ne $ktCmd) { $keytool = $ktCmd.Source }
        }
        Assert-True (-not [string]::IsNullOrWhiteSpace($keytool) -and (Test-Path $keytool)) "keytool not found (set JAVA_HOME or add keytool to PATH)"
        $ktOut = & $keytool -list -v -keystore $ksPath -storepass $ksProps['storePassword'] -alias $ksProps['keyAlias'] 2>&1
        if ($LASTEXITCODE -ne 0) {
            throw "keytool failed: $($ktOut -join '; ')"
        }
        $ktText = ($ktOut | Out-String)
        Assert-True ($ktText -match 'SHA256:\s*([0-9A-Fa-f:]+)') 'keytool output missing SHA256'
        $ksSha = $Matches[1].Replace(':', '').ToLowerInvariant()
        Assert-Equal $ksSha $apkCertSha 'APK signer cert SHA-256 matches yiqi.keystore'
    }

    Invoke-ArtifactCheck -Id 'T2-8.4' -Title 'Server Dockerfile & docker-compose.yml Persistent Volume Contract' -Action {
        $docker = Find-ServerDockerFiles -Root $RepoRoot
        Assert-True ($null -ne $docker.Dockerfile) 'Missing Dockerfile'
        Assert-True ($null -ne $docker.DockerCompose) 'Missing docker-compose.yml'
        $dfText = Get-Content -Path $docker.Dockerfile -Raw -Encoding UTF8
        $dcText = Get-Content -Path $docker.DockerCompose -Raw -Encoding UTF8
        Assert-True ($dfText -match '(?i)EXPOSE\s+\d+') 'Dockerfile missing EXPOSE directive'
        Assert-True ($dfText -match '(?i)(ENTRYPOINT|CMD)\s+') 'Dockerfile missing ENTRYPOINT/CMD'
        Assert-True ($dcText -match '(?i)volumes:') 'docker-compose.yml missing persistent volumes'
        Assert-True ($dcText -match '(?i)ports:') 'docker-compose.yml missing ports mapping'
    }

    Invoke-ArtifactCheck -Id 'T2-8.5' -Title 'Offline Build Readiness & :server Module Inclusion' -Action {
        $settingsPath = Join-Path $RepoRoot 'settings.gradle.kts'
        Assert-True (Test-Path $settingsPath) 'Missing settings.gradle.kts'
        $settingsText = Get-Content -Path $settingsPath -Raw -Encoding UTF8
        foreach ($mod in @('":shared"', '":androidApp"', '":desktopApp"', '":server"')) {
            Assert-True ($settingsText -match [regex]::Escape($mod)) "settings.gradle.kts missing module $mod"
        }
        $serverBuild = Join-Path $RepoRoot 'server\build.gradle.kts'
        Assert-True (Test-Path $serverBuild) "Missing server/build.gradle.kts"
    }
}

if ($runTier3) {
    Invoke-ArtifactCheck -Id 'T3-ART-01' -Title "Cross-Artifact v$($script:ClientVersion) Version Consistency" -Action {
        $ver = $script:ClientVersion
        $apk = Join-Path $RepoRoot "androidApp\build\outputs\apk\release\yiqi-$ver.apk"
        $msi = Join-Path $DesktopBuildDir "compose\binaries\main\msi\yiqi-$($script:MsiVersion).msi"
        Assert-True (Test-Path $apk) "Missing version-matched APK: $apk"
        Assert-True (Test-Path $msi) "Missing version-matched MSI: $msi"
        $verTxt = Join-Path $DesktopBuildDir 'resources\main\yiqi-version.txt'
        if (Test-Path $verTxt) {
            $txt = (Get-Content -Path $verTxt -Raw -Encoding UTF8).Trim()
            Assert-Equal $ver $txt 'desktopApp processed yiqi-version.txt'
        }
    }
}

if ($runTier4) {
    Invoke-ArtifactCheck -Id 'T4-ART-01' -Title "v$($script:ClientVersion) Dual-Client + Self-Hosted Server Release Gate" -Action {
        $apk = Join-Path $RepoRoot "androidApp\build\outputs\apk\release\yiqi-$($script:ClientVersion).apk"
        $msi = Join-Path $DesktopBuildDir "compose\binaries\main\msi\yiqi-$($script:MsiVersion).msi"
        $runtimeJava = Join-Path $DesktopBuildDir 'compose\binaries\main\app\yiqi\runtime\bin\java.exe'
        $serverDistCandidates = @(
            (Join-Path $RepoRoot 'server\build\install\yiqi-sync\bin\yiqi-sync.bat'),
            (Join-Path $RepoRoot 'server\build\install\server\bin\server.bat')
        )
        $serverBat = $serverDistCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
        $docker = Find-ServerDockerFiles -Root $RepoRoot
        Assert-True (Test-Path $apk) "Release gate missing $apk"
        Assert-True (Test-Path $msi) "Release gate missing $msi"
        Assert-True (Test-Path $runtimeJava) "Release gate missing $runtimeJava"
        Assert-True ($null -ne $serverBat) "Release gate missing :server dist ($($serverDistCandidates -join ', '))"
        Assert-True ($null -ne $docker.Dockerfile) 'Release gate missing Dockerfile'
        Assert-True ($null -ne $docker.DockerCompose) 'Release gate missing docker-compose.yml'
        Test-WavFixture -WavPath (Join-Path $PSScriptRoot 'fixtures\sample-16k-mono.wav')
    }
}

Write-Host ''
Write-Host "Artifacts E2E Summary: Passed=$($script:Passed), Failed=$($script:Failed)"
if ($script:Failed -gt 0) {
    foreach ($f in $script:Failures) {
        Write-Host "  FAILURE: $f"
    }
    exit 1
}
exit 0
