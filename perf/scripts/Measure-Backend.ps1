<#
.SYNOPSIS
  Measures cold start, memory, CPU and latency of the packaged backend on this machine.

.DESCRIPTION
  Starts the jar with the given JVM options, then records:
    - time from process start to the first successful health response (cold start)
    - Spring's own "Started ... in N seconds"
    - latency of the very first API request and of 50 warm sequential requests
    - memory (working set) after warm-up, and peak memory and CPU seconds during the k6 run
  Optionally runs the k6 smoke/concurrency test in Docker while sampling the process.
  Results are written to JSON. Nothing is invented: every number comes from this run.

  Requires: the PostgreSQL container from docker-compose.yml running (docker compose up -d --wait db),
  JAVA_HOME pointing at JDK 21, and the jar built (backend: mvnw package).

.EXAMPLE
  .\Measure-Backend.ps1 -Label default -RunK6
  .\Measure-Backend.ps1 -Label small -JvmArgs '-Xmx256m','-XX:+UseSerialGC','-Xss512k' -RunK6
#>
param(
  [Parameter(Mandatory)] [string] $Label,
  [string[]] $JvmArgs = @(),
  [string] $JarPath = '',
  [string] $StaticDir = '',
  [string] $OutDir = '',
  [int] $Port = 8080,
  [switch] $RunK6
)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $JarPath) { $JarPath = Join-Path $here '..\..\backend\target\buildloft-backend-0.0.1-SNAPSHOT.jar' }
if (-not $OutDir) { $OutDir = Join-Path $here '..\..\perf-results' }
$jar = (Resolve-Path $JarPath).Path
New-Item -ItemType Directory -Force $OutDir | Out-Null
$OutDir = (Resolve-Path $OutDir).Path
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java' }
$base = "http://localhost:$Port"

function Get-Median($values) { $s = @($values | Sort-Object); if ($s.Count -eq 0) { return $null }; $s[[int][math]::Floor(($s.Count - 1) / 2)] }
function Get-Percentile($values, $p) { $s = @($values | Sort-Object); if ($s.Count -eq 0) { return $null }; $s[[int][math]::Min($s.Count - 1, [math]::Ceiling($p / 100 * $s.Count) - 1)] }
function Time-Request($url) {
  $sw = [Diagnostics.Stopwatch]::StartNew()
  try { $null = Invoke-WebRequest $url -UseBasicParsing -TimeoutSec 10 } catch { }
  $sw.Elapsed.TotalMilliseconds
}

$logOut = Join-Path $OutDir "$Label-backend.log"
$logErr = Join-Path $OutDir "$Label-backend.err"
$procArgs = @($JvmArgs) + @('-jar', $jar)
if ($StaticDir) { $procArgs += "--spring.web.resources.static-locations=file:$((Resolve-Path $StaticDir).Path -replace '\\','/')/" }

$clock = (Get-CimInstance Win32_Processor | Select-Object -First 1)
$result = [ordered]@{ label = $Label; cpuName = $clock.Name; cpuClockMHzAtStart = $clock.CurrentClockSpeed; cpuMaxClockMHz = $clock.MaxClockSpeed; jvmArgs = $JvmArgs; startedAtUtc = (Get-Date).ToUniversalTime().ToString('o'); machine = "$env:COMPUTERNAME, $([Environment]::ProcessorCount) logical CPUs" }

# --- cold start
$sw = [Diagnostics.Stopwatch]::StartNew()
# Working directory is backend/ so the local profile finds ../.env (database password).
$workDir = Split-Path -Parent (Split-Path -Parent $jar)
$proc = Start-Process $java -ArgumentList $procArgs -PassThru -WindowStyle Hidden -WorkingDirectory $workDir -RedirectStandardOutput $logOut -RedirectStandardError $logErr
try {
  $up = $false
  while (-not $up -and $sw.Elapsed.TotalSeconds -lt 90) {
    Start-Sleep -Milliseconds 100
    try { $r = Invoke-WebRequest "$base/actuator/health" -UseBasicParsing -TimeoutSec 2; $up = ($r.StatusCode -eq 200) } catch { $up = $false }
  }
  if (-not $up) { throw "Backend did not become healthy within 90 s. See $logErr" }
  $result.coldStartToFirstHealthyMs = [math]::Round($sw.Elapsed.TotalMilliseconds)
  $startedLine = Select-String -Path $logOut -Pattern 'Started BuildloftBackendApplication in ([\d.]+) seconds' | Select-Object -First 1
  if ($startedLine) { $result.springReportedStartSeconds = [double]$startedLine.Matches[0].Groups[1].Value }

  # --- first request vs warm requests
  $result.firstApiRequestMs = [math]::Round((Time-Request "$base/api/v1/features"), 1)
  $warm = 1..50 | ForEach-Object { Time-Request "$base/api/v1/features" }
  $result.warmSequential = [ordered]@{ requests = 50; medianMs = [math]::Round((Get-Median $warm), 1); p95Ms = [math]::Round((Get-Percentile $warm 95), 1); maxMs = [math]::Round(($warm | Measure-Object -Maximum).Maximum, 1) }

  # --- memory after warm-up (idle)
  Start-Sleep -Seconds 5
  $proc.Refresh()
  $result.idleWorkingSetMiB = [math]::Round($proc.WorkingSet64 / 1MB, 1)
  $result.idlePrivateMiB = [math]::Round($proc.PrivateMemorySize64 / 1MB, 1)
  $cpuBefore = $proc.TotalProcessorTime.TotalSeconds

  # --- load
  if ($RunK6) {
    $k6Script = (Resolve-Path (Join-Path $here '..\k6\smoke.js')).Path
    $k6Out = Join-Path $OutDir "$Label-k6"
    New-Item -ItemType Directory -Force $k6Out | Out-Null
    $k6Log = Join-Path $OutDir "$Label-k6.txt"
    # PowerShell 5.1 cannot pipe a file to a native command's stdin reliably; let cmd do the redirect.
    $cmd = "docker run --rm -i -e BASE_URL=http://host.docker.internal:$Port -v `"$k6Out`":/results grafana/k6:2.4.0 run - < `"$k6Script`" > `"$k6Log`" 2>&1"
    $k6 = Start-Process cmd -ArgumentList '/c', $cmd -PassThru -WindowStyle Hidden
    $peakWs = 0; $samples = New-Object System.Collections.Generic.List[double]
    while (-not $k6.HasExited) {
      Start-Sleep -Milliseconds 500
      $proc.Refresh()
      $samples.Add($proc.WorkingSet64 / 1MB)
    }
    $proc.Refresh()
    $result.k6ExitCode = $k6.ExitCode
    $result.underLoad = [ordered]@{
      peakWorkingSetMiB = [math]::Round(($samples | Measure-Object -Maximum).Maximum, 1)
      endWorkingSetMiB  = [math]::Round($proc.WorkingSet64 / 1MB, 1)
      cpuSecondsUsed    = [math]::Round($proc.TotalProcessorTime.TotalSeconds - $cpuBefore, 1)
      threadCount       = $proc.Threads.Count
    }
    $summaryFile = Join-Path $k6Out 'k6-summary.json'
    if (Test-Path $summaryFile) {
      $s = Get-Content $summaryFile -Raw | ConvertFrom-Json
      $d = $s.metrics.http_req_duration.values
      $result.k6 = [ordered]@{
        requests = $s.metrics.http_reqs.values.count
        requestsPerSecond = [math]::Round($s.metrics.http_reqs.values.rate, 1)
        failedRatePercent = [math]::Round($s.metrics.http_req_failed.values.rate * 100, 3)
        checksPassPercent = [math]::Round($s.metrics.checks.values.rate * 100, 2)
        maxVus = $s.metrics.vus_max.values.max
        durationMs = [ordered]@{ med = [math]::Round($d.med, 1); p90 = [math]::Round($d.'p(90)', 1); p95 = [math]::Round($d.'p(95)', 1); p99 = [math]::Round($d.'p(99)', 1); max = [math]::Round($d.max, 1) }
        thresholdsPassed = -not ($s.metrics.PSObject.Properties | Where-Object { $_.Value.thresholds -and ($_.Value.thresholds.PSObject.Properties | Where-Object { $_.Value -eq $false }) })
      }
    }
  }

  # --- database container
  try {
    $dbStats = (cmd /c 'docker stats --no-stream --format "{{.Name}}|{{.MemUsage}}|{{.CPUPerc}}" buildloft-db-1 2>&1')
    $result.dbContainer = "$dbStats"
  } catch { }
}
finally {
  if ($proc -and -not $proc.HasExited) { Stop-Process -Id $proc.Id -Force }
}

$file = Join-Path $OutDir "$Label-backend.json"
[IO.File]::WriteAllText($file, ($result | ConvertTo-Json -Depth 6))
"Wrote $file"
