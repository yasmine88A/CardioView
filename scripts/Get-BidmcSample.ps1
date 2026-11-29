[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$datasetRoot = Join-Path $projectRoot 'data/physionet/bidmc/1.0.0'
$sourceRoot = 'https://physionet.org/files/bidmc/1.0.0'
$relativeCsv = 'bidmc_csv/bidmc_01_Numerics.csv'
New-Item -ItemType Directory -Force -Path (Join-Path $datasetRoot 'bidmc_csv') | Out-Null

function Save-ReferenceFile {
    param([string]$Name)
    $destination = Join-Path $datasetRoot $Name
    if (-not (Test-Path -LiteralPath $destination)) {
        $temporaryFile = "$destination.$([Guid]::NewGuid().ToString('N')).part"
        try {
            Invoke-WebRequest -UseBasicParsing -Uri "$sourceRoot/$Name" -OutFile $temporaryFile -TimeoutSec 60
            Move-Item -LiteralPath $temporaryFile -Destination $destination
        } finally {
            if (Test-Path -LiteralPath $temporaryFile) { Remove-Item -LiteralPath $temporaryFile }
        }
    }
    return $destination
}

$checksumFile = Save-ReferenceFile 'SHA256SUMS.txt'
$null = Save-ReferenceFile 'LICENSE'
$checksumPattern = '^([a-fA-F0-9]{64})\s+\*?(?:\./)?bidmc_csv/bidmc_01_Numerics\.csv$'
$checksumMatches = @(Get-Content -LiteralPath $checksumFile | Where-Object { $_ -match $checksumPattern })
if ($checksumMatches.Count -ne 1) { throw 'Empreinte officielle CSV absente ou ambiguë dans SHA256SUMS.txt.' }
$null = $checksumMatches[0] -match $checksumPattern
$expectedHash = $Matches[1].ToLowerInvariant()
$csvFile = Join-Path $datasetRoot $relativeCsv

if (-not (Test-Path -LiteralPath $csvFile)) {
    $temporaryCsv = "$csvFile.$([Guid]::NewGuid().ToString('N')).part"
    try {
        Invoke-WebRequest -UseBasicParsing -Uri "$sourceRoot/$relativeCsv" -OutFile $temporaryCsv -TimeoutSec 60
        $downloadedHash = (Get-FileHash -LiteralPath $temporaryCsv -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($downloadedHash -ne $expectedHash) { throw 'Le téléchargement ne correspond pas au SHA-256 officiel.' }
        Move-Item -LiteralPath $temporaryCsv -Destination $csvFile
    } finally {
        if (Test-Path -LiteralPath $temporaryCsv) { Remove-Item -LiteralPath $temporaryCsv }
    }
}

$actualHash = (Get-FileHash -LiteralPath $csvFile -Algorithm SHA256).Hash.ToLowerInvariant()
if ($actualHash -ne $expectedHash) {
    throw 'Le CSV local diffère du fichier officiel. Il est conservé sans modification ; audit à arrêter.'
}
Write-Host 'Fichier BIDMC 01 disponible ; SHA-256 officiel vérifié.'
Write-Host "Chemin : $csvFile"
Write-Host "SHA-256 : $actualHash"
Write-Host 'Licence et empreintes conservées dans le répertoire local du dataset (ignoré par Git).'
