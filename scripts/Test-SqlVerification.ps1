[CmdletBinding()]
param([switch]$IncludeRest, [switch]$IncludePilotage, [switch]$IncludeIotSmoke)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$previousJava = $env:JAVA_HOME
$previousPath = $env:PATH
Push-Location $repo
try {
    . ./scripts/Use-Java21.ps1
    $runnerArguments = @('./scripts/test_sql_verification.py')
    if ($IncludeRest) { $runnerArguments += '--rest' }
    if ($IncludePilotage) { $runnerArguments += '--pilotage' }
    if ($IncludeIotSmoke) { $runnerArguments += '--iot-smoke' }
    & python @runnerArguments
    if ($LASTEXITCODE -ne 0) { throw 'Echec des verifications SQL. Consulter tmp/c3-20.' }
} finally {
    $env:JAVA_HOME = $previousJava
    $env:PATH = $previousPath
    Pop-Location
}
