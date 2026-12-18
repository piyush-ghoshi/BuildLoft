<#
.SYNOPSIS
  Restores a dump into a NEW database in the compose db service and verifies it.
.DESCRIPTION
  Never touches the live "buildloft" database: restores into <TargetDb> (default buildloft_restore),
  dropping that database first if it already exists. Verifies the .sha256 file, runs pg_restore with
  --exit-on-error, then checks that the Flyway history and the row count of every public table match
  the source database. Prints the elapsed restore time (the measured restore time).
#>
param(
  [Parameter(Mandatory)] [string] $DumpFile,
  [string] $TargetDb = 'buildloft_restore'
)
$ErrorActionPreference = 'Stop'
if ($TargetDb -eq 'buildloft') { throw 'Refusing to restore over the live database.' }
if ($TargetDb -notmatch '^[a-z_][a-z0-9_]*$') { throw 'TargetDb must be a simple lowercase identifier.' }
$dump = (Resolve-Path $DumpFile).Path
$shaFile = "$dump.sha256"
if (Test-Path $shaFile) {
  $expected = (Get-Content $shaFile).Split(' ')[0]
  $actual = (Get-FileHash $dump -Algorithm SHA256).Hash.ToLower()
  if ($expected -ne $actual) { throw "Checksum mismatch for $dump (expected $expected, got $actual). Backup is corrupted." }
} else { Write-Warning 'No .sha256 file next to the dump; integrity not verified.' }

$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
function Psql($db, $sql) {
  $prev = $ErrorActionPreference; $ErrorActionPreference = 'Continue'   # native stderr (NOTICE) is not an error
  $o = & docker compose exec -T db psql -v ON_ERROR_STOP=1 -U buildloft -d $db -tA -c $sql 2>&1
  $code = $LASTEXITCODE; $ErrorActionPreference = $prev
  $o = @($o | ForEach-Object { "$_" } | Where-Object { $_ -notmatch '^NOTICE:' })
  if ($code -ne 0) { throw "psql failed: $o" }
  ($o | Out-String).Trim()
}
Push-Location $root
try {
  $sw = [Diagnostics.Stopwatch]::StartNew()
  Psql 'postgres' "DROP DATABASE IF EXISTS $TargetDb" | Out-Null
  Psql 'postgres' "CREATE DATABASE $TargetDb" | Out-Null
  cmd /c "docker compose exec -T db pg_restore -U buildloft -d $TargetDb --no-owner --exit-on-error < `"$dump`" 2>&1"
  if ($LASTEXITCODE -ne 0) { throw "pg_restore failed with exit code $LASTEXITCODE" }
  $sw.Stop()

  $historySql = "SELECT string_agg(version || ':' || checksum::text, ',' ORDER BY installed_rank) FROM flyway_schema_history WHERE success"
  $srcHistory = Psql 'buildloft' $historySql
  $dstHistory = Psql $TargetDb $historySql
  if ($srcHistory -ne $dstHistory) { throw "Flyway history differs. source=[$srcHistory] restored=[$dstHistory]" }

  $countsSql = "SELECT string_agg(table_name || '=' || (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM public.%I', table_name), false, true, '')))[1]::text, ',' ORDER BY table_name) FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE'"
  $srcCounts = Psql 'buildloft' $countsSql
  $dstCounts = Psql $TargetDb $countsSql
  if ($srcCounts -ne $dstCounts) { throw "Row counts differ. source=[$srcCounts] restored=[$dstCounts]" }
  "Restore OK into '$TargetDb' in $([math]::Round($sw.Elapsed.TotalSeconds, 1)) s. Flyway: [$dstHistory]. Tables: [$dstCounts]"
} finally { Pop-Location }
