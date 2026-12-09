param(
  [string]$HostName = "47.101.156.6",
  [string]$User = "root",
  [Parameter(Mandatory = $true)]
  [string]$SshKeyPath
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Resolve-ProjectRoot {
  $current = Resolve-Path $PSScriptRoot
  while ($null -ne $current) {
    if ((Test-Path (Join-Path $current "backend\pom.xml")) -and (Test-Path (Join-Path $current "frontend\package.json"))) {
      return $current
    }
    $parent = Split-Path $current -Parent
    if ([string]::IsNullOrWhiteSpace($parent) -or $parent -eq $current) { break }
    $current = $parent
  }
  throw "Cannot locate project root from $PSScriptRoot"
}

function Invoke-Checked {
  param(
    [Parameter(Mandatory = $true)]
    [string]$FilePath,
    [string[]]$Arguments = @()
  )
  & $FilePath @Arguments
  if ($LASTEXITCODE -ne 0) {
    throw "Command failed with exit code ${LASTEXITCODE}: $FilePath $($Arguments -join ' ')"
  }
}

$root = Resolve-ProjectRoot
$jar = Join-Path $root "backend\target\backend-0.0.1-SNAPSHOT.jar"
if (!(Test-Path $jar)) {
  throw "Backend jar not found: $jar. Run prepare-release.ps1 first."
}
if (!(Test-Path $SshKeyPath)) {
  throw "SSH key not found: $SshKeyPath"
}

# Guard: the jar must carry exactly the migration scripts tracked in the source tree.
# 2026-12-09 incident: `mvn package` without `clean` left V35/V36 (from another branch) in target/classes
# and they were applied to production. Always build with `mvn clean package`.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($jar)
try {
  $jarMigrations = $zip.Entries | ForEach-Object { $_.FullName } |
    Where-Object { $_ -match '^BOOT-INF/classes/db/migration/V[0-9]+__.*\.sql$' } |
    ForEach-Object { ($_ -split '/')[-1] } | Sort-Object -Unique
} finally {
  $zip.Dispose()
}
$srcMigrations = Get-ChildItem (Join-Path $root "backend\src\main\resources\db\migration") -Filter "V*__*.sql" |
  ForEach-Object { $_.Name } | Sort-Object -Unique
$diff = Compare-Object $srcMigrations $jarMigrations
if ($diff) {
  $diff | ForEach-Object { Write-Host ("migration mismatch: {0} {1}" -f $_.SideIndicator, $_.InputObject) }
  throw "Jar migration scripts differ from the source tree. Rebuild with: mvn -B -ntp clean package -DskipTests"
}
$maxMigration = $jarMigrations | Sort-Object { [int]($_ -replace '^V(\d+)__.*$','$1') } | Select-Object -Last 1
Write-Host ("Jar migrations match source tree ({0} scripts, max {1})." -f $jarMigrations.Count, $maxMigration)

$remote = "${User}@${HostName}"
$remoteJar = "/tmp/eunomia-backend-new.jar"
$remoteScript = "/tmp/eunomia-deploy-backend.sh"

$bashLines = @(
  '#!/usr/bin/env bash',
  'set -euo pipefail',
  '',
  'STAMP="$(date +%Y%m%d-%H%M%S)"',
  '# 服务器端 env 文件路径（与仓库布局无关，由 prod-env.example.sh 在服务器上手动创建）',
  'ENV_FILE=/opt/scoring/backend/deploy/prod-env.sh',
  'NEW_JAR=/tmp/eunomia-backend-new.jar',
  'RELEASE_DIR="/opt/scoring/app/releases/${STAMP}"',
  '',
  'if [[ ! -f "${NEW_JAR}" ]]; then',
  '  echo "Missing ${NEW_JAR}"',
  '  exit 1',
  'fi',
  '',
  'set -a',
  '. "${ENV_FILE}"',
  'set +a',
  'UPLOAD_DIR="${UPLOAD_DIR:-/opt/scoring/uploads}"',
  'UPLOAD_PUBLIC_BASE_URL="${UPLOAD_PUBLIC_BASE_URL:-https://api.eunomia.cc}"',
  'export UPLOAD_DIR UPLOAD_PUBLIC_BASE_URL',
  '',
  'DB_NAME="$(printf ''%s'' "${DB_URL}" | sed -n ''s#.*127.0.0.1:3306/\([^?]*\).*#\1#p'')"',
  'if [[ -z "${DB_NAME}" ]]; then',
  '  echo "Cannot parse DB name from DB_URL"',
  '  exit 1',
  'fi',
  '',
  'mkdir -p /opt/scoring/backups "${RELEASE_DIR}" "${UPLOAD_DIR}/avatars"',
  'chown -R scoring:scoring "${UPLOAD_DIR}"',
  '# --no-defaults：跳过 /root/.my.cnf 等 options 文件（2026-09-22 曾因其中 database= 选项导致 mysqldump 报错）；凭据显式传入',
  'mysqldump --no-defaults --no-tablespaces -u"${DB_USERNAME}" -p"${DB_PASSWORD}" "${DB_NAME}" | gzip > "/opt/scoring/backups/${DB_NAME}-${STAMP}.sql.gz"',
  'cp "${NEW_JAR}" "${RELEASE_DIR}/backend.jar"',
  'chown -R scoring:scoring "${RELEASE_DIR}"',
  'ln -sfn "${RELEASE_DIR}" /opt/scoring/app/current',
  '',
  'systemctl restart scoring-backend',
  'sleep 25',
  '',
  'systemctl is-active scoring-backend',
  'curl -fsS --max-time 10 https://api.eunomia.cc/api/v1/tournaments >/tmp/eunomia-api-check.json',
  'curl -sS --max-time 10 -X POST -F "file=@/etc/hosts;type=image/png" https://api.eunomia.cc/api/v1/files/avatars | grep ''"code":401'' >/tmp/eunomia-upload-endpoint-check.txt',
  'nginx -t',
  'certbot certificates -d api.eunomia.cc >/tmp/eunomia-cert-check.txt',
  '',
  'echo "Release: ${RELEASE_DIR}"',
  'echo "Backup: /opt/scoring/backups/${DB_NAME}-${STAMP}.sql.gz"',
  'rm -f "${NEW_JAR}" /tmp/eunomia-deploy-backend.sh'
)
$bash = $bashLines -join "`n"

$tempScript = Join-Path $env:TEMP "eunomia-deploy-backend.sh"
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText($tempScript, $bash, $utf8NoBom)

try {
  Write-Host "Uploading backend jar..."
  Invoke-Checked "scp" @("-i", $SshKeyPath, "-o", "StrictHostKeyChecking=accept-new", $jar, "${remote}:${remoteJar}")

  Write-Host "Uploading deploy script..."
  Invoke-Checked "scp" @("-i", $SshKeyPath, "-o", "StrictHostKeyChecking=accept-new", $tempScript, "${remote}:${remoteScript}")

  Write-Host "Running remote deployment..."
  Invoke-Checked "ssh" @("-i", $SshKeyPath, "-o", "StrictHostKeyChecking=accept-new", $remote, "bash ${remoteScript}")
} finally {
  Remove-Item -LiteralPath $tempScript -Force -ErrorAction SilentlyContinue
}

Write-Host "OK: backend deployed and verified."
