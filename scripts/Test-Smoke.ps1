[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'

function Assert-JsonHealth {
    param([string]$Label, [string]$Url)
    $body = Invoke-RestMethod -Uri $Url -TimeoutSec 10
    if ($body.status -ne 'UP') { throw "$Label : statut inattendu" }
    Write-Host "OK - $Label"
    return $body
}

$null = Assert-JsonHealth 'Backend et PostgreSQL' 'http://127.0.0.1:8080/actuator/health'
$null = Assert-JsonHealth 'IoT indépendant' 'http://127.0.0.1:8081/actuator/health'
$analysis = Assert-JsonHealth 'FastAPI' 'http://127.0.0.1:8000/health'
if ($analysis.modelsReady -isnot [bool]) { throw 'La disponibilité des modèles FastAPI doit être un booléen.' }
$null = Assert-JsonHealth 'Proxy React vers backend' 'http://127.0.0.1:5173/api/actuator/health'
$page = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:5173' -TimeoutSec 10
if ($page.StatusCode -ne 200 -or $page.Content -notmatch 'CardioView') {
    throw 'La page React ne répond pas correctement.'
}
Write-Host 'OK - Page React HTTP 200'

$blockedStatus = 0
try {
    $response = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8080/seances' -TimeoutSec 10
    $blockedStatus = [int]$response.StatusCode
} catch {
    if ($null -ne $_.Exception.Response) {
        $blockedStatus = [int]$_.Exception.Response.StatusCode
    } else { throw }
}
if ($blockedStatus -ne 401) { throw "Route protégée : HTTP $blockedStatus au lieu de 401" }
Write-Host 'OK - Route métier fermée (HTTP 401)'
