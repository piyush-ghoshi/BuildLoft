<#
.SYNOPSIS
  Backs up the local BuildLoft database (compose service "db") to a compressed custom-format dump.
.DESCRIPTION
  Uses pg_dump inside the running container, writes <OutDir>\buildloft-<utc timestamp>.dump and a
  .sha256 file next to it. Keep dumps out of Git (backups/ is ignored). For real environments, encrypt
  and copy the file off the server; this script only creates the dump.
  Requires: docker compose up -d --wait db, and BUILDLOFT_DB_PASSWORD in .env.
#>
param([string] $OutDir = '')
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
if (-not $OutDir) { $OutDir = Join-Path $root 'backups' }
New-Item -ItemType Directory -Force $OutDir | Out-Null
$stamp = (Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssZ')
$file = Join-Path (Resolve-Path $OutDir).Path "buildloft-$stamp.dump"
Push-Location $root
try {
  # -Fc: custom format (compressed, restorable selectively). cmd keeps the binary stream intact.
  cmd /c "docker compose exec -T db pg_dump -U buildloft -d buildloft -Fc > `"$file`""
  if ($LASTEXITCODE -ne 0) { throw "pg_dump failed with exit code $LASTEXITCODE" }
} finally { Pop-Location }
if ((Get-Item $file).Length -lt 1024) { throw "Backup file is suspiciously small: $file" }
$hash = (Get-FileHash $file -Algorithm SHA256).Hash.ToLower()
Set-Content "$file.sha256" "$hash  $(Split-Path -Leaf $file)"
"$file ($([math]::Round((Get-Item $file).Length / 1KB, 1)) KiB, sha256 $hash)"
