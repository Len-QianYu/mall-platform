param(
    [Parameter(Mandatory, Position = 0)][ValidateSet('baseline','index','redis')][string]$Name,
    [Parameter(Position = 1)][ValidateRange(1,10000)][int]$Threads = 50,
    [Parameter(Position = 2)][ValidateRange(1,86400)][int]$Duration = 60,
    [switch]$DryRun
)
$ErrorActionPreference = 'Stop'
$projectRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))
$categoryRoot = [IO.Path]::GetFullPath((Join-Path $projectRoot "docs/performance/product/$Name"))
$archiveRoot = Join-Path $categoryRoot 'runs'
$runId = [DateTime]::UtcNow.AddHours(8).ToString('yyyy-MM-dd_HHmmss') + '-' + $Name + '-' + [Guid]::NewGuid().ToString('N').Substring(0,6)
$runRoot = [IO.Path]::GetFullPath((Join-Path $archiveRoot $runId))
if (-not $runRoot.StartsWith($archiveRoot + [IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)) { throw 'Run directory is outside the archive root' }
if (Test-Path -LiteralPath $runRoot) { throw 'Run archive already exists' }
if ($DryRun) {
    Write-Output "Category: $Name"
    Write-Output "Archive: $runRoot"
    Write-Output "Warmup: 10 clients / 10 seconds per scenario"
    Write-Output "Measured: $Threads clients / $Duration seconds per scenario"
    Write-Output 'Saved categories: raw, reports, scripts, sql'
    exit 0
}
$jmeterHome = if ($env:JMETER_HOME) { $env:JMETER_HOME } else { 'C:\Jmeter\apache-jmeter-5.6.3' }
$jmeter = Join-Path $jmeterHome 'bin/jmeter.bat'
if (-not (Test-Path -LiteralPath $jmeter)) { throw 'JMeter was not found. Set JMETER_HOME first.' }
New-Item -ItemType Directory -Path $archiveRoot -Force | Out-Null
New-Item -ItemType Directory -Path $runRoot | Out-Null
foreach ($folder in @('raw','reports','scripts','sql')) { New-Item -ItemType Directory -Path (Join-Path $runRoot $folder) | Out-Null }
foreach ($file in @('product.jmx','keywords.csv','ProductBenchmarkData.java','data.ps1','data.cmd')) { Copy-Item -LiteralPath (Join-Path $PSScriptRoot $file) -Destination (Join-Path $runRoot "scripts/$file") }
foreach ($file in @('schema.sql','bench-product.sql','cleanup-product.sql')) { Copy-Item -LiteralPath (Join-Path $PSScriptRoot "sql/$file") -Destination (Join-Path $runRoot "sql/$file") }
$metadata = [ordered]@{ name=$Name; category=$Name; dataset='product-bench-v2-plush'; started_at=[DateTimeOffset]::UtcNow.ToOffset([TimeSpan]::FromHours(8)).ToString('o'); timezone='Asia/Shanghai'; threads=$Threads; duration_seconds=$Duration; warmup_threads=10; warmup_seconds=10 }
$metadata | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runRoot 'run.json') -Encoding UTF8
foreach ($file in @('scripts/product.jmx','scripts/keywords.csv','scripts/ProductBenchmarkData.java','scripts/data.ps1','scripts/data.cmd','sql/schema.sql','sql/bench-product.sql','sql/cleanup-product.sql')) {
    $hash = Get-FileHash -LiteralPath (Join-Path $runRoot $file) -Algorithm SHA256
    "$($hash.Hash.ToLowerInvariant())  $file" | Add-Content -LiteralPath (Join-Path $runRoot 'inputs.sha256') -Encoding UTF8
}
@"
# Product benchmark: $Name

Run time: $($metadata.started_at) / Asia/Shanghai.

- raw/: warmup samples, measured samples and JMeter logs.
- reports/: measured JMeter HTML dashboard.
- scripts/: exact test plan and search-word inputs.
- sql/: input schema and deterministic product-data script copies.

SQL copies document the preparation scripts; this runner does not recreate database data.
"@ | Set-Content -LiteralPath (Join-Path $runRoot 'README.md') -Encoding UTF8
Push-Location (Join-Path $runRoot 'scripts')
try {
    & $jmeter -n -t product.jmx -Jthreads=10 -Jduration=10 -l (Join-Path $runRoot 'raw/warmup.jtl') -j (Join-Path $runRoot 'raw/warmup.log')
    if ($LASTEXITCODE -ne 0) { throw 'Warmup failed. See archived logs.' }
    & $jmeter -n -t product.jmx "-Jthreads=$Threads" "-Jduration=$Duration" -l (Join-Path $runRoot 'raw/result.jtl') -j (Join-Path $runRoot 'raw/jmeter.log') -e -o (Join-Path $runRoot 'reports/jmeter')
    if ($LASTEXITCODE -ne 0) { throw 'Measured run failed. See archived logs.' }
} finally { Pop-Location }
Write-Output "Report: $(Join-Path $runRoot 'reports/jmeter/index.html')"
