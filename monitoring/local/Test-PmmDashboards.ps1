#requires -Version 7.0
. "$PSScriptRoot/Common.ps1"
$values = Read-EnvFile $RuntimeEnvFile
$headers = @{ Authorization = 'Basic ' + [Convert]::ToBase64String(
    [Text.Encoding]::UTF8.GetBytes("admin:$($values.PMM_PASSWORD)")) }
$api = 'https://127.0.0.1:8443/graph/api'
$dashboard = (Invoke-RestMethod "$api/dashboards/uid/catchnext-pmm-postgres" -Headers $headers -SkipCertificateCheck -TimeoutSec 20).dashboard
$variables = @{}
foreach ($variable in $dashboard.templating.list) { $variables[$variable.name] = $variable.current.value }
function Expand-PmmQuery([string] $Query) {
    $Query = $Query.Replace('$__rate_interval', '5m')
    foreach ($name in $variables.Keys) {
        $value = [string]$variables[$name]
        $Query = $Query.Replace(('${' + $name + ':sqlstring}'), ("'" + $value.Replace("'", "''") + "'"))
        $promValue = $value.Replace('\', '\\').Replace('"', '\"').Replace("`n", '\n')
        $Query = $Query.Replace(('${' + $name + '}'), $promValue)
    }
    return $Query
}

foreach ($scope in 'org', 'user') {
    $preferences = Invoke-RestMethod "$api/$scope/preferences" -Headers $headers -SkipCertificateCheck -TimeoutSec 20
    if ($preferences.homeDashboardUID -ne $dashboard.uid) { throw "PMM $scope home dashboard is not configured." }
}
$checked = 0
foreach ($panel in $dashboard.panels) {
    foreach ($target in $panel.targets) {
        if (-not $target.PSObject.Properties['expr']) { continue }
        $query = Expand-PmmQuery $target.expr
        $uri = "$api/datasources/proxy/uid/$($panel.datasource.uid)/api/v1/query?query=" + [Uri]::EscapeDataString($query)
        $result = Invoke-RestMethod $uri -Headers $headers -SkipCertificateCheck -TimeoutSec 20
        if ($result.status -ne 'success' -or @($result.data.result).Count -eq 0) {
            throw "PMM panel has no current metrics: $($panel.title) / $($target.refId). Allow a few collection cycles after startup."
        }
        if ($panel.title -eq '테이블 정리 상태 · DB 전체') {
            # One vector feeds the table pivot: each table must have exactly four unique measures.
            $groups = $result.data.result | Group-Object { $_.metric.table }
            foreach ($group in $groups) {
                $measures = @($group.Group | ForEach-Object { $_.metric.measure } | Sort-Object -Unique)
                if ($group.Count -ne 4 -or $measures.Count -ne 4) { throw "Incomplete/duplicate vacuum table row: $($group.Name)" }
            }
            Write-Host "PASS: $(@($groups).Count) tables have complete, unique row-count and VACUUM measures."
        }
        $checked++
    }
}
Write-Host "PASS: $checked PMM metric queries return data, including WAL."

$sqlTarget = ($dashboard.panels | Where-Object title -like 'SQL별 실행 통계*').targets[0]
$from = [DateTimeOffset]::UtcNow.AddHours(-3)
$to = [DateTimeOffset]::UtcNow
$queryBody = @{
    from = [string]$from.ToUnixTimeMilliseconds(); to = [string]$to.ToUnixTimeMilliseconds()
    queries = @(@{refId='A'; datasource=$sqlTarget.datasource; rawSql=(Expand-PmmQuery $sqlTarget.rawSql)
        format=1; queryType='table'; intervalMs=60000; maxDataPoints=1000})
} | ConvertTo-Json -Depth 12
$result = Invoke-RestMethod "$api/ds/query" -Method Post -Headers $headers -SkipCertificateCheck `
    -ContentType 'application/json' -Body $queryBody -TimeoutSec 30
if ($result.results.A.status -ne 200) { throw 'PMM SQL dashboard query failed.' }
$rows = $result.results.A.frames[0].data.values
if ($rows[0].Count -eq 0) { throw 'No application SQL in the last three hours. Run the local API before checking QAN.' }
for ($index = 0; $index -lt $rows[0].Count; $index++) {
    $calls = [double]$rows[1][$index]
    $average = [double]$rows[2][$index]
    $total = [double]$rows[3][$index]
    if ($calls -le 0 -or [Math]::Abs($average * $calls - $total) -gt [Math]::Max(1e-8, $total * 1e-6)) {
        throw 'Displayed SQL mean does not reconcile with execution count and total time.'
    }
}
Write-Host 'PASS: SQL counts, weighted means and total execution times reconcile.'

$body = @{
    period_start_from=$from.ToString('o'); period_start_to=$to.ToString('o')
    group_by='queryid'; columns=@('query_time'); order_by='-query_time'; limit=5
    labels=@(@{key='service_name';value=@($variables.service_name)},
        @{key='database';value=@($variables.database)}, @{key='username';value=@($variables.username)})
} | ConvertTo-Json -Depth 8
$qan = Invoke-RestMethod 'https://127.0.0.1:8443/v1/qan/metrics:getReport' -Method Post `
    -Headers $headers -SkipCertificateCheck -ContentType 'application/json' -Body $body -TimeoutSec 30
if (-not $qan.PSObject.Properties['total_rows'] -or [long]$qan.total_rows -lt 1) {
    throw 'Query Analytics returned no data for the dashboard service/database/user filters.'
}
Write-Host 'PASS: Query Analytics returns application SQL for the dashboard filters.'
