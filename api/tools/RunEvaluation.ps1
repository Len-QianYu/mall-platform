param(
    [string[]] $Case = @('orders_detail', 'orders_other_account', 'refund_confirm', 'refund_cancel', 'refund_repeat_confirm', 'knowledge_refund_conditions'),
    [double] $Interval = 5
)
$ErrorActionPreference = 'Stop'
$evaluationApiRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$evaluationAiRoot = (Resolve-Path (Join-Path $evaluationApiRoot '../ai-project')).Path
$evaluationPython = Join-Path $evaluationAiRoot '.venv/Scripts/python.exe'
$evaluationRecord = Join-Path $evaluationApiRoot 'target/evaluation-fixtures.json'
$evaluationSeeded = $false
$evaluationProcess = $null
$evaluationChildPid = $null
$evaluationStatus = 2
Push-Location $evaluationApiRoot
try {
    & ./mvnw.cmd -q -DskipTests compile dependency:build-classpath '-Dmdep.outputFile=target/knowledge-classpath.txt'
    if ($LASTEXITCODE) { throw 'Evaluation classpath preparation failed' }
    $evaluationClasspath = (Get-Content -Raw target/knowledge-classpath.txt).Trim() + ';target/classes'
    & java --class-path $evaluationClasspath tools/EvaluationData.java seed
    if ($LASTEXITCODE) { throw 'Fixture seed failed; existing fixtures are retained' }
    $evaluationSeeded = $true
    $evaluationRun = (Get-Content -Raw $evaluationRecord | ConvertFrom-Json).fixture_run_id
    Push-Location $evaluationAiRoot
    try {
        & $evaluationPython -m eval.prepare_knowledge $evaluationRecord
        if ($LASTEXITCODE) { throw 'Isolated corpus indexing failed' }
    } finally { Pop-Location }
    & java --class-path $evaluationClasspath tools/EvaluationData.java publish
    if ($LASTEXITCODE) { throw 'Owned knowledge publication failed' }
    $evaluationOut = Join-Path $evaluationApiRoot 'target/evaluation-server.out.log'
    $evaluationErr = Join-Path $evaluationApiRoot 'target/evaluation-server.err.log'
    $evaluationArgs = @('-Dspring.devtools.restart.enabled=false', '--class-path', ('"' + $evaluationClasspath + '"'),
        'tools/EvaluationServer.java', '--server.port=18080', '--server.address=127.0.0.1', '--debug=false',
        '--logging.level.root=WARN', '--spring.datasource.druid.stat-view-servlet.enabled=false',
        '--product-notification.delivery-enabled=false', '--seckill.expiry-enabled=false',
        '--seckill.executor.enabled=false', '--alipay.enabled=false', '--payment.mock-enabled=true')
    $evaluationProcess = Start-Process java -ArgumentList $evaluationArgs -WorkingDirectory $evaluationApiRoot -WindowStyle Hidden `
        -RedirectStandardOutput $evaluationOut -RedirectStandardError $evaluationErr -PassThru
    $evaluationDeadline = (Get-Date).AddSeconds(60)
    while ((Get-Date) -lt $evaluationDeadline) {
        $evaluationReady = Select-String -Path $evaluationOut -Pattern 'EVALUATION_READY: pid=(\d+) port=18080' -ErrorAction SilentlyContinue
        if ($evaluationReady) {
            $evaluationChildPid = [int] $evaluationReady.Matches[0].Groups[1].Value
            $evaluationChild = Get-CimInstance Win32_Process -Filter "ProcessId=$evaluationChildPid"
            if ($evaluationChildPid -ne $evaluationProcess.Id -and $evaluationChild.ParentProcessId -ne $evaluationProcess.Id) {
                $evaluationChildPid = $null
                throw 'Server process ownership could not be verified'
            }
            break
        }
        if ($evaluationProcess.HasExited) { throw 'Owned server exited; inspect target logs' }
        Start-Sleep -Milliseconds 500
    }
    if (-not $evaluationChildPid) { throw 'Owned server startup timed out' }
    $evaluationRunArgs = @('-m', 'eval.run', '--mode', 'live', '--split', 'all', '--bindings', $evaluationRecord,
        '--java-url', 'http://127.0.0.1:18080', '--interval', $Interval)
    foreach ($evaluationCaseId in $Case) { $evaluationRunArgs += @('--case', $evaluationCaseId) }
    Push-Location $evaluationAiRoot
    try { & $evaluationPython @evaluationRunArgs; $evaluationStatus = $LASTEXITCODE } finally { Pop-Location }
} finally {
    if ($evaluationProcess -and -not $evaluationChildPid) {
        # Source launchers may start a child JVM before printing readiness.
        $evaluationChildren = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($evaluationProcess.Id)" -ErrorAction SilentlyContinue
        foreach ($evaluationOwnedChild in ($evaluationChildren | Where-Object { $_.Name -eq 'java.exe' })) {
            Stop-Process -Id $evaluationOwnedChild.ProcessId -ErrorAction SilentlyContinue
        }
    }
    if ($evaluationChildPid) { Stop-Process -Id $evaluationChildPid -ErrorAction SilentlyContinue }
    if ($evaluationProcess) { Stop-Process -Id $evaluationProcess.Id -ErrorAction SilentlyContinue }
    if ($evaluationSeeded) {
        if ((Get-Content -Raw $evaluationRecord | ConvertFrom-Json).fixture_run_id -ne $evaluationRun) { throw 'Fixture ownership changed; cleanup refused' }
        Push-Location $evaluationAiRoot
        try {
            & $evaluationPython -m eval.prepare_knowledge $evaluationRecord --cleanup
            if ($LASTEXITCODE) { throw 'Vector cleanup failed; bindings retained for recovery' }
        } finally { Pop-Location }
        & java --class-path $evaluationClasspath tools/EvaluationData.java cleanup
        if ($LASTEXITCODE) { throw 'Owned database cleanup failed; bindings retained for recovery' }
    }
    Pop-Location
}
exit $evaluationStatus
