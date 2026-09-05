#requires -Version 7.0
param([switch] $GenerateTraffic)
. "$PSScriptRoot/Common.ps1"
$values = Read-EnvFile $RuntimeEnvFile
if ($values.SEARCH_MONITORING_ENABLED -ne 'true') { throw 'Connect-SearchMonitoring.ps1 must run first.' }
$port = [int]$values.SEARCH_METRICS_PORT
$password = Get-Content -Raw (Join-Path $RuntimeRoot 'search-engine-password')
$headers = @{Authorization='Basic '+[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("$($values.SEARCH_METRICS_USERNAME):$password"))}
$uri = "http://127.0.0.1:$port/metrics"
if ((Invoke-WebRequest $uri -SkipHttpErrorCheck -TimeoutSec 10).StatusCode -ne 401) { throw 'Anonymous search metrics must return 401.' }
$wrongHeaders = @{Authorization='Basic '+[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('prometheus:invalid-smoke-credential'))}
if ((Invoke-WebRequest $uri -Headers $wrongHeaders -SkipHttpErrorCheck -TimeoutSec 10).StatusCode -ne 401) { throw 'Incorrect search credentials must return 401.' }
$metrics = Invoke-WebRequest $uri -Headers $headers -TimeoutSec 10
if ($metrics.Content -notmatch '(?m)^search_worker_limit ') { throw 'Required search metrics are missing.' }
$smokeId = 'monitoring-smoke-' + [Guid]::NewGuid().ToString('N')
if ($GenerateTraffic) {
    # No image/prompt/market parameters: local metadata fallback and clarification only.
    # This path does not invoke OpenAI, market DB reads, Redis coordination or Spring writes.
    foreach ($attempt in 1..2) {
        if ($attempt -eq 2) { Start-Sleep -Seconds 20 }
        $result = Invoke-RestMethod "http://127.0.0.1:$port/api/v1/analysis/search" -Method Post -ContentType 'application/json' `
            -Body (@{request_id=$smokeId} | ConvertTo-Json -Compress) -TimeoutSec 10
        if ($result.status -ne 'needs_clarification') { throw 'Unexpected result for the empty-input smoke request.' }
    }
}
$deadline = [DateTime]::UtcNow.AddSeconds(90)
do {
    $target = @((Invoke-RestMethod 'http://127.0.0.1:9090/api/v1/targets').data.activeTargets | Where-Object {$_.labels.job -eq 'search-engine'})
    $healthy = $target.Count -eq 1 -and $target[0].health -eq 'up' -and $target[0].labels.environment -eq 'local'
    $query = '{service="search-engine",environment="local",instance="host.docker.internal:' + $port + '"} | json'
    if ($GenerateTraffic) { $query += ' | request_id="' + $smokeId + '"' }
    $logs = Invoke-RestMethod ('http://127.0.0.1:3100/loki/api/v1/query_range?since=1h&limit=10&query=' + [Uri]::EscapeDataString($query))
    if ($healthy -and $logs.data.result.Count) { break }
    Start-Sleep -Seconds 3
} while ([DateTime]::UtcNow -lt $deadline)
if (-not $healthy) { throw 'Docker Prometheus cannot scrape the search server.' }
if (-not $logs.data.result.Count) { throw 'Search JSON events were not received by Loki.' }
if ($GenerateTraffic) {
    foreach ($metric in 'search_http_requests_total','search_operations_total','search_stage_duration_seconds_count') {
        $query = 'sum(' + $metric + '{job="search-engine",environment="local"})'
        $result = Invoke-RestMethod ('http://127.0.0.1:9090/api/v1/query?query=' + [Uri]::EscapeDataString($query))
        if (-not $result.data.result.Count -or [double]$result.data.result[0].value[1] -le 0) { throw "No actual samples collected for $metric." }
    }
}
Write-Host 'PASS: search metrics authentication, Docker scrape, matching instance labels and JSON logs in Loki.'
if ($GenerateTraffic) { Write-Host 'PASS: actual HTTP, search-operation and stage samples collected from safe clarification requests.' }
