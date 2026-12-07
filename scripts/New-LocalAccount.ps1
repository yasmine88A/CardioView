[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Login,
    [Parameter(Mandatory = $true)][string]$Nom,
    [Parameter(Mandatory = $true)]
    [ValidateSet('RESPONSABLE_DONNEES', 'OPERATEUR_SUIVI')][string[]]$Roles,
    [Security.SecureString]$Password
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
if (-not $Password) { $Password = Read-Host 'Mot de passe (12 caractères minimum, 72 octets UTF-8 maximum)' -AsSecureString }
Push-Location $projectRoot
try {
    . (Join-Path $PSScriptRoot 'Use-Java21.ps1')
    & mvn -B -q -pl backend -am package dependency:build-classpath '-Dmaven.test.skip=true' '-Dmdep.outputFile=target/account-classpath.txt'
    if ($LASTEXITCODE -ne 0) { throw 'La préparation Maven a échoué.' }
    $dependencies = [IO.File]::ReadAllText((Join-Path $projectRoot 'backend/target/account-classpath.txt')).Trim()
    $classPath = (Join-Path $projectRoot 'backend/target/classes') + [IO.Path]::PathSeparator + $dependencies
    $processInfo = [Diagnostics.ProcessStartInfo]::new()
    $processInfo.FileName = Join-Path $env:JAVA_HOME 'bin/java.exe'
    $processInfo.WorkingDirectory = $projectRoot
    $processInfo.UseShellExecute = $false
    $processInfo.CreateNoWindow = $true
    $processInfo.RedirectStandardInput = $true
    $processInfo.StandardInputEncoding = [Text.UTF8Encoding]::new($false)
    foreach ($argument in @('-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8', '-cp', $classPath,
        'ma.emsi.cardioview.tools.AccountCli', $Login, $Nom, ($Roles -join ','))) {
        $processInfo.ArgumentList.Add($argument)
    }
    $process = [Diagnostics.Process]::Start($processInfo)
    try {
        # Le secret ne figure jamais dans les arguments du processus ou dans un fichier.
        $credential = [PSCredential]::new($Login, $Password)
        $process.StandardInput.WriteLine($credential.GetNetworkCredential().Password)
        $process.StandardInput.Close()
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) { throw 'Création du compte refusée.' }
    } finally { $process.Dispose() }
} finally { Pop-Location }
