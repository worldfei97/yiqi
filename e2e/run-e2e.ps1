param(
    [ValidateSet('1', '2', '3', '4', 'all')]
    [string]$Tier = 'all',
    [ValidateSet('shared', 'server', 'artifacts', 'all')]
    [string]$Mode = 'shared',
    [string]$ServerUrl = '',
    [switch]$ValidateOnly,
    [switch]$SkipGradle,
    [switch]$Offline
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
$JavaHomePath = $env:JAVA_HOME
if ([string]::IsNullOrWhiteSpace($JavaHomePath)) {
    $javaCmd = Get-Command java -ErrorAction SilentlyContinue
    if ($null -ne $javaCmd) {
        $JavaHomePath = Split-Path -Parent (Split-Path -Parent $javaCmd.Source)
    }
}

$GradleCmd = $env:GRADLE_BIN
if ([string]::IsNullOrWhiteSpace($GradleCmd)) {
    $wrapperBat = Join-Path $RepoRoot 'gradlew.bat'
    if (Test-Path $wrapperBat) {
        $GradleCmd = $wrapperBat
    } else {
        $gradleCmdInfo = Get-Command gradle -ErrorAction SilentlyContinue
        if ($null -ne $gradleCmdInfo) {
            $GradleCmd = $gradleCmdInfo.Source
        }
    }
}

function Get-SharedTestsFilter {
    param([string]$SelectedTier)
    switch ($SelectedTier) {
        '1' { return 'io.github.wufei.yiqi.e2e.Tier1*' }
        '2' { return 'io.github.wufei.yiqi.e2e.Tier2*' }
        '3' { return 'io.github.wufei.yiqi.e2e.Tier3*' }
        '4' { return 'io.github.wufei.yiqi.e2e.Tier4*' }
        default { return 'io.github.wufei.yiqi.e2e.*' }
    }
}

function Test-Ps1AstAll {
    param([string]$RootDir)
    $scripts = @(Get-ChildItem -Path $RootDir -Filter '*.ps1' -Recurse -File | Sort-Object FullName)
    if ($scripts.Count -eq 0) {
        throw "No .ps1 scripts found under $RootDir"
    }
    $parseFailures = 0
    foreach ($s in $scripts) {
        $tokens = $null
        $errors = $null
        $null = [System.Management.Automation.Language.Parser]::ParseFile($s.FullName, [ref]$tokens, [ref]$errors)
        if ($null -ne $errors -and $errors.Count -gt 0) {
            $parseFailures++
            foreach ($err in $errors) {
                [Console]::Error.WriteLine("AST PARSE ERROR in $($s.FullName): $($err.Message) (line $($err.Extent.StartLineNumber))")
            }
        } else {
            Write-Host "[AST OK] $($s.FullName)"
        }
    }
    if ($parseFailures -gt 0) {
        throw "$parseFailures PowerShell script(s) failed AST parsing."
    }
}

function Test-FixturesIntegrity {
    param([string]$FixturesDir)
    if (-not (Test-Path $FixturesDir)) {
        throw "Missing fixtures directory: $FixturesDir"
    }

    $wavPath = Join-Path $FixturesDir 'sample-16k-mono.wav'
    if (-not (Test-Path $wavPath)) { throw "Missing WAV fixture: $wavPath" }
    $bytes = [System.IO.File]::ReadAllBytes($wavPath)
    if ($bytes.Length -le 44) { throw "WAV fixture too small: $($bytes.Length) bytes" }
    $riff = [System.Text.Encoding]::ASCII.GetString($bytes, 0, 4)
    $wave = [System.Text.Encoding]::ASCII.GetString($bytes, 8, 4)
    $fmt  = [System.Text.Encoding]::ASCII.GetString($bytes, 12, 4)
    $data = [System.Text.Encoding]::ASCII.GetString($bytes, 36, 4)
    if ($riff -ne 'RIFF' -or $wave -ne 'WAVE' -or $fmt -ne 'fmt ' -or $data -ne 'data') {
        throw "Invalid RIFF/WAVE header in $wavPath ($riff/$wave/$fmt/$data)"
    }
    $audioFormat   = [BitConverter]::ToUInt16($bytes, 20)
    $channels      = [BitConverter]::ToUInt16($bytes, 22)
    $sampleRate    = [BitConverter]::ToUInt32($bytes, 24)
    $bitsPerSample = [BitConverter]::ToUInt16($bytes, 34)
    $dataSize      = [BitConverter]::ToUInt32($bytes, 40)
    if ($audioFormat -ne 1 -or $channels -ne 1 -or $sampleRate -ne 16000 -or $bitsPerSample -ne 16 -or $dataSize -ne ($bytes.Length - 44)) {
        throw "Unexpected WAV PCM parameters in $wavPath (fmt=$audioFormat ch=$channels sr=$sampleRate bps=$bitsPerSample data=$dataSize)"
    }
    Write-Host "[FIXTURE OK] $wavPath ($($bytes.Length) bytes, 16kHz 16-bit mono PCM)"

    $jsonPath = Join-Path $FixturesDir 'legacy-schema13-backup.json'
    if (-not (Test-Path $jsonPath)) { throw "Missing JSON fixture: $jsonPath" }
    $jsonObj = (Get-Content -Path $jsonPath -Raw -Encoding UTF8) | ConvertFrom-Json
    if ($jsonObj.app -ne 'yiqi' -or [int]$jsonObj.format -ne 1 -or [int]$jsonObj.schema -ne 13) {
        throw "Invalid legacy backup metadata in $jsonPath"
    }
    Write-Host "[FIXTURE OK] $jsonPath (app=yiqi, format=1, schema=13)"

    $zipPath = Join-Path $FixturesDir 'legacy-schema13-backup.zip'
    if (-not (Test-Path $zipPath)) { throw "Missing ZIP fixture: $zipPath" }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($zipPath)
    try {
        $entries = @($zip.Entries | ForEach-Object { $_.FullName })
        if (-not ($entries -contains 'data.json') -or -not ($entries -contains 'media/sample-16k-mono.wav')) {
            throw "ZIP fixture missing expected entries: $zipPath"
        }
    } finally {
        $zip.Dispose()
    }
    Write-Host "[FIXTURE OK] $zipPath (entries: data.json, media/sample-16k-mono.wav)"
}

function Get-FreeTcpPort {
    $listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, 0)
    $listener.Start()
    try {
        return ([System.Net.IPEndPoint]$listener.LocalEndpoint).Port
    } finally {
        $listener.Stop()
    }
}

function Wait-HttpReady {
    param(
        [string]$Url,
        [int]$TimeoutSeconds = 30
    )
    Add-Type -AssemblyName System.Net.Http
    $client = New-Object System.Net.Http.HttpClient
    $client.Timeout = [TimeSpan]::FromSeconds(2)
    try {
        $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
        while ([DateTime]::UtcNow -lt $deadline) {
            try {
                $resp = $client.GetAsync($Url).Result
                $resp.Dispose()
                return $true
            } catch {
                Start-Sleep -Milliseconds 300
            }
        }
        return $false
    } finally {
        $client.Dispose()
    }
}

if ($ValidateOnly) {
    Write-Host '=== E2E ValidateOnly Mode ==='
    Write-Host "RepoRoot: $RepoRoot"
    Write-Host "Tier: $Tier | Mode: $Mode"
    Test-Ps1AstAll -RootDir $PSScriptRoot
    Test-FixturesIntegrity -FixturesDir (Join-Path $PSScriptRoot 'fixtures')

    $filter = Get-SharedTestsFilter -SelectedTier $Tier
    $offlineFlag = if ($Offline) { ' --offline' } else { '' }
    $sharedPlan = if ($Mode -eq 'shared' -or $Mode -eq 'all') { "ACTIVE -> :shared:jvmTest$offlineFlag --tests `"$filter`"" } else { 'skipped by -Mode' }
    $serverPlan = if ($Mode -eq 'server' -or $Mode -eq 'all') { "ACTIVE -> e2e/server-e2e.ps1 -Tier $Tier" } else { 'skipped by -Mode' }
    $artifactsPlan = if ($Mode -eq 'artifacts' -or $Mode -eq 'all') { "ACTIVE -> e2e/artifacts-e2e.ps1 -Tier $Tier" } else { 'skipped by -Mode' }
    Write-Host ''
    Write-Host '=== Planned Test Matrix ==='
    Write-Host "1. shared    : $sharedPlan"
    Write-Host "2. server    : $serverPlan"
    Write-Host "3. artifacts : $artifactsPlan"
    Write-Host ''
    Write-Host 'ValidateOnly succeeded (no unbuilt targets faked).'
    exit 0
}

$hasFailure = $false

if (($Mode -eq 'shared' -or $Mode -eq 'all') -and (-not $SkipGradle)) {
    if ([string]::IsNullOrWhiteSpace($GradleCmd) -or -not (Test-Path $GradleCmd)) {
        [Console]::Error.WriteLine("ERROR: Gradle executable not found. Ensure gradlew.bat exists or set GRADLE_BIN / PATH.")
        exit 1
    }
    $filter = Get-SharedTestsFilter -SelectedTier $Tier
    $gradleArgs = @('-p', $RepoRoot, ':shared:jvmTest', '--tests', $filter)
    if ($Offline) {
        $gradleArgs += '--offline'
    }
    Write-Host "=== Running :shared:jvmTest $($gradleArgs -join ' ') ==="
    & $GradleCmd @gradleArgs
    if ($LASTEXITCODE -ne 0) {
        $hasFailure = $true
        [Console]::Error.WriteLine("ERROR: :shared:jvmTest failed with exit code $LASTEXITCODE")
    }
}

if ($Mode -eq 'server' -or $Mode -eq 'all') {
    Write-Host "=== Running Group 7 :server HTTP E2E (Tier=$Tier) ==="
    $effectiveUrl = $ServerUrl
    $spawnedProc = $null
    $tempDataDir = $null

    try {
        if ([string]::IsNullOrWhiteSpace($effectiveUrl)) {
            $serverBatCandidates = @(
                (Join-Path $RepoRoot 'server\build\install\yiqi-sync\bin\yiqi-sync.bat'),
                (Join-Path $RepoRoot 'server\build\install\server\bin\server.bat')
            )
            $serverBat = $serverBatCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
            if ($null -eq $serverBat) {
                $hasFailure = $true
                [Console]::Error.WriteLine("ERROR: -ServerUrl was not provided and :server distribution is not built yet (checked $($serverBatCandidates -join ', ')).")
            } else {
                $port = Get-FreeTcpPort
                $tempDataDir = Join-Path $PSScriptRoot (".tmp-server-" + [Guid]::NewGuid().ToString('N').Substring(0, 8))
                $mediaDir = Join-Path $tempDataDir 'media'
                $dbPath = Join-Path $tempDataDir 'yiqi-server.db'
                New-Item -ItemType Directory -Path $mediaDir -Force | Out-Null

                $psi = New-Object System.Diagnostics.ProcessStartInfo
                # Keep the actual JVM handle. Killing a batch wrapper can orphan
                # the server and leave its SQLite file and output pipe open.
                $libDir = Join-Path (Split-Path -Parent (Split-Path -Parent $serverBat)) 'lib'
                $psi.FileName = if ($JavaHomePath) { Join-Path $JavaHomePath 'bin/java.exe' } else { 'java.exe' }
                $psi.Arguments = '-classpath "' + (Join-Path $libDir '*') + '" io.github.wufei.yiqi.server.MainKt'
                $psi.WorkingDirectory = $RepoRoot
                $psi.UseShellExecute = $false
                $psi.CreateNoWindow = $true
                if (-not [string]::IsNullOrWhiteSpace($JavaHomePath)) {
                    $psi.EnvironmentVariables['JAVA_HOME'] = $JavaHomePath
                }
                $psi.EnvironmentVariables['YIQI_HOST'] = '127.0.0.1'
                $psi.EnvironmentVariables['YIQI_SERVER_PORT'] = "$port"
                $psi.EnvironmentVariables['YIQI_PORT'] = "$port"
                $psi.EnvironmentVariables['PORT'] = "$port"
                $psi.EnvironmentVariables['YIQI_DB_PATH'] = $dbPath
                $psi.EnvironmentVariables['YIQI_MEDIA_DIR'] = $mediaDir
                $psi.EnvironmentVariables['YIQI_DATA_DIR'] = $tempDataDir

                $spawnedProc = [System.Diagnostics.Process]::Start($psi)
                $effectiveUrl = "http://127.0.0.1:$port"
                if (-not (Wait-HttpReady -Url "$effectiveUrl/api/v1/auth/devices" -TimeoutSeconds 30)) {
                    throw "Spawned :server failed to become ready at $effectiveUrl within 30s."
                }
            }
        }

        if (-not [string]::IsNullOrWhiteSpace($effectiveUrl)) {
            & (Join-Path $PSScriptRoot 'server-e2e.ps1') -ServerUrl $effectiveUrl -Tier $Tier
            if ($LASTEXITCODE -ne 0) {
                $hasFailure = $true
                [Console]::Error.WriteLine("ERROR: server-e2e.ps1 failed with exit code $LASTEXITCODE")
            }
        }
    } finally {
        if ($null -ne $spawnedProc) {
            try {
                if (-not $spawnedProc.HasExited) {
                    $spawnedProc.Kill()
                    if (-not $spawnedProc.WaitForExit(10000)) { throw 'Temporary server did not exit' }
                }
            } finally {
                $spawnedProc.Dispose()
            }
        }
        if ($null -ne $tempDataDir -and (Test-Path $tempDataDir)) {
            $dir = Get-Item -LiteralPath $tempDataDir -Force -ErrorAction Stop
            if ($dir.Parent.FullName -ne $PSScriptRoot -or $dir.Name -notmatch '^\.tmp-server-[a-f0-9]{8}$' -or
                ($dir.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
                throw 'Unexpected temporary server path'
            }
            Remove-Item -LiteralPath $dir.FullName -Recurse -Force -ErrorAction Stop
        }
    }
}

if ($Mode -eq 'artifacts' -or $Mode -eq 'all') {
    Write-Host "=== Running Group 8 Artifacts E2E (Tier=$Tier) ==="
    & (Join-Path $PSScriptRoot 'artifacts-e2e.ps1') -Tier $Tier -RepoRoot $RepoRoot
    if ($LASTEXITCODE -ne 0) {
        $hasFailure = $true
        [Console]::Error.WriteLine("ERROR: artifacts-e2e.ps1 failed with exit code $LASTEXITCODE")
    }
}

if ($hasFailure) {
    exit 1
}
exit 0
