[CmdletBinding()]
param([string]$BaseUrl = 'http://localhost:5174')
$ErrorActionPreference = 'Stop'
$cardioRoot = Split-Path -Parent $PSScriptRoot
Push-Location $cardioRoot
try {
    $cardioIds = Get-Content -LiteralPath 'tmp/c3-08b/test-accounts-public.json' -Raw | ConvertFrom-Json
    $cardioAccounts = foreach ($cardioLogin in @('demo-responsable', 'demo-operateur')) {
        $cardioCredential = Import-Clixml -LiteralPath "tmp/auth-c3-15/$cardioLogin.credential.xml"
        $cardioId = ($cardioIds | Where-Object login -eq $cardioLogin).id
        if (!$cardioId -or $cardioId -lt 10000) { throw 'Identite isolee non configuree.' }
        [ordered]@{ login = $cardioCredential.UserName; password = $cardioCredential.GetNetworkCredential().Password;
            expectedId = $cardioId; role = if ($cardioLogin -eq 'demo-responsable') { 'RESPONSABLE_DONNEES' } else { 'OPERATEUR_SUIVI' } }
    }
    # Les secrets transitent uniquement par stdin, jamais par un argument ou un fichier.
    $cardioPayload = [ordered]@{ baseUrl = $BaseUrl; accounts = @($cardioAccounts) } | ConvertTo-Json -Depth 5 -Compress
    $cardioPayload | node scripts/test_react_import_http.mjs tmp/c3-08b/react-http-checks.json
    if ($LASTEXITCODE -ne 0) { throw 'Controle HTTP de test en echec.' }
} finally {
    $cardioPayload = $null; $cardioAccounts = $null; $cardioCredential = $null
    Pop-Location
}
