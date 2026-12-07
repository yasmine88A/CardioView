[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
Push-Location $repo
$previousPassword = $env:POSTGRES_PASSWORD
try {
    if (-not (Test-Path -LiteralPath '.env')) { throw 'Creer le .env local depuis .env.example.' }
    # Ne pas afficher la configuration ni la passer en argument de ligne de commande.
    foreach ($line in Get-Content -LiteralPath '.env' -Encoding UTF8) {
        if ($line -match '^POSTGRES_PASSWORD=(.*)$') { $env:POSTGRES_PASSWORD = $Matches[1] }
    }
    if (-not $env:POSTGRES_PASSWORD) { throw 'POSTGRES_PASSWORD absent de .env.' }
    . ./scripts/Use-Java21.ps1
    & docker compose --env-file .env -f tests/c3-18/docker-compose.yml up -d --wait
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL C3-18 indisponible.' }
    # Les anciennes suites destructives restent desactivees : pas de cardioview.integration=true.
    $mavenArguments = @('-pl', 'backend', '-am', 'test', '-Dcardioview.c318.integration=true', '-Dcardioview.integration=false')
    $sample = Join-Path $repo 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv'
    if (Test-Path -LiteralPath $sample) { $mavenArguments += "-Dcardioview.csv=$sample" }
    & mvn @mavenArguments
    if ($LASTEXITCODE -ne 0) { throw 'Echec des tests C3-18.' }
} finally {
    $env:POSTGRES_PASSWORD = $previousPassword
    Pop-Location
}
# Le conteneur et ses volumes restent disponibles ; aucune suppression de donnees.
