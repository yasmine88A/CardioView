[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $projectRoot '.env'
if (Test-Path -LiteralPath $envFile) {
    Write-Host '.env existe déjà : fichier conservé.'
    return
}
$randomBytes = New-Object byte[] 32
$generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $generator.GetBytes($randomBytes) } finally { $generator.Dispose() }
$localPassword = [BitConverter]::ToString($randomBytes).Replace('-', '').ToLowerInvariant()
$template = [IO.File]::ReadAllText((Join-Path $projectRoot '.env.example'))
$content = $template.Replace('POSTGRES_PASSWORD=', "POSTGRES_PASSWORD=$localPassword")
[IO.File]::WriteAllText($envFile, $content, (New-Object System.Text.UTF8Encoding($false)))
Write-Host '.env créé avec un mot de passe PostgreSQL local aléatoire (non affiché).'
