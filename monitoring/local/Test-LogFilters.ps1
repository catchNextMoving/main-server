#requires -Version 7.0
. "$PSScriptRoot/Common.ps1"
$values = Read-EnvFile $RuntimeEnvFile
$dashboard = Get-Content -Raw (Join-Path $RuntimeRoot 'rendered/grafana/dashboards/logs.json') | ConvertFrom-Json
$marker = 'weasel_log_filter_smoke_' + [Guid]::NewGuid().ToString('N')
$database = Get-LocalDatabase
if ($database.User -eq 'weasel_monitor') { throw 'Application and monitoring DB accounts must be distinct.' }
# Only read-only waiting queries; no application records or log settings change.
$null = Invoke-LocalSql $database "SELECT pg_sleep(0.6) /* ${marker}_application */;"
$database.User = 'weasel_monitor'
$database.Password = $values.POSTGRES_MONITOR_PASSWORD
$null = Invoke-LocalSql $database "SELECT pg_sleep(0.6) /* ${marker}_monitoring */;"
function Read-TestLogs([string] $Query) {
    $result = Invoke-RestMethod ('http://127.0.0.1:3100/loki/api/v1/query_range?since=5m&limit=10&query=' +
        [Uri]::EscapeDataString($Query)) -TimeoutSec 10
    foreach ($stream in $result.data.result) {
        foreach ($entry in $stream.values) { ($entry[1] | ConvertFrom-Json).message }
    }
}
$deadline = [DateTime]::UtcNow.AddSeconds(30)
do {
    $messages = @(Read-TestLogs ('{service="postgresql"} |= "' + $marker + '"'))
    if ($messages.Count -ge 2) { break }
    Start-Sleep -Seconds 2
} while ([DateTime]::UtcNow -lt $deadline)
if ($messages.Count -lt 2) { throw 'Both read-only slow-query logs must reach Loki.' }
foreach ($panel in $dashboard.panels | Where-Object id -in 2,3) {
    foreach ($origin in 'application','monitoring','system','.*') {
        $query = $panel.targets[0].expr.Replace('${service:regex}','.*').Replace('${level:regex}','.*')
        $query = $query.Replace('${search:doublequote}', ('"' + $marker + '"')).Replace('${sql_origin:regex}', $origin)
        $messages = @(Read-TestLogs $query)
        $expected = switch ($origin) { '.*' {2}; 'system' {0}; default {1} }
        if ($messages.Count -ne $expected) { throw "$($panel.title): $origin returned $($messages.Count), expected $expected." }
        if ($origin -in 'application','monitoring' -and $messages[0] -notlike "*${marker}_${origin}*") {
            throw "$($panel.title): $origin included the wrong account."
        }
    }
}
Write-Host 'PASS: service/slow-query filters separate accounts; All preserves both original logs.'
