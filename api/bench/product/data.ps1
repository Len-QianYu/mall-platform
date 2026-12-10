param(
    [Parameter(Mandatory, Position = 0)][ValidateSet('seed','cleanup')][string]$Action,
    [ValidatePattern('^[A-Za-z0-9_]{1,64}$')][string]$Database,
    [switch]$DryRun
)
$ErrorActionPreference = 'Stop'
$dataApiRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$dataProjectRoot = Split-Path -Parent $dataApiRoot
$dataImages = @(
    @{ Source='web/src/assets/ai-pals/claude/claude分类.png'; Target='bench-plush-claude.png' },
    @{ Source='web/src/assets/ai-pals/deepseek/deepseek分类.png'; Target='bench-plush-deepseek.png' },
    @{ Source='web/src/assets/ai-pals/gpt/gpt分类.png'; Target='bench-plush-gpt.png' },
    @{ Source='web/src/assets/ai-pals/gemini/gemini分类 .png'; Target='bench-plush-gemini.png' }
)
if ($DryRun) {
    Write-Output "Action: $Action"
    Write-Output ('Database: ' + $(if ($Database) { $Database } else { 'DB_NAME from api/.env' }))
    Write-Output 'Dataset: 100000 plush products, IDs 1001-101000, 4 current categories'
    if ($Action -eq 'seed') {
        foreach ($image in $dataImages) {
            if (-not (Test-Path -LiteralPath (Join-Path $dataProjectRoot $image.Source))) { throw 'Missing plush image' }
        }
        Write-Output 'Images: 4 existing project assets -> RustFS'
    }
    Write-Output 'Cache: clear only product caches after the SQL operation'
    exit 0
}
Push-Location -LiteralPath $dataApiRoot
try {
    $dataMaven = Get-Command 'mvn.cmd' -ErrorAction SilentlyContinue
    if ($dataMaven) {
        & $dataMaven.Source -B -ntp -DskipTests compile dependency:build-classpath '-Dmdep.outputFile=target/product-benchmark-classpath.txt'
    } else {
        & './mvnw.cmd' -B -ntp -DskipTests compile dependency:build-classpath '-Dmdep.outputFile=target/product-benchmark-classpath.txt'
    }
    if ($LASTEXITCODE -ne 0) { throw 'Maven preparation failed' }
    $dataClasspath = (Get-Content -LiteralPath 'target/product-benchmark-classpath.txt' -Raw).Trim() + ';target/classes'
    if ($Action -eq 'seed') {
        $dataImageRoot = Join-Path $dataApiRoot 'target/product-benchmark-images'
        New-Item -ItemType Directory -Path (Join-Path $dataImageRoot 'images') -Force | Out-Null
        foreach ($image in $dataImages) {
            Copy-Item -LiteralPath (Join-Path $dataProjectRoot $image.Source) -Destination (Join-Path $dataImageRoot ('images/' + $image.Target))
        }
        & java --class-path $dataClasspath tools/MigrateUploads.java $dataImageRoot
        if ($LASTEXITCODE -ne 0) { throw 'Plush image preparation failed' }
    }
    $dataArguments = @('--class-path',$dataClasspath,'bench/product/ProductBenchmarkData.java',$Action)
    if ($Database) { $dataArguments += @('--database',$Database) }
    & java @dataArguments
    if ($LASTEXITCODE -ne 0) { throw 'Product benchmark data operation failed' }
} finally { Pop-Location }
