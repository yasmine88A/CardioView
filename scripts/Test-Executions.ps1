[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$previous = @{}
foreach ($key in @('POSTGRES_PASSWORD','POSTGRES_HOST','POSTGRES_USER','TEST_POSTGRES_PORT',
        'SPRING_FLYWAY_PASSWORD','JAVA_HOME','PATH')) {
    $previous[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
}
$legacyProject = 'cardioview-c319-regression-' + [Guid]::NewGuid().ToString('N').Substring(0, 10)
$legacyCreated = $false
Push-Location $repo
try {
    if (-not (Test-Path -LiteralPath '.env')) { throw 'Configuration locale .env requise.' }
    foreach ($line in Get-Content -LiteralPath '.env' -Encoding UTF8) {
        if ($line -match '^POSTGRES_PASSWORD=(.*)$') { $env:POSTGRES_PASSWORD = $Matches[1] }
    }
    if (-not $env:POSTGRES_PASSWORD) { throw 'POSTGRES_PASSWORD absent.' }
    $env:POSTGRES_HOST = '127.0.0.1'
    $env:POSTGRES_USER = 'cardioview'
    $env:TEST_POSTGRES_PORT = '55436'
    $env:SPRING_FLYWAY_PASSWORD = $env:POSTGRES_PASSWORD
    . ./scripts/Use-Java21.ps1
    & docker compose --env-file .env -f tests/c3-18/docker-compose.yml up -d --wait postgres
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL C3-18 indisponible sur 55435.' }
    & docker compose --env-file .env -f tests/c3-19/docker-compose.yml up -d --wait postgres
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL C3-19 indisponible sur 55437.' }
    # Projet unique et tmpfs : aucun volume ou compte de demonstration reutilise.
    $legacyCreated = $true
    & docker compose --env-file .env -p $legacyProject -f tests/c3-19/docker-compose.yml --profile legacy up -d --wait postgres-legacy
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL de regression jetable indisponible sur 55436.' }
    $legacyUrl = 'jdbc:postgresql://127.0.0.1:55436/cardioview_test_c3_07'
    $mavenArguments = @('-B','-o','-pl','backend','-am','test',
        '-Dcardioview.integration=true','-Dcardioview.c318.integration=true','-Dcardioview.c319.integration=true',
        "-Dspring.datasource.url=$legacyUrl",'-Dspring.datasource.username=cardioview',
        "-Dspring.flyway.url=$legacyUrl",'-Dspring.flyway.user=cardioview')
    $sample = Join-Path $repo 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv'
    if (Test-Path -LiteralPath $sample) { $mavenArguments += "-Dcardioview.csv=$sample" }
    & mvn @mavenArguments
    if ($LASTEXITCODE -ne 0) { throw 'Echec des tests C3-19.' }
} finally {
    if ($legacyCreated) {
        # Retirer uniquement le service jetable de ce projet unique, jamais 55432/55434.
        & docker compose --env-file .env -p $legacyProject -f tests/c3-19/docker-compose.yml --profile legacy rm --stop --force postgres-legacy
    }
    foreach ($key in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($key, $previous[$key], 'Process')
    }
    Pop-Location
}
