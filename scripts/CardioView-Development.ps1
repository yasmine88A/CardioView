#requires -Version 5.1
[CmdletBinding()]
param(
    [ValidateSet('Start','Stop')][string]$Action = 'Start',
    [string]$StateDirectory = (Join-Path $env:LOCALAPPDATA 'CardioView-Developpement'),
    [ValidateRange(1024,65535)][int]$PostgresPort = 55442,
    [ValidateRange(1024,65535)][int]$BackendPort = 18093,
    [ValidateRange(1024,65535)][int]$IotPort = 18094,
    [ValidateRange(1024,65535)][int]$FrontendPort = 5188,
    [ValidateRange(1024,65535)][int]$AnalysisPort = 18095,
    [switch]$NoBrowser,
    [switch]$Shortcut
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$root = Split-Path -Parent $PSScriptRoot
$state = [IO.Path]::GetFullPath($StateDirectory).TrimEnd('\')
$ports = @($PostgresPort, $BackendPort, $IotPort, $FrontendPort, $AnalysisPort)
if (@($ports | Select-Object -Unique).Count -ne $ports.Count -or
    @($ports | Where-Object { $_ -in 55432,55434,55439,55441,55444 }).Count -gt 0) {
    throw 'Choisissez des ports distincts, hors des ports réservés aux autres bases CardioView.'
}
if ($state -eq $root -or ($state.StartsWith($root + '\', [StringComparison]::OrdinalIgnoreCase) -and
    -not $state.StartsWith((Join-Path $root 'tmp') + '\', [StringComparison]::OrdinalIgnoreCase))) {
    throw 'Placez les fichiers privés hors du dépôt ou dans un sous-dossier de tmp.'
}
if ($Action -eq 'Stop' -and -not (Test-Path -LiteralPath $state)) { return }
$logDir = Join-Path $state 'logs'
$manifestPath = Join-Path $state 'services.json'
$docker = Get-Command docker.exe -CommandType Application | Select-Object -First 1 -ExpandProperty Source
$dockerArgs = @('--context','desktop-linux')
. (Join-Path $PSScriptRoot 'Use-Java21.ps1')
$java = (Get-Item -LiteralPath (Join-Path $env:JAVA_HOME 'bin\java.exe')).FullName
$node = Get-Command node.exe -CommandType Application | Select-Object -First 1 -ExpandProperty Source
$maven = Get-Command mvn.cmd -CommandType Application | Select-Object -First 1 -ExpandProperty Source
$npm = Get-Command npm.cmd -CommandType Application | Select-Object -First 1 -ExpandProperty Source
$runtime = Join-Path $state 'runtime'
$jar = Join-Path $runtime 'backend-0.1.0-SNAPSHOT.jar'
$iotJar = Join-Path $runtime 'iot-simulator-0.1.0-SNAPSHOT.jar'
$iotHealth = "http://127.0.0.1:$IotPort/actuator/health/iot"
$analysisDir = Join-Path $root 'analysis-service'
$analysisVenv = Join-Path $runtime 'analysis-venv'
$analysisPython = Join-Path $analysisVenv 'Scripts\python.exe'
$analysis = "http://127.0.0.1:$AnalysisPort"
$frontDir = Join-Path $root 'frontend'
$frontOutput = Join-Path $state 'frontend-dist'
$vite = Join-Path $frontDir 'node_modules\vite\bin\vite.js'
$front = "http://127.0.0.1:$FrontendPort"
$back = "http://127.0.0.1:$BackendPort"
$dbName = 'cardioview_test_dev_suivi'
$dbUser = 'cardioview'
$jdbc = 'jdbc:postgresql://127.0.0.1:{0}/{1}' -f $PostgresPort, $dbName
$specs = @{
    backend = @{ Port = $BackendPort; Path = $java; Marker = $jar; PortArg = "--server.port=$BackendPort" }
    iot = @{ Port = $IotPort; Path = $java; Marker = $iotJar; PortArg = "--server.port=$IotPort" }
    frontend = @{ Port = $FrontendPort; Path = $node; Marker = $vite; PortArg = "--port $FrontendPort" }
    analysis = @{ Port = $AnalysisPort; Path = $analysisPython; Marker = $analysisDir; PortArg = "--port $AnalysisPort" }
}

function Read-Manifest {
    if (-not (Test-Path -LiteralPath $manifestPath)) { return }
    $saved = Get-Content -Raw -LiteralPath $manifestPath | ConvertFrom-Json
    if ($saved.containerId -cnotmatch '^[a-f0-9]{64}$') { throw 'Manifest PostgreSQL de développement invalide.' }
    return $saved
}

function Get-OwnedDatabase($Manifest) {
    $raw = & $docker @dockerArgs inspect --format '{{json .}}' $Manifest.containerId
    if ($LASTEXITCODE -ne 0) { throw 'Le conteneur de développement enregistré est introuvable.' }
    $db = $raw | ConvertFrom-Json
    $binding = @($db.HostConfig.PortBindings.'5432/tcp')
    $volume = $db.Name.TrimStart('/') + '-pg18'
    $named = @($db.Mounts | Where-Object {
        $_.Type -eq 'volume' -and $_.Name -eq $volume -and $_.Destination -eq '/var/lib/postgresql'
    })
    if ($db.Id -cne $Manifest.containerId -or $db.Name -cnotmatch '^/cardioview-dev-suivi-[a-f0-9]+$' -or
        $db.Config.Labels.'app.cardioview.environment' -ne 'dev-suivi' -or
        $named.Count -ne 1 -or $db.HostConfig.Tmpfs -or $binding.Count -ne 1 -or
        $binding[0].HostIp -ne '127.0.0.1' -or [int]$binding[0].HostPort -ne $PostgresPort) {
        throw 'Le conteneur ne correspond pas au PostgreSQL de développement enregistré.'
    }
    return $db
}

function Read-PrivateSecret([string]$Name, [string]$Identity, [switch]$Create) {
    $path = Join-Path $state "$Name.credential.xml"
    if ($Create -and -not (Test-Path -LiteralPath $path)) {
        $bytes = [byte[]]::new(48)
        $random = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $random.GetBytes($bytes) } finally { $random.Dispose() }
        $generated = [Convert]::ToBase64String($bytes).Replace('+', '-').Replace('/', '_')
        [PSCredential]::new($Identity, (ConvertTo-SecureString -String $generated -AsPlainText -Force)) |
            Export-Clixml -LiteralPath $path
    }
    $credential = Import-Clixml -LiteralPath $path
    if ($credential -isnot [PSCredential] -or $credential.UserName -cne $Identity) {
        throw "Identifiant privé de développement invalide : $Name"
    }
    return $credential.GetNetworkCredential().Password
}

function New-DevelopmentDatabase {
    if (Get-NetTCPConnection -State Listen -LocalPort $PostgresPort -ErrorAction SilentlyContinue) {
        throw "Le port PostgreSQL $PostgresPort est déjà occupé."
    }
    $env:POSTGRES_PASSWORD = Read-PrivateSecret 'postgres' $dbUser -Create
    try {
        $name = 'cardioview-dev-suivi-' + [Guid]::NewGuid().ToString('N')
        $arguments = @('create', '--name', $name, '--label', 'app.cardioview.environment=dev-suivi',
            '--publish', ('127.0.0.1:{0}:5432' -f $PostgresPort),
            '--mount', "type=volume,source=$name-pg18,target=/var/lib/postgresql",
            '--env', "POSTGRES_DB=$dbName", '--env', "POSTGRES_USER=$dbUser", '--env', 'POSTGRES_PASSWORD', 'postgres:18.7')
        $id = & $docker @dockerArgs @arguments
        if ($LASTEXITCODE -ne 0 -or $id -cnotmatch '^[a-f0-9]{64}$') {
            throw 'Impossible de préparer le conteneur PostgreSQL de développement.'
        }
        @{ containerId = $id } | ConvertTo-Json -Compress | Set-Content -LiteralPath $manifestPath -Encoding UTF8
    } finally { $env:POSTGRES_PASSWORD = $null }
    return (Read-Manifest)
}

function Write-LauncherStatus([string]$Message) {
    $line = (Get-Date).ToString('o') + ' ' + $Message
    Add-Content -LiteralPath (Join-Path $state 'launcher.log') -Encoding UTF8 -Value $line
}

function Test-Docker {
    $ErrorActionPreference = 'Continue'
    $engine = & $docker @dockerArgs info --format '{{.OSType}}' 2>$null
    return ($LASTEXITCODE -eq 0 -and $engine -eq 'linux')
}

function Test-ServiceCommandLine($Spec, [string]$CommandLine) {
    return ($CommandLine -and $CommandLine.IndexOf($Spec.Marker, [StringComparison]::OrdinalIgnoreCase) -ge 0 -and
        [regex]::IsMatch($CommandLine, ('(?:^|\s)' + [regex]::Escape($Spec.PortArg) + '(?:\s|$)')))
}

function Get-OwnedProcess([string]$Name) {
    $path = Join-Path $state "$Name.pid.json"
    if (-not (Test-Path -LiteralPath $path)) { return }
    $saved = Get-Content -Raw -LiteralPath $path | ConvertFrom-Json
    $proc = Get-Process -Id ([int]$saved.Id) -ErrorAction SilentlyContinue
    if (-not $proc -or $proc.StartTime.ToUniversalTime().Ticks.ToString() -ne [string]$saved.StartTicks) { return }
    $spec = $specs[$Name]
    $meta = Get-CimInstance Win32_Process -Filter "ProcessId = $($proc.Id)" -ErrorAction Stop
    if ($proc.Path -ne $spec.Path -or -not (Test-ServiceCommandLine $spec $meta.CommandLine)) { return }
    return $proc
}

function Get-OwnedServiceIds([string]$Name, $Process) {
    if (-not $Process) { return }
    $Process.Id
    # Sous Windows, le python.exe du venv peut lancer un second processus qui ecoute sur le port.
    if ($Name -eq 'analysis') {
        Get-CimInstance Win32_Process -Filter "ParentProcessId = $($Process.Id)" | Where-Object {
            $_.Name -eq 'python.exe' -and (Test-ServiceCommandLine $specs[$Name] $_.CommandLine)
        } | Select-Object -ExpandProperty ProcessId
    }
}

function Confirm-PortOwnership([string]$Name) {
    $spec = $specs[$Name]
    $ownedIds = @(Get-OwnedServiceIds $Name (Get-OwnedProcess $Name))
    foreach ($listener in @(Get-NetTCPConnection -State Listen -LocalPort $spec.Port -ErrorAction SilentlyContinue)) {
        if ($listener.OwningProcess -notin $ownedIds -or $listener.LocalAddress -ne '127.0.0.1') {
            throw "Le port $($spec.Port) est occupé par un autre service."
        }
    }
}

function Start-Tracked([string]$Name, [string[]]$Arguments, [string]$Directory) {
    Confirm-PortOwnership $Name
    $options = @{
        FilePath = $specs[$Name].Path
        ArgumentList = $Arguments
        WorkingDirectory = $Directory
        WindowStyle = 'Hidden'
        RedirectStandardOutput = (Join-Path $logDir "$Name.log")
        RedirectStandardError = (Join-Path $logDir "$Name-error.log")
        PassThru = $true
    }
    $proc = Start-Process @options
    @{
        Id = $proc.Id; StartTicks = $proc.StartTime.ToUniversalTime().Ticks.ToString()
    } | ConvertTo-Json -Compress | Set-Content -LiteralPath (Join-Path $state "$Name.pid.json") -Encoding UTF8
}

function Wait-Ready([string]$Name, [string]$HealthUrl, [switch]$PassThru) {
    $port = $specs[$Name].Port
    $deadline = (Get-Date).AddSeconds(90)
    do {
        $proc = Get-OwnedProcess $Name
        if (-not $proc) { throw "Le service $Name s''est arrêté. Consultez les journaux locaux." }
        $ownedIds = @(Get-OwnedServiceIds $Name $proc)
        $listener = Get-NetTCPConnection -State Listen -LocalPort $port -LocalAddress 127.0.0.1 -OwningProcess $ownedIds -ErrorAction SilentlyContinue
        if ($listener) {
            try {
                $health = Invoke-RestMethod -Uri $HealthUrl -TimeoutSec 3
                if ($health.status -eq 'UP' -and ($Name -ne 'analysis' -or
                    ($health.service -eq 'analysis' -and $health.models.ARIMA.ready -eq $true))) {
                    if ($PassThru) { return $health }
                    return
                }
            } catch { }
        }
        Start-Sleep -Milliseconds 750
    } while ((Get-Date) -lt $deadline)
    throw "Le service $Name ne répond pas à temps. Consultez les journaux locaux."
}

function Initialize-Analysis {
    $requirements = Join-Path $analysisDir 'requirements.txt'
    $dependencyFiles = @($requirements, (Join-Path $analysisDir 'training\requirements-arima.lock'),
        (Join-Path $analysisDir 'training\requirements-xgboost.lock'))
    $hasher = [Security.Cryptography.SHA256]::Create()
    try {
        $fingerprint = ($dependencyFiles | ForEach-Object {
            $stream = [IO.File]::OpenRead($_)
            try { [BitConverter]::ToString($hasher.ComputeHash($stream)).Replace('-', '') }
            finally { $stream.Dispose() }
        }) -join ':'
    } finally { $hasher.Dispose() }
    $installed = Join-Path $analysisVenv 'requirements.sha256'
    if ((Test-Path -LiteralPath $analysisPython) -and (Test-Path -LiteralPath $installed) -and
        (Get-Content -LiteralPath $installed -Raw).Trim() -eq $fingerprint) { return }

    if (-not (Test-Path -LiteralPath $analysisPython)) {
        $python = Get-Command python.exe -CommandType Application | Select-Object -First 1 -ExpandProperty Source
        & $python -I -c 'import sys; raise SystemExit(sys.version_info[:2] != (3, 14))'
        if ($LASTEXITCODE -ne 0) { throw 'Python 3.14 est requis pour le service FastAPI de developpement.' }
        & $python -I -m venv $analysisVenv
        if ($LASTEXITCODE -ne 0) { throw "Impossible de creer l'environnement Python de developpement." }
    }
    & $analysisPython -I -m pip install --disable-pip-version-check --no-input --retries 1 -r $requirements *> (Join-Path $logDir 'install-analysis.log')
    if ($LASTEXITCODE -ne 0) { throw "Echec de l'installation FastAPI. Consultez install-analysis.log." }
    Set-Content -LiteralPath $installed -Value $fingerprint -Encoding ASCII
}

function Build-Services([string]$Modules) {
    $ErrorActionPreference = 'Continue'
    # Les autres environnements de test peuvent garder les JAR de target ouverts.
    $build = Join-Path $root ('tmp\dev-launcher-build-' + [Guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $build | Out-Null
    Copy-Item -LiteralPath (Join-Path $root 'pom.xml') -Destination $build
    foreach ($module in @('simulation-core','backend','iot-simulator')) {
        $destination = Join-Path $build $module
        New-Item -ItemType Directory -Path $destination | Out-Null
        Copy-Item -LiteralPath (Join-Path $root "$module\pom.xml") -Destination $destination
        Copy-Item -LiteralPath (Join-Path $root "$module\src") -Destination $destination -Recurse
    }
    Push-Location $build
    try {
        $env:JAVA_HOME = Split-Path (Split-Path $java)
        & $maven -B -pl $Modules -am '-Dmaven.test.skip=true' package *> (Join-Path $logDir 'build-backend.log')
        if ($LASTEXITCODE -ne 0) { throw 'Échec du build Spring Boot. Consultez build-backend.log.' }
        New-Item -ItemType Directory -Force -Path $runtime | Out-Null
        if ($Modules -eq 'backend,iot-simulator') {
            Copy-Item -LiteralPath (Join-Path $build 'backend\target\backend-0.1.0-SNAPSHOT.jar') -Destination $jar -Force
        }
        if (-not (Get-OwnedProcess 'iot')) {
            Copy-Item -LiteralPath (Join-Path $build 'iot-simulator\target\iot-simulator-0.1.0-SNAPSHOT.jar') -Destination $iotJar -Force
        }
    } finally {
        Pop-Location
        $resolved = (Resolve-Path -LiteralPath $build).ProviderPath
        $parent = (Resolve-Path -LiteralPath (Join-Path $root 'tmp')).ProviderPath
        if ((Split-Path -Parent $resolved) -ne $parent -or
            (Split-Path -Leaf $resolved) -cnotmatch '^dev-launcher-build-[a-f0-9]{32}$') {
            throw 'Le dossier de build temporaire ne peut pas être nettoyé en sécurité.'
        }
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}

function Build-Frontend {
    $ErrorActionPreference = 'Continue'
    Push-Location $frontDir
    try {
        if (-not (Test-Path -LiteralPath $vite)) {
            & $npm ci --no-audit --no-fund *> (Join-Path $logDir 'install-frontend.log')
            if ($LASTEXITCODE -ne 0) { throw "Échec de l''installation React. Consultez install-frontend.log." }
        }
        & $npm run build -- --outDir $frontOutput *> (Join-Path $logDir 'build-frontend.log')
        if ($LASTEXITCODE -ne 0) { throw 'Échec du build React. Consultez build-frontend.log.' }
    } finally { Pop-Location }
}

function Clear-InheritedOverrides {
    # Les URL et les secrets de ce lancement sont définis explicitement.
    foreach ($name in @('SPRING_APPLICATION_JSON','JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS','_JAVA_OPTIONS','NODE_OPTIONS',
        'SPRING_CONFIG_IMPORT','SPRING_CONFIG_ADDITIONAL_LOCATION','SPRING_PROFILES_INCLUDE','SPRING_DATASOURCE_PASSWORD',
        'SPRING_FLYWAY_PASSWORD','POSTGRES_PASSWORD','CARDIOVIEW_IOT_TOKEN','BACKEND_IOT_WS_URL')) {
        [Environment]::SetEnvironmentVariable($name, $null, 'Process')
    }
}

function Start-Development {
    foreach ($name in @('backend','iot','frontend','analysis')) { Confirm-PortOwnership $name }
    if (-not (Test-Docker)) { throw 'Démarrez Docker Desktop et vérifiez que le moteur Linux répond.' }
    $manifest = Read-Manifest
    if (-not $manifest) { $manifest = New-DevelopmentDatabase }
    $db = Get-OwnedDatabase $manifest
    if (-not $db.State.Running) {
        & $docker @dockerArgs start $db.Id | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'Impossible de démarrer PostgreSQL de développement.' }
    }
    $deadline = (Get-Date).AddSeconds(55)
    do {
        & $docker @dockerArgs exec $db.Id pg_isready -q -h 127.0.0.1 -d $dbName -U $dbUser
        if ($LASTEXITCODE -eq 0) { break }
        Start-Sleep -Seconds 1
    } while ((Get-Date) -lt $deadline)
    if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL de développement ne répond pas.' }

    $iotToken = Read-PrivateSecret 'iot' 'cardioview-dev-iot' -Create
    if ($iotToken -cnotmatch '^[A-Za-z0-9_-]{43,128}$') { throw 'Jeton IoT de développement invalide.' }
    Clear-InheritedOverrides
    if (-not (Get-OwnedProcess 'analysis')) {
        Initialize-Analysis
        Start-Tracked 'analysis' @('-I','-B','-m','uvicorn','app.main:app','--app-dir', ('"' + $analysisDir + '"'),
            '--host','127.0.0.1','--port',$AnalysisPort,'--workers','1') $state
    }
    $analysisHealth = Wait-Ready 'analysis' "$analysis/health" -PassThru
    if ($analysisHealth.modelsReady -ne $true) {
        Write-Warning "XGBoost indisponible ($($analysisHealth.models.XGBoost.reason)). ARIMA reste disponible."
    }

    if (-not (Get-OwnedProcess 'backend')) {
        Build-Services 'backend,iot-simulator'
        $env:SPRING_DATASOURCE_PASSWORD = Read-PrivateSecret 'postgres' $dbUser
        $env:SPRING_FLYWAY_PASSWORD = $env:SPRING_DATASOURCE_PASSWORD
        $env:CARDIOVIEW_IOT_TOKEN = $iotToken
        try {
            Start-Tracked 'backend' @(
                '-jar', ('"' + $jar + '"'),
                '--spring.config.location=classpath:/application.yml',
                '--spring.profiles.active=dev',
                '--server.address=127.0.0.1',
                "--server.port=$BackendPort",
                '--server.servlet.session.cookie.secure=false',
                "--spring.datasource.url=$jdbc",
                "--spring.datasource.username=$dbUser",
                "--spring.flyway.url=$jdbc",
                "--spring.flyway.user=$dbUser",
                '--spring.flyway.clean-disabled=true',
                "--cardioview.analysis-base-url=$analysis",
                "--cardioview.suivi.allowed-origins=$front,http://localhost:$FrontendPort"
            ) $state
        } finally {
            $env:SPRING_DATASOURCE_PASSWORD = $null
            $env:SPRING_FLYWAY_PASSWORD = $null
            $env:CARDIOVIEW_IOT_TOKEN = $null
        }
    }
    Wait-Ready 'backend' "$back/actuator/health"

    if (-not (Get-OwnedProcess 'iot')) {
        if (-not (Test-Path -LiteralPath $iotJar)) { Build-Services 'iot-simulator' }
        $env:CARDIOVIEW_IOT_TOKEN = $iotToken
        $env:BACKEND_IOT_WS_URL = "ws://127.0.0.1:$BackendPort/ws/iot"
        try {
            Start-Tracked 'iot' @(
                '-jar', ('"' + $iotJar + '"'),
                '--spring.config.location=classpath:/application.yml',
                '--server.address=127.0.0.1',
                "--server.port=$IotPort"
            ) $state
        } finally {
            $env:CARDIOVIEW_IOT_TOKEN = $null
            $env:BACKEND_IOT_WS_URL = $null
        }
    }
    Wait-Ready 'iot' $iotHealth

    if (-not (Get-OwnedProcess 'frontend')) {
        $env:VITE_API_BASE_URL = '/api'
        $env:VITE_BACKEND_PROXY_TARGET = $back
        Build-Frontend
        Start-Tracked 'frontend' @(('"' + $vite + '"'), 'preview', '--host', '127.0.0.1',
            '--port', $FrontendPort, '--strictPort', '--bypass-lock', '--outDir', ('"' + $frontOutput + '"')) $frontDir
    }
    Wait-Ready 'frontend' "$front/api/actuator/health"

    $url = "$front/connexion"
    if ([string]$manifest.executionId -cmatch '^[1-9][0-9]*$') { $url = "$front/suivi/$($manifest.executionId)" }
    $page = Invoke-WebRequest -UseBasicParsing -Uri $url -TimeoutSec 5
    if ($page.StatusCode -ne 200 -or $page.Content -notmatch 'CardioView') {
        throw 'La page CardioView est indisponible.'
    }
    if (-not $NoBrowser) {
        $brave = Join-Path $env:LOCALAPPDATA 'BraveSoftware\Brave-Browser\Application\brave.exe'
        if (Test-Path -LiteralPath $brave) { Start-Process -FilePath $brave -ArgumentList @($url) }
        else { Start-Process $url }
    }
    Write-Host "CardioView Développement est prêt : $url"
}

function Stop-Development {
    $manifest = Read-Manifest
    $db = $null
    if ($manifest -and (Test-Docker)) { $db = Get-OwnedDatabase $manifest }
    foreach ($name in @('frontend','iot','backend','analysis')) {
        $proc = Get-OwnedProcess $name
        if ($proc) {
            $children = @(Get-OwnedServiceIds $name $proc | Where-Object { $_ -ne $proc.Id })
            if ($children) { Stop-Process -Id $children }
            if (-not $proc.HasExited) { Stop-Process -InputObject $proc }
            if (-not $proc.WaitForExit(15000)) { throw "Le service $name ne s'est pas arrêté." }
        }
    }
    if ($db -and $db.State.Running) {
        & $docker @dockerArgs stop --time 30 $db.Id | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'Impossible d''arrêter PostgreSQL de développement.' }
    }
    Write-Host 'CardioView Développement arrêté. Le volume PostgreSQL est conservé.'
}

$sha = [Security.Cryptography.SHA256]::Create()
try { $key = [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($state.ToLowerInvariant()))).Replace('-', '') }
finally { $sha.Dispose() }
$mutex = [Threading.Mutex]::new($false, "Local\CardioView-Developpement-$key")
$locked = $false
try {
    try { $locked = $mutex.WaitOne(30000) } catch [Threading.AbandonedMutexException] { $locked = $true }
    if (-not $locked) { throw 'Une commande CardioView Développement est déjà en cours.' }
    New-Item -ItemType Directory -Force -Path $logDir | Out-Null
    if ($Action -eq 'Start') { Start-Development } else { Stop-Development }
    Write-LauncherStatus "$Action OK"
} catch {
    Write-LauncherStatus "$Action ERROR $($_.Exception.Message)"
    if ($Shortcut) {
        Write-Host "CardioView Développement : $($_.Exception.Message)" -ForegroundColor Red
        [void](Read-Host 'Appuyez sur Entrée pour fermer')
    }
    throw
} finally {
    if ($locked) { $mutex.ReleaseMutex() }
    $mutex.Dispose()
}
