[CmdletBinding()]
param(
    [string]$RepoRoot = '',
    [switch]$SelfTest
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
    $RepoRoot = Split-Path -Parent $scriptDir
}

$py = $env:PYTHON
if ([string]::IsNullOrWhiteSpace($py)) {
    $pyCmd = Get-Command python -ErrorAction SilentlyContinue
    if ($null -eq $pyCmd) { $pyCmd = Get-Command python3 -ErrorAction SilentlyContinue }
    if ($null -eq $pyCmd) {
        [Console]::Error.WriteLine("yaml-check ERROR: Python 3 not found (set PYTHON or install python3).")
        exit 1
    }
    $py = $pyCmd.Source
}

$script = Join-Path $PSScriptRoot 'yaml_check.py'
$argsList = @($script, '--root', $RepoRoot)
if ($SelfTest) { $argsList += '--self-test' }
& $py @argsList
exit $LASTEXITCODE
