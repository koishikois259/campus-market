param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$MavenCmd = "mvn",
    [string]$OutputDir = (Join-Path (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path "app"),
    [switch]$Offline
)

$ErrorActionPreference = "Stop"

if (-not $JavaHome) {
    $JavaHome = (Get-Command java).Source | Split-Path | Split-Path
}
$jpackage = Join-Path $JavaHome "bin\jpackage.exe"
if (-not (Test-Path $jpackage)) {
    throw "jpackage.exe not found under $JavaHome\bin"
}

$codeDir = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$stagingDir = Join-Path $codeDir "target\jpackage-input"
$appName = "CampusMarket"
$appDest = Join-Path $OutputDir $appName

Push-Location $codeDir
try {
    $env:JAVA_HOME = $JavaHome
    $env:PATH = "$JavaHome\bin;$env:PATH"
    $mvnArgs = @("package", "-DskipTests")
    if ($Offline) { $mvnArgs = @("-o") + $mvnArgs }
    & $MavenCmd @mvnArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Maven package failed with exit code $LASTEXITCODE"
    }

    $jar = Get-ChildItem (Join-Path $codeDir "target") -Filter "campus-market-*.jar" |
        Where-Object { $_.Name -notlike "*.original" } |
        Select-Object -First 1
    if (-not $jar) {
        throw "Built Spring Boot jar not found under target/"
    }

    if (Test-Path $stagingDir) { Remove-Item -Recurse -Force $stagingDir }
    New-Item -ItemType Directory -Path $stagingDir -Force | Out-Null
    Copy-Item $jar.FullName -Destination (Join-Path $stagingDir $jar.Name)

    if (-not (Test-Path $OutputDir)) {
        New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
    }
    if (Test-Path $appDest) {
        Remove-Item -Recurse -Force $appDest
    }

    $modules = @(
        "java.base",
        "java.desktop",
        "java.instrument",
        "java.logging",
        "java.management",
        "java.naming",
        "java.net.http",
        "java.prefs",
        "java.rmi",
        "java.scripting",
        "java.security.jgss",
        "java.security.sasl",
        "java.sql",
        "java.transaction.xa",
        "java.xml",
        "jdk.crypto.ec",
        "jdk.unsupported"
    ) -join ","

    $jpackageArgs = @(
        "--type", "app-image",
        "--name", $appName,
        "--app-version", "1.0.0",
        "--vendor", "Campus Market",
        "--description", "Campus Market Local Desktop Demo Application",
        "--input", $stagingDir,
        "--main-jar", $jar.Name,
        "--dest", $OutputDir,
        "--add-modules", $modules,
        "--java-options", "-Dcampus.market.desktop.enabled=true",
        "--java-options", "-Djava.awt.headless=false",
        "--java-options", "-Dfile.encoding=UTF-8"
    )

    $iconPath = Join-Path $codeDir "src\main\resources\desktop\campus-market.ico"
    if (Test-Path $iconPath) {
        $jpackageArgs += @("--icon", $iconPath)
    }

    & $jpackage @jpackageArgs
    if ($LASTEXITCODE -ne 0) {
        throw "jpackage failed with exit code $LASTEXITCODE"
    }

    Write-Host "Built Windows desktop demo app at: $appDest\$appName.exe"
} finally {
    Pop-Location
}
