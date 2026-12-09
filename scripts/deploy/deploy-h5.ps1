param(
  [string]$HostName = "47.101.156.6",
  [string]$User = "root",
  [string]$Domain = "app.eunomia.cc",
  [Parameter(Mandatory = $true)]
  [string]$SshKeyPath
)

# Deploys the uni-app H5 bundle (frontend/dist/build/h5) to https://app.eunomia.cc.
# Local half: build, pre-flight checks, upload. Server half: scripts/deploy/deploy-h5-remote.sh.
# Guardrails: web-only deploy -- never touches the backend jar, the database or other sites.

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
$frontendDir = Join-Path $root "frontend"
$dist = Join-Path $root "frontend\dist\build\h5"
$remoteScriptLocal = Join-Path $root "scripts\deploy\deploy-h5-remote.sh"
if (!(Test-Path $SshKeyPath)) {
  throw "SSH key not found: $SshKeyPath"
}
if (!(Test-Path $remoteScriptLocal)) {
  throw "Remote deploy script not found: $remoteScriptLocal"
}

# 1) Build the H5 bundle first; on failure abort so no stale dist is uploaded.
Write-Host "Building H5 bundle..."
Invoke-Checked "npm.cmd" @("--prefix", $frontendDir, "run", "build:h5")

# 2) Verify the build output before touching the server.
if (!(Test-Path (Join-Path $dist "index.html"))) {
  throw "H5 dist not found: $dist (expected index.html after build:h5)"
}

# 3) DNS must already point to this server (certbot and first visit depend on it).
Write-Host "Checking DNS for ${Domain}..."
try {
  $dnsAnswer = Resolve-DnsName -Name $Domain -Type A -ErrorAction Stop
} catch {
  throw "DNS for ${Domain} not resolvable yet; add/propagate the A record -> ${HostName}, then rerun."
}
$dnsIp = ($dnsAnswer | Where-Object { $_.IPAddress } | Select-Object -First 1).IPAddress
if ($dnsIp -ne $HostName) {
  throw "DNS for ${Domain} not ready (resolved: ${dnsIp}). Expected A record -> ${HostName}."
}

# 4) SSH connectivity must work before any upload.
$remote = "${User}@${HostName}"
Write-Host "Checking SSH connectivity to ${remote}..."
Invoke-Checked "ssh" @("-i", $SshKeyPath, "-o", "StrictHostKeyChecking=accept-new", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", $remote, "echo eunomia-h5-ssh-ok")

$remoteDist = "/tmp/eunomia-h5-dist"
$remoteScript = "/tmp/eunomia-deploy-h5.sh"
$releaseRoot = "/opt/scoring/web/h5"
$nginxName = "eunomia-h5"

# The remote script must be LF-only: a CRLF copy would break bash on the server.
$tempScript = Join-Path $env:TEMP "eunomia-deploy-h5.sh"
$scriptText = [System.IO.File]::ReadAllText($remoteScriptLocal) -replace "`r`n", "`n"
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText($tempScript, $scriptText, $utf8NoBom)

try {
  Write-Host "Uploading H5 dist..."
  Invoke-Checked "ssh" @("-i", $SshKeyPath, "-o", "StrictHostKeyChecking=accept-new", $remote, "rm -rf ${remoteDist}")
  Invoke-Checked "scp" @("-i", $SshKeyPath, "-o", "StrictHostKeyChecking=accept-new", "-r", $dist, "${remote}:${remoteDist}")

  Write-Host "Uploading remote deploy script..."
  Invoke-Checked "scp" @("-i", $SshKeyPath, "-o", "StrictHostKeyChecking=accept-new", $tempScript, "${remote}:${remoteScript}")

  Write-Host "Running remote deployment..."
  Invoke-Checked "ssh" @("-i", $SshKeyPath, "-o", "StrictHostKeyChecking=accept-new", $remote, "bash ${remoteScript} ${Domain} ${HostName} ${remoteDist} ${releaseRoot} ${nginxName}")
} finally {
  Remove-Item -LiteralPath $tempScript -Force -ErrorAction SilentlyContinue
}

Write-Host "OK: H5 deployed to https://${Domain}"
