param(
  [switch]$SkipBuild
)

# 本地 H2 后端：不依赖 MySQL / local-env.ps1。
# 数据在内存中，重启后重建；dev profile 使用固定调试身份。

$ErrorActionPreference = 'Stop'

$repoDir = Split-Path -Parent $PSScriptRoot
$backendDir = Join-Path $repoDir 'backend'
$mvn = $null

$mvnCommand = Get-Command mvn -ErrorAction SilentlyContinue
if ($mvnCommand) {
  $mvn = $mvnCommand.Source
} else {
  $mvn = Get-ChildItem "$env:USERPROFILE\.m2\wrapper\dists" -Recurse -Filter mvn.cmd -ErrorAction SilentlyContinue |
    Sort-Object FullName -Descending |
    Select-Object -First 1 -ExpandProperty FullName
}

if (-not $mvn) {
  throw 'Maven not found. Install Maven 3.9+ or run with -SkipBuild after packaging the jar.'
}

$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:SPRING_FLYWAY_ENABLED = 'false'
$env:SPRING_SQL_INIT_MODE = 'always'
$env:SPRING_SQL_INIT_SCHEMA_LOCATIONS = 'classpath:schema-h2.sql'
$env:JWT_SECRET = 'local-dev-jwt-secret'
$env:LOG_DIR = Join-Path $env:TEMP 'eunomia-backend-logs'
$env:UPLOAD_DIR = Join-Path $env:TEMP 'eunomia-backend-uploads'
$env:IMPORT_STORAGE_DIR = Join-Path $env:TEMP 'eunomia-backend-import'

New-Item -ItemType Directory -Force -Path $env:LOG_DIR, $env:UPLOAD_DIR, $env:IMPORT_STORAGE_DIR | Out-Null

Push-Location $backendDir
try {
  if (-not $SkipBuild) {
    & $mvn -q -DskipTests package
    if ($LASTEXITCODE -ne 0) {
      throw 'Backend package failed.'
    }
  }

  $jar = Join-Path $backendDir 'target\backend-0.0.1-SNAPSHOT.jar'
  if (-not (Test-Path $jar)) {
    throw "Backend jar not found: $jar"
  }

  Write-Host 'Backend: H2 in-memory + dev fixed identity'
  Write-Host 'API:     http://127.0.0.1:8080'
  & java -jar $jar
  exit $LASTEXITCODE
} finally {
  Pop-Location
}
