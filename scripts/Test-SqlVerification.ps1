[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$previousJava = $env:JAVA_HOME
$previousPath = $env:PATH
Push-Location $repo
try {
    . ./scripts/Use-Java21.ps1
    & python ./scripts/test_sql_verification.py
    if ($LASTEXITCODE -ne 0) { throw 'Echec des verifications C3-20. Consulter tmp/c3-20.' }
} finally {
    $env:JAVA_HOME = $previousJava
    $env:PATH = $previousPath
    Pop-Location
}
