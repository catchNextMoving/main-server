#requires -Version 7.0
param(
    [switch] $GenerateTraffic,
    [ValidateRange(15,300)][int] $TimeoutSeconds = 90
)
. "$PSScriptRoot/Common.ps1"
$values = Read-EnvFile $RuntimeEnvFile
if (-not $values.API_PORT) { throw 'Run Start-Monitoring.ps1 first.' }

Invoke-MonitoringCompose config --quiet
Invoke-MonitoringCompose exec -T prometheus promtool check config /etc/prometheus/prometheus.yml
Invoke-MonitoringCompose exec -T alloy alloy validate /etc/alloy/config.alloy
Assert-PostgresMonitoring
foreach ($uri in 'http://127.0.0.1:9090/-/ready', 'http://127.0.0.1:3100/ready',
    'http://127.0.0.1:12345/-/ready', 'http://127.0.0.1:3001/api/health') {
    Wait-LocalHttp $uri -TimeoutSeconds $TimeoutSeconds
}

$api = "http://127.0.0.1:$($values.API_PORT)"
$headers = @{ Authorization = 'Basic ' + [Convert]::ToBase64String(
    [Text.Encoding]::UTF8.GetBytes("prometheus:$($values.METRICS_PASSWORD)")) }
$anonymous = Invoke-WebRequest "$api/actuator/prometheus" -SkipHttpErrorCheck -TimeoutSec 10
if ($anonymous.StatusCode -ne 401) { throw 'Metrics must reject anonymous requests with HTTP 401.' }
$metrics = Invoke-WebRequest "$api/actuator/prometheus" -Headers $headers -TimeoutSec 10
if ($metrics.Content -notmatch 'jvm_memory_used_bytes') { throw 'API did not return JVM metrics.' }
foreach ($name in 'tomcat_threads_busy_threads', 'tomcat_threads_config_max_threads',
    'executor_queued_tasks', 'weasel_search_sse_connections', 'weasel_search_completion_seconds_count') {
    if ($metrics.Content -notmatch "(?m)^$name\{") { throw "API is missing $name. Rebuild/restart the local API." }
}
Write-Host 'PASS: API metrics authentication and JVM metrics.'

$grafanaHeaders = @{ Authorization = 'Basic ' + [Convert]::ToBase64String(
    [Text.Encoding]::UTF8.GetBytes("admin:$($values.GRAFANA_PASSWORD)")) }
foreach ($uid in 'prometheus', 'loki') {
    $health = Invoke-RestMethod "http://127.0.0.1:3001/api/datasources/uid/$uid/health" -Headers $grafanaHeaders -TimeoutSec 15
    if ($health.status -ne 'OK') { throw "Grafana datasource $uid is unhealthy." }
}
foreach ($uid in 'weasel-local', 'weasel-local-api', 'weasel-local-jvm', 'weasel-local-postgres', 'weasel-local-redis', 'weasel-local-logs', 'weasel-local-alerts', 'weasel-local-search-engine') {
    $dashboard = Invoke-RestMethod "http://127.0.0.1:3001/api/dashboards/uid/$uid" -Headers $grafanaHeaders -TimeoutSec 10
    if ($dashboard.dashboard.panels.Count -eq 0) { throw "Dashboard $uid has no panels." }
}
$preferences = Invoke-RestMethod 'http://127.0.0.1:3001/api/user/preferences' -Headers $grafanaHeaders -TimeoutSec 10
if ($preferences.homeDashboardUID -ne 'weasel-local') { throw 'Run Initialize-Grafana.ps1 to configure the home dashboard.' }
$starred = Invoke-RestMethod 'http://127.0.0.1:3001/api/search?type=dash-db&starred=true' -Headers $grafanaHeaders -TimeoutSec 10
$starredUids = @($starred | ForEach-Object { $_.uid })
foreach ($uid in 'weasel-local', 'weasel-local-api', 'weasel-local-jvm', 'weasel-local-postgres', 'weasel-local-redis', 'weasel-local-logs', 'weasel-local-alerts', 'weasel-local-search-engine') {
    if ($uid -notin $starredUids) { throw "Dashboard $uid is missing from admin favorites. Run Initialize-Grafana.ps1." }
}
Write-Host 'PASS: provisioned dashboards and Grafana datasource connections.'

if ($GenerateTraffic) {
    1..5 | ForEach-Object { $null = Invoke-WebRequest "$api/api/v1/public/ping" -TimeoutSec 10 }
    $database = Get-LocalDatabase
    $database.User = 'weasel_monitor'
    $database.Password = $values.POSTGRES_MONITOR_PASSWORD
    # PMM 3.7.1 keys pg_stat_statements snapshots by queryid only. Use a SQL shape reserved
    # for this monitoring role/database, distinct from app/manual pg_sleep probes.
    # Comments/literals alone do not distinguish normalized query IDs.
    $callsSql = "select coalesce(sum(calls),0) from pg_stat_statements where userid=(select oid from pg_roles where rolname=current_user) and dbid=(select oid from pg_database where datname=current_database()) and query ~ '^select pg_sleep.*current_setting';"
    $before = [long](Invoke-LocalSql $database $callsSql)
    $smokeId = 'weasel_monitoring_smoke_' + [Guid]::NewGuid().ToString('N')
    $null = Invoke-LocalSql $database "select pg_sleep(0.6), current_setting('log_min_duration_statement') /* $smokeId */;"
    $after = [long](Invoke-LocalSql $database $callsSql)
    if ($after -le $before) { throw 'Smoke query was not counted by pg_stat_statements.' }
    Write-Host 'PASS: read-only slow query captured by pg_stat_statements.'
}

$deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
do {
    $targets = (Invoke-RestMethod 'http://127.0.0.1:9090/api/v1/targets' -TimeoutSec 10).data.activeTargets
    $unhealthy = @($targets | Where-Object health -ne 'up')
    $jobs = @($targets | ForEach-Object { $_.labels.job })
    $expectedJobs = @('weasel-api','postgres','prometheus','loki','alloy','redis')
    if ($values.SEARCH_MONITORING_ENABLED -eq 'true') { $expectedJobs += 'search-engine' }
    $missing = @($expectedJobs | Where-Object { $_ -notin $jobs })
    if ($unhealthy.Count -eq 0 -and $missing.Count -eq 0) { break }
    Start-Sleep -Seconds 3
} while ([DateTime]::UtcNow -lt $deadline)
if ($unhealthy.Count -gt 0 -or $missing.Count -gt 0) {
    $unhealthy | Select-Object @{n='job';e={$_.labels.job}},health,lastError | Format-Table | Out-Host
    throw "Prometheus targets are not healthy. Missing jobs: $($missing -join ', ')"
}
$pg = Invoke-RestMethod ('http://127.0.0.1:9090/api/v1/query?query=' + [Uri]::EscapeDataString('pg_up{job="postgres"}')) -TimeoutSec 10
if (-not $pg.data.result -or $pg.data.result[0].value[1] -ne '1') { throw 'PostgreSQL exporter cannot connect to the database.' }
Write-Host 'PASS: all Prometheus targets and PostgreSQL connection.'
$redis = Invoke-RestMethod ('http://127.0.0.1:9090/api/v1/query?query=' + [Uri]::EscapeDataString('redis_up{job="redis"}')) -TimeoutSec 10
if (@($redis.data.result).Count -ne 2 -or @($redis.data.result | Where-Object { $_.value[1] -ne '1' }).Count -gt 0) {
    throw 'Both local Redis instances must be available. Start compose.local.yaml or check the monitoring Redis ports.'
}

$queries = @(@{Query='{environment="local",service="weasel-api"}'; Since='72h'})
if ($GenerateTraffic) {
    $logsDashboard = Get-Content -Raw (Join-Path $RuntimeRoot 'rendered/grafana/dashboards/logs.json') | ConvertFrom-Json
    $slowPanel = $logsDashboard.panels | Where-Object title -eq 'PostgreSQL 슬로쿼리 · 500ms 이상'
    $slowQuery = $slowPanel.targets[0].expr.Replace('${search:doublequote}', ('"' + $smokeId + '"'))
    $slowQuery = $slowQuery.Replace('${sql_origin:regex}', 'monitoring')
    $queries += @{Query=$slowQuery; Since='5m'}
}
foreach ($query in $queries) {
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    do {
        $logs = Invoke-RestMethod ("http://127.0.0.1:3100/loki/api/v1/query_range?since=$($query.Since)&limit=1&query=" + [Uri]::EscapeDataString($query.Query)) -TimeoutSec 10
        if (@($logs.data.result).Count -gt 0) { break }
        Start-Sleep -Seconds 3
    } while ([DateTime]::UtcNow -lt $deadline)
    if (@($logs.data.result).Count -eq 0) { throw "No logs found for $($query.Query) within $($query.Since)." }
}
Write-Host 'PASS: application logs within retention and this run''s slow-query log in Loki.'
Wait-LocalHttp 'http://127.0.0.1:8081/graph/api/health' -TimeoutSeconds $TimeoutSeconds
$pmmLogin = Invoke-WebRequest 'http://localhost:8081/graph/login' -TimeoutSec 15
if ($pmmLogin.BaseResponse.RequestMessage.RequestUri.Scheme -ne 'http' -or $pmmLogin.Content -notmatch 'grafanaBootData') {
    throw 'PMM local browser login must load over loopback HTTP without a certificate warning.'
}
Write-Host 'PASS: PMM local browser login is accessible over HTTP.'
Wait-LocalHttp 'https://127.0.0.1:8443/graph/api/health' -SkipCertificateCheck -TimeoutSeconds $TimeoutSeconds
$deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
do {
    $inventory = (Invoke-MonitoringCompose exec -T pmm-client pmm-admin list --json) | ConvertFrom-Json
    $types = @()
    $service = @($inventory.service | Where-Object service_name -eq 'weasel-local-postgresql')
    $running = @($inventory.agent | Where-Object { $_.status -eq 'RUNNING' -and -not $_.disabled })
    if ($service.Count -eq 1) {
        $types = @($running | Where-Object service_id -eq $service[0].service_id | ForEach-Object agent_type)
        if ('AGENT_TYPE_POSTGRES_EXPORTER' -in $types -and 'AGENT_TYPE_QAN_POSTGRESQL_PGSTATEMENTS_AGENT' -in $types) { break }
    }
    Start-Sleep -Seconds 3
} while ([DateTime]::UtcNow -lt $deadline)
if ($service.Count -ne 1 -or 'AGENT_TYPE_POSTGRES_EXPORTER' -notin $types -or 'AGENT_TYPE_QAN_POSTGRESQL_PGSTATEMENTS_AGENT' -notin $types) {
    throw 'PMM PostgreSQL exporter and pgstatements QAN agent must both be running for exactly one local service.'
}
Write-Host 'PASS: PMM PostgreSQL exporter and Query Analytics agent are running.'

if ($GenerateTraffic) {
    $pmmHeaders = @{ Authorization = 'Basic ' + [Convert]::ToBase64String(
        [Text.Encoding]::UTF8.GetBytes("admin:$($values.PMM_PASSWORD)")) }
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    do {
        $body = @{
            period_start_from = [DateTime]::UtcNow.AddMinutes(-15).ToString('o')
            period_start_to = [DateTime]::UtcNow.ToString('o')
            group_by = 'queryid'
            search = 'pg_sleep'
            columns = @('query_time')
            order_by = 'query_time'
            limit = 10
            labels = @(@{key='service_name'; value=@('weasel-local-postgresql')},
                @{key='database'; value=@('postgres')}, @{key='username'; value=@('weasel_monitor')})
        } | ConvertTo-Json -Depth 6
        $report = Invoke-RestMethod 'https://127.0.0.1:8443/v1/qan/metrics:getReport' -Method Post `
            -Headers $pmmHeaders -ContentType 'application/json' -Body $body -SkipCertificateCheck -TimeoutSec 20
        # PMM omits protobuf zero-value fields until the first collection is stored.
        $totalRows = 0
        if ($report.PSObject.Properties['total_rows']) { $totalRows = [long]$report.total_rows }
        if ($totalRows -gt 0) { break }
        Start-Sleep -Seconds 3
    } while ([DateTime]::UtcNow -lt $deadline)
    if ($totalRows -lt 1) { throw 'PMM Query Analytics has not stored a recent pg_sleep execution.' }
    Write-Host 'PASS: PMM Query Analytics returns persisted test-query statistics.'
}
