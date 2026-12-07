[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$CsvPath,
    [string]$OutputPath
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$sourcePath = (Resolve-Path -LiteralPath $CsvPath).Path
$reportPath = if ($OutputPath) { [IO.Path]::GetFullPath($OutputPath) } else { $null }

# Le classpath est préparé avec les dépendances Maven déclarées ; aucun serveur lancé.
Push-Location $projectRoot
try {
    . (Join-Path $PSScriptRoot 'Use-Java21.ps1')
    & mvn -B -q -pl backend -am package dependency:build-classpath '-Dmaven.test.skip=true' '-Dmdep.outputFile=target/csv-validation-classpath.txt'
    if ($LASTEXITCODE -ne 0) { throw 'La préparation Maven a échoué.' }
    $dependencies = [IO.File]::ReadAllText((Join-Path $projectRoot 'backend/target/csv-validation-classpath.txt')).Trim()
    $classPath = (Join-Path $projectRoot 'backend/target/classes') + [IO.Path]::PathSeparator + $dependencies
    $javaArguments = @('-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8',
        '-cp', $classPath, 'ma.emsi.cardioview.backend.csv.CsvValidationCli', $sourcePath)
    if ($reportPath) { $javaArguments += @('--output', $reportPath) }
    & java @javaArguments
    $validationExitCode = $LASTEXITCODE
} finally {
    Pop-Location
}
# 0 : fichier exploitable après examen des rejets ; 1 : bloqué ; 2 : erreur d'exécution.
exit $validationExitCode
