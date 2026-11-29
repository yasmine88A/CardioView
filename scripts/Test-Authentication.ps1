[CmdletBinding()]
param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [string]$OutputPath = 'docs/security/c3-15-http-checks.json'
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$results = [Collections.Generic.List[object]]::new()
function Assert-Status($Response, [int]$Expected) {
    if ([int]$Response.StatusCode -ne $Expected) { throw "Statut HTTP inattendu : $($Response.StatusCode), attendu $Expected." }
}
foreach ($login in @('demo-responsable', 'demo-operateur')) {
    $credential = Import-Clixml -LiteralPath (Join-Path $projectRoot "tmp/auth-c3-15/$login.credential.xml")
    $response = Invoke-WebRequest "$BaseUrl/auth/me" -SkipHttpErrorCheck -TimeoutSec 10
    Assert-Status $response 401
    $response = Invoke-WebRequest "$BaseUrl/auth/csrf" -SessionVariable cardioSession -SkipHttpErrorCheck -TimeoutSec 10
    Assert-Status $response 200
    $csrf = $response.Content | ConvertFrom-Json
    $headers = @{ $csrf.headerName = $csrf.token }
    $oldId = $cardioSession.Cookies.GetCookies([Uri]$BaseUrl)['JSESSIONID'].Value
    $cookieHeader = $response.Headers['Set-Cookie'] -join ';'
    if ($cookieHeader -notmatch 'HttpOnly' -or $cookieHeader -notmatch 'SameSite=Lax') { throw 'Attributs du cookie de session incorrects.' }
    $body = @{ login = $credential.UserName; password = $credential.GetNetworkCredential().Password }
    $response = Invoke-WebRequest "$BaseUrl/auth/login" -Method Post -Body $body -WebSession $cardioSession -SkipHttpErrorCheck -TimeoutSec 10
    Assert-Status $response 403
    $response = Invoke-WebRequest "$BaseUrl/auth/login" -Method Post -Body $body -Headers $headers -WebSession $cardioSession -SkipHttpErrorCheck -TimeoutSec 10
    Assert-Status $response 200
    $body = $null
    $profile = $response.Content | ConvertFrom-Json
    $expectedRole = if ($login -eq 'demo-responsable') { 'RESPONSABLE_DONNEES' } else { 'OPERATEUR_SUIVI' }
    if ($profile.login -ne $login -or $profile.roles.Count -ne 1 -or $profile.roles[0] -ne $expectedRole) { throw 'Profil ou rôle inattendu.' }
    if ($profile.PSObject.Properties.Name -contains 'passwordHash' -or $profile.PSObject.Properties.Name -contains 'password') { throw 'Secret exposé dans le profil.' }
    $newId = $cardioSession.Cookies.GetCookies([Uri]$BaseUrl)['JSESSIONID'].Value
    if ($newId -eq $oldId) { throw 'Identifiant de session non renouvelé.' }
    $response = Invoke-WebRequest "$BaseUrl/auth/logout" -Method Post -Headers $headers -WebSession $cardioSession -SkipHttpErrorCheck -TimeoutSec 10
    Assert-Status $response 403
    $response = Invoke-WebRequest "$BaseUrl/auth/me" -WebSession $cardioSession -SkipHttpErrorCheck -TimeoutSec 10
    Assert-Status $response 200
    $response = Invoke-WebRequest "$BaseUrl/seances/1/bilan-import" -WebSession $cardioSession -SkipHttpErrorCheck -TimeoutSec 10
    Assert-Status $response 403
    $response = Invoke-WebRequest "$BaseUrl/auth/csrf" -WebSession $cardioSession -SkipHttpErrorCheck -TimeoutSec 10
    $csrf = $response.Content | ConvertFrom-Json
    $headers = @{ $csrf.headerName = $csrf.token }
    $oldCookieSession = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $oldCookieSession.Cookies.Add([Uri]$BaseUrl, [Net.Cookie]::new('JSESSIONID', $newId, '/'))
    $response = Invoke-WebRequest "$BaseUrl/auth/logout" -Method Post -Headers $headers -WebSession $cardioSession -SkipHttpErrorCheck -TimeoutSec 10
    Assert-Status $response 204
    $response = Invoke-WebRequest "$BaseUrl/auth/me" -WebSession $oldCookieSession -SkipHttpErrorCheck -TimeoutSec 10
    Assert-Status $response 401
    $response = Invoke-WebRequest "$BaseUrl/auth/csrf" -SessionVariable failedSession -SkipHttpErrorCheck -TimeoutSec 10
    $csrf = $response.Content | ConvertFrom-Json
    $headers = @{ $csrf.headerName = $csrf.token }
    $response = Invoke-WebRequest "$BaseUrl/auth/login" -Method Post -Headers $headers -WebSession $failedSession -SkipHttpErrorCheck -TimeoutSec 10 -Body @{
        login = $login; password = 'Mot-de-passe-incorrect-de-test!'
    }
    Assert-Status $response 401
    $results.Add([ordered]@{ login = $login; role = $expectedRole; validLogin = 200; invalidLogin = 401;
        anonymousProfile = 401; missingCsrf = 403; previousCsrfAfterLogin = 403; otherOwnerBilan = 403;
        logout = 204; oldSessionAfterLogout = 401; sessionIdRotated = $true; httpOnly = $true; sameSiteLax = $true })
}
$destination = if ([IO.Path]::IsPathRooted($OutputPath)) { $OutputPath } else { Join-Path $projectRoot $OutputPath }
$null = New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force
$results | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $destination -Encoding utf8
Write-Host "Vérifications HTTP réussies pour les deux rôles. Résultats sans secrets : $destination"
