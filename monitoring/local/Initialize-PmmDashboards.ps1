#requires -Version 7.0
. "$PSScriptRoot/Common.ps1"
Wait-LocalHttp 'https://127.0.0.1:8443/graph/api/health' -SkipCertificateCheck
$values = Read-EnvFile $RuntimeEnvFile
$headers = @{ Authorization = 'Basic ' + [Convert]::ToBase64String(
    [Text.Encoding]::UTF8.GetBytes("admin:$($values.PMM_PASSWORD)")) }
$api = 'https://127.0.0.1:8443/graph/api'
$sources = Invoke-RestMethod "$api/datasources" -Headers $headers -SkipCertificateCheck -TimeoutSec 20
$metrics = @($sources | Where-Object { $_.name -eq 'Metrics' -and $_.type -eq 'prometheus' })
$clickhouse = @($sources | Where-Object { $_.name -eq 'ClickHouse' -and $_.type -eq 'grafana-clickhouse-datasource' })
if ($metrics.Count -ne 1 -or $clickhouse.Count -ne 1) { throw 'Expected PMM Metrics and ClickHouse datasources.' }

# PMM reuses the DB size already cached by postgres_exporter and stored in Prometheus.
$localMetricsUid = 'catchnext-local-prometheus'
$sourceBody = @{
    uid=$localMetricsUid; name='CatchNext Local Prometheus'; type='prometheus'; access='proxy'; isDefault=$false
    url='http://prometheus:9090'; jsonData=@{timeInterval='15s'; prometheusType='Prometheus'}
} | ConvertTo-Json -Depth 5
if ($sources | Where-Object uid -eq $localMetricsUid) {
    $null = Invoke-RestMethod "$api/datasources/uid/$localMetricsUid" -Method Put -Headers $headers -SkipCertificateCheck `
        -ContentType 'application/json' -Body $sourceBody -TimeoutSec 20
} else {
    $null = Invoke-RestMethod "$api/datasources" -Method Post -Headers $headers -SkipCertificateCheck `
        -ContentType 'application/json' -Body $sourceBody -TimeoutSec 20
}
$dbValues = Read-EnvFile (Join-Path $ProjectRoot '.env')
foreach ($key in 'DB_LOCAL_URL', 'DB_LOCAL_USERNAME') {
    $override = [Environment]::GetEnvironmentVariable($key)
    if ($override) { $dbValues[$key] = $override }
    if (-not $dbValues[$key]) { throw "Missing $key for the PMM application filter." }
}
$dbUri = [Uri]($dbValues.DB_LOCAL_URL -replace '^jdbc:', '')
$databaseName = [Uri]::UnescapeDataString($dbUri.AbsolutePath.TrimStart('/'))
if (-not $databaseName) { throw 'DB_LOCAL_URL must include the application database name.' }
$renderConfig = Get-Content -Raw (Join-Path $MonitoringRoot 'render.json') | ConvertFrom-Json -AsHashtable
$renderConfig.METRICS_UID = $metrics[0].uid
$renderConfig.APP_METRICS_UID = $localMetricsUid
$renderConfig.CLICKHOUSE_UID = $clickhouse[0].uid
$renderConfig.SERVICE_NAME = 'weasel-local-postgresql'
$renderConfig.DATABASE = $databaseName
$renderConfig.USERNAME = $dbValues.DB_LOCAL_USERNAME
$configPath = Join-Path $RuntimeRoot 'pmm-render.json'
Write-Utf8 $configPath ($renderConfig | ConvertTo-Json)
& python (Join-Path $ProjectRoot 'monitoring/render.py') --config $configPath --output (Join-Path $RuntimeRoot 'rendered') --components pmm
if ($LASTEXITCODE -ne 0) { throw 'PMM dashboard rendering failed.' }

# These UIDs are owned by this repository. Percona's provisioned dashboards are untouched.
$folderUid = 'catchnext-pmm'
$folders = Invoke-RestMethod "$api/folders?limit=1000" -Headers $headers -SkipCertificateCheck -TimeoutSec 20
if (-not ($folders | Where-Object uid -eq $folderUid)) {
    $null = Invoke-RestMethod "$api/folders" -Method Post -Headers $headers -SkipCertificateCheck `
        -ContentType 'application/json' -Body '{"uid":"catchnext-pmm","title":"CatchNext"}' -TimeoutSec 20
}
$starred = Invoke-RestMethod "$api/search?type=dash-db&starred=true&limit=1000" -Headers $headers -SkipCertificateCheck -TimeoutSec 20
$starredUids = @($starred | ForEach-Object { $_.uid })
foreach ($file in Get-ChildItem (Join-Path $RuntimeRoot 'rendered/pmm/dashboards') -Filter '*.json') {
    $json = Get-Content -Raw $file.FullName
    $dashboard = $json | ConvertFrom-Json
    $body = @{dashboard=$dashboard; folderUid=$folderUid; overwrite=$true} | ConvertTo-Json -Depth 80 -Compress
    $null = Invoke-RestMethod "$api/dashboards/db" -Method Post -Headers $headers -SkipCertificateCheck `
        -ContentType 'application/json' -Body $body -TimeoutSec 30
    if ($dashboard.uid -notin $starredUids) {
        $null = Invoke-RestMethod "$api/user/stars/dashboard/uid/$($dashboard.uid)" -Method Post `
            -Headers $headers -SkipCertificateCheck -TimeoutSec 20
    }
}
foreach ($scope in 'org', 'user') {
    $null = Invoke-RestMethod "$api/$scope/preferences" -Method Patch -Headers $headers -SkipCertificateCheck `
        -ContentType 'application/json' -Body '{"homeDashboardUID":"catchnext-pmm-postgres"}' -TimeoutSec 20
}
Write-Host 'PMM: CatchNext PostgreSQL dashboard and filtered Query Analytics links are configured.'
