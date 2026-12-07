[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$CsvPath,
    [Parameter(Mandatory = $true)][string]$OutputPath,
    [string]$SourceReference = 'CSV local'
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$sourcePath = (Resolve-Path -LiteralPath $CsvPath).Path
$receiptPath = [IO.Path]::GetFullPath($OutputPath)
Push-Location $projectRoot
try {
    . (Join-Path $PSScriptRoot 'Use-Java21.ps1')
    & mvn -B -q -pl backend -am package dependency:build-classpath '-Dmaven.test.skip=true' '-Dmdep.outputFile=target/csv-validation-classpath.txt'
    if ($LASTEXITCODE -ne 0) { throw 'La préparation Maven a échoué.' }
    $dependencies = [IO.File]::ReadAllText((Join-Path $projectRoot 'backend/target/csv-validation-classpath.txt')).Trim()
    $classPath = (Join-Path $projectRoot 'backend/target/classes') + [IO.Path]::PathSeparator + $dependencies
    & java '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -cp $classPath ma.emsi.cardioview.tools.CsvImportCli $sourcePath $receiptPath $SourceReference
    $importExitCode = $LASTEXITCODE
} finally {
    Pop-Location
}
exit $importExitCode
