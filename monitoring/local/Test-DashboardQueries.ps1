#requires -Version 7.0
. "$PSScriptRoot/Common.ps1"
$checked = 0
$empty = @()
foreach ($file in Get-ChildItem (Join-Path $RuntimeRoot 'rendered/grafana/dashboards') -Filter '*.json') {
    $dashboard = Get-Content -Raw $file.FullName | ConvertFrom-Json
    foreach ($panel in $dashboard.panels) {
        if ($panel.type -in 'row', 'text') { continue }
        foreach ($target in $panel.targets) {
            $query = $target.expr.Replace('$__rate_interval', '1m').Replace('$__range', '1h')
            $query = [regex]::Replace($query, '\$\{\w+(?::regex|:raw)?\}', '.*')
            $query = $query.Replace('${search:doublequote}', '""')
            $encoded = [Uri]::EscapeDataString($query)
            $url = if ($panel.datasource.uid -eq 'loki') {
                "http://127.0.0.1:3100/loki/api/v1/query_range?since=1h&limit=1&query=$encoded"
            } else {
                "http://127.0.0.1:9090/api/v1/query?query=$encoded"
            }
            try {
                $request = @{Uri=$url; TimeoutSec=15}
                $result = Invoke-RestMethod @request
                if ($result.status -ne 'success') { throw 'Query failed.' }
            } catch {
                throw "Dashboard query failed: $($dashboard.title) / $($panel.title) / $($target.refId): $_"
            }
            if (@($result.data.result).Count -eq 0) { $empty += "$($dashboard.title) / $($panel.title)" }
            $checked++
        }
    }
}
Write-Host "PASS: $checked dashboard queries accepted by Prometheus/Loki with All filters."
if ($empty.Count) {
    Write-Host 'Currently empty panels (traffic, completed SSE, and active alerts may be absent):'
    $empty | Sort-Object -Unique | ForEach-Object { Write-Host "  $_" }
}
