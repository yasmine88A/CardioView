[CmdletBinding()]
param()
# À appeler dans le terminal courant : . .\scripts\Use-Java21.ps1
$jdkCandidate = if ($env:JAVA_HOME -and (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/javac.exe'))) {
    $env:JAVA_HOME
} else {
    'C:\Program Files\Java\jdk-21.0.10'
}
if (-not (Test-Path -LiteralPath (Join-Path $jdkCandidate 'bin/javac.exe'))) {
    throw 'Définissez JAVA_HOME vers votre JDK 21, puis relancez ce script.'
}
$env:JAVA_HOME = $jdkCandidate
$env:PATH = "$jdkCandidate\bin;$env:PATH"
Write-Host "JAVA_HOME configuré pour ce terminal : $jdkCandidate"
& java -version
if ($LASTEXITCODE -ne 0) { throw 'Le lancement de Java a échoué.' }
