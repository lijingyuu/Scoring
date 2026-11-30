# 本地后端启动器（仓库内唯一入口）：加载 backend/local-env.ps1，校验必填变量后运行 Spring Boot。
#
# 模式：
#   默认        真实 MySQL + 真实微信登录（公网 IP 需在 appid 白名单内）
#   -MockWechat 真实 MySQL + dev profile 的 mock openid 登录（无需 IP 白名单）
#   -ValidateOnly 只校验配置，不启动
#
# 用法：
#   powershell -File scripts/start-local.ps1
#   powershell -File scripts/start-local.ps1 -MockWechat
#   powershell -File scripts/start-local.ps1 -ValidateOnly
#
# 日常开发建议直接用 scripts/dev-local.cmd（同时拉起后端与小程序 watch 构建）。

param(
  [switch]$ValidateOnly,
  [switch]$MockWechat
)

$ErrorActionPreference = 'Stop'

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoDir = Split-Path $scriptDir -Parent
$backendDir = Join-Path $repoDir 'backend'
$configPath = Join-Path $backendDir 'local-env.ps1'

if (-not (Test-Path $configPath)) {
  Write-Host ''
  Write-Host 'Missing local config: backend/local-env.ps1' -ForegroundColor Yellow
  Write-Host 'Copy backend/local-env.example.ps1 to backend/local-env.ps1, then fill in your real secrets.' -ForegroundColor Yellow
  Write-Host ''
  exit 1
}

. $configPath

if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable('SPRING_FLYWAY_BASELINE_ON_MIGRATE', 'Process'))) {
  $env:SPRING_FLYWAY_BASELINE_ON_MIGRATE = 'true'
}

if ($MockWechat) {
  $env:WECHAT_APP_ID = ''
  $env:WECHAT_APP_SECRET = ''
  # mock openid 只在 dev profile 生效（AuthServiceImpl 先检查 profile）；
  # dev yml 内置 H2 数据源会覆盖 DB_URL 并让 Flyway 执行 MySQL 语法失败，需重新钉回真实 MySQL。
  $env:SPRING_PROFILES_ACTIVE = 'dev'
  $env:SPRING_DATASOURCE_URL = $env:DB_URL
  $env:SPRING_DATASOURCE_USERNAME = $env:DB_USERNAME
  $env:SPRING_DATASOURCE_PASSWORD = $env:DB_PASSWORD
  $env:SPRING_DATASOURCE_DRIVERCLASSNAME = 'com.mysql.cj.jdbc.Driver'
  # 数据源钉回 MySQL 后必须保持 Flyway 开启，否则本地 schema 会静默冻结。
  $env:SPRING_FLYWAY_ENABLED = 'true'
  Write-Host '[start-local] WeChat credentials cleared -> dev mock openid login (no IP whitelist needed)'
}

$requiredVars = @(
  'DB_URL',
  'DB_USERNAME',
  'DB_PASSWORD',
  'JWT_SECRET'
)

if (-not $MockWechat) {
  $requiredVars += @(
    'WECHAT_APP_ID',
    'WECHAT_APP_SECRET'
  )
}

$missing = @()
foreach ($name in $requiredVars) {
  $value = [Environment]::GetEnvironmentVariable($name, 'Process')
  if ([string]::IsNullOrWhiteSpace($value)) {
    $missing += $name
  }
}

if ($missing.Count -gt 0) {
  Write-Host ''
  Write-Host 'These environment variables are still missing:' -ForegroundColor Red
  foreach ($name in $missing) {
    Write-Host " - $name" -ForegroundColor Red
  }
  Write-Host ''
  exit 1
}

if ($ValidateOnly) {
  Write-Host 'Local test config looks good.' -ForegroundColor Green
  exit 0
}

Push-Location $backendDir
try {
  & mvn 'spring-boot:run'
  exit $LASTEXITCODE
} finally {
  Pop-Location
}
