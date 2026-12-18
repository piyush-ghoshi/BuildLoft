<#
.SYNOPSIS
  End-to-end local backup and restore rehearsal: seed, back up, restore, verify, corrupt, verify rejection.
.DESCRIPTION
  1. Inserts a throwaway table with synthetic rows into the LOCAL "buildloft" database.
  2. Backs up, restores into buildloft_restore, verifies row counts and Flyway history.
  3. Flips one byte in a copy of the dump: the checksum guard must reject it.
  4. Truncates a copy of the dump (no checksum file): pg_restore itself must fail loudly.
  5. Drops the throwaway table and every restore database it created.
  Synthetic data only. Requires: docker compose up -d --wait db and BUILDLOFT_DB_PASSWORD in .env.
#>
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
$out = Join-Path $root 'backups'
New-Item -ItemType Directory -Force $out | Out-Null
function Psql($db, $sql) {
  Push-Location $root
  try {
    $prev = $ErrorActionPreference; $ErrorActionPreference = 'Continue'   # native stderr (NOTICE) is not an error
  $o = & docker compose exec -T db psql -v ON_ERROR_STOP=1 -U buildloft -d $db -tA -c $sql 2>&1
  $code = $LASTEXITCODE; $ErrorActionPreference = $prev
  $o = @($o | ForEach-Object { "$_" } | Where-Object { $_ -notmatch '^NOTICE:' })
    if ($code -ne 0) { throw "psql failed: $o" }
    ($o | Out-String).Trim()
  } finally { Pop-Location }
}
$results = New-Object System.Collections.Generic.List[string]
try {
  Psql 'buildloft' 'CREATE TABLE IF NOT EXISTS backup_rehearsal (id serial PRIMARY KEY, note text NOT NULL, created_at timestamptz NOT NULL DEFAULT now())' | Out-Null
  Psql 'buildloft' "INSERT INTO backup_rehearsal (note) SELECT 'synthetic row ' || g FROM generate_series(1, 5000) g" | Out-Null
  $seeded = Psql 'buildloft' 'SELECT count(*) FROM backup_rehearsal'
  $results.Add("seeded: $seeded rows")

  $dumpLine = & "$here\Backup-Database.ps1" -OutDir $out
  $dump = ($dumpLine -split ' \(')[0]
  $results.Add("backup: $dumpLine")

  $r = & "$here\Restore-Database.ps1" -DumpFile $dump
  $results.Add("restore: $r")
  $restored = Psql 'buildloft_restore' 'SELECT count(*) FROM backup_rehearsal'
  if ($restored -ne $seeded) { throw "Expected $seeded rows after restore, found $restored" }
  $results.Add("restored row count matches source: $restored")

  $bad = Join-Path $out 'corrupt-test.dump'
  Copy-Item $dump $bad; Copy-Item "$dump.sha256" "$bad.sha256"
  $bytes = [IO.File]::ReadAllBytes($bad)
  $mid = [int]($bytes.Length / 2)
  $bytes[$mid] = $bytes[$mid] -bxor 0xFF
  [IO.File]::WriteAllBytes($bad, $bytes)
  $rejected = $false
  try { & "$here\Restore-Database.ps1" -DumpFile $bad -TargetDb buildloft_restore_bad | Out-Null } catch { $rejected = $true; $results.Add("corrupted dump rejected: $($_.Exception.Message)") }
  if (-not $rejected) { throw 'corrupted dump was ACCEPTED' }

  $trunc = Join-Path $out 'truncated-test.dump'
  $all = [IO.File]::ReadAllBytes($dump)
  [IO.File]::WriteAllBytes($trunc, $all[0..([int]($all.Length / 2))])
  $rejected = $false
  try { & "$here\Restore-Database.ps1" -DumpFile $trunc -TargetDb buildloft_restore_trunc 3>$null | Out-Null } catch { $rejected = $true; $results.Add("truncated dump rejected: $($_.Exception.Message)") }
  if (-not $rejected) { throw 'truncated dump was ACCEPTED' }
  $results.Add('RESULT: PASS')
}
catch { $results.Add("RESULT: FAIL - $($_.Exception.Message)") }
finally {
  foreach ($db in 'buildloft_restore', 'buildloft_restore_bad', 'buildloft_restore_trunc') { try { Psql 'postgres' "DROP DATABASE IF EXISTS $db" | Out-Null } catch { } }
  try { Psql 'buildloft' 'DROP TABLE IF EXISTS backup_rehearsal' | Out-Null } catch { }
  Remove-Item (Join-Path $out 'corrupt-test.dump*'), (Join-Path $out 'truncated-test.dump*') -ErrorAction SilentlyContinue
}
$results
if ($results[$results.Count - 1] -notmatch 'PASS') { exit 1 }
