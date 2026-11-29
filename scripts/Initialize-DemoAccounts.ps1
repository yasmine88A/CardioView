[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
if (-not $IsWindows) { throw 'Ce script conserve les secrets avec DPAPI Windows ; utilisez New-LocalAccount.ps1 sur un autre système.' }
$projectRoot = Split-Path -Parent $PSScriptRoot
$secretDirectory = Join-Path $projectRoot 'tmp/auth-c3-15'
$null = New-Item -ItemType Directory -Path $secretDirectory -Force
$accounts = @(
    @{ Login = 'demo-responsable'; Nom = 'Responsable des données — démonstration'; Roles = @('RESPONSABLE_DONNEES') },
    @{ Login = 'demo-operateur'; Nom = 'Opérateur de suivi — démonstration'; Roles = @('OPERATEUR_SUIVI') }
)
foreach ($account in $accounts) {
    $credentialFile = Join-Path $secretDirectory ($account.Login + '.credential.xml')
    if (Test-Path -LiteralPath $credentialFile) {
        Write-Host "Secret local déjà conservé pour $($account.Login) ; compte non modifié."
        continue
    }
    $generated = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $securePassword = ConvertTo-SecureString -String $generated -AsPlainText -Force
    $generated = $null
    & (Join-Path $PSScriptRoot 'New-LocalAccount.ps1') -Login $account.Login -Nom $account.Nom -Roles $account.Roles -Password $securePassword
    [PSCredential]::new($account.Login, $securePassword) | Export-Clixml -LiteralPath $credentialFile
    Write-Host "Secret chiffré par Windows, hors Git : $credentialFile"
}
