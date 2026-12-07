[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    $demo = Get-Content tmp/c3-13/services.json -Raw | ConvertFrom-Json
    if ($demo.frontend -ne 'http://127.0.0.1:5175' -or $demo.backend -ne 'http://127.0.0.1:8085' -or
        $demo.container -ne 'cardioview-c3-13-postgres-demo' -or $demo.database -ne 'cardioview_demo_c3_13' -or
        (& docker port $demo.container 5432/tcp) -ne '127.0.0.1:55439') {
        throw 'Le serveur de demonstration isole C3-13 est requis.'
    }
    if (-not (Get-NetTCPConnection -State Listen -LocalAddress 127.0.0.1 -LocalPort 5175 -OwningProcess $demo.vitePid) -or
        -not (Get-NetTCPConnection -State Listen -LocalAddress 127.0.0.1 -LocalPort 8085 -OwningProcess $demo.backendPid)) {
        throw 'Les processus de demonstration ne correspondent pas au releve.'
    }
    $accounts = foreach ($login in @('demo-operateur', 'demo-responsable')) {
        $credential = Import-Clixml -LiteralPath "tmp/auth-c3-15/$login.credential.xml"
        if ($credential.UserName -ne $login) { throw 'Compte local inattendu.' }
        @{ login=$login; password=$credential.GetNetworkCredential().Password }
    }
    # Pas de mot de passe dans les arguments, journaux ou preuves.
    $accounts | ConvertTo-Json -Compress -AsArray | node scripts/test_seances_react_http.mjs
    if ($LASTEXITCODE -ne 0) { throw 'Verification HTTP C3-13 en echec.' }
} finally {
    $accounts = $null
    $credential = $null
    Pop-Location
}
