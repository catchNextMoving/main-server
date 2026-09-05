#requires -Version 7.0
param([ValidateRange(1,65535)][int] $ApiPort = 8080)
. "$PSScriptRoot/Common.ps1"

$null = New-Item -ItemType Directory -Force $RuntimeRoot
& python (Join-Path $ProjectRoot 'monitoring/render.py') --config (Join-Path $MonitoringRoot 'render.json') --output (Join-Path $RuntimeRoot 'rendered')
if ($LASTEXITCODE -ne 0) { throw 'Monitoring dashboard/rule rendering failed. Python 3.10+ is required.' }
foreach ($directory in 'logs', 'weasel-api/logs', 'weasel-batch/logs') {
    $null = New-Item -ItemType Directory -Force (Join-Path $ProjectRoot $directory)
}
$values = Read-EnvFile $RuntimeEnvFile
foreach ($key in 'GRAFANA_PASSWORD', 'PMM_PASSWORD', 'POSTGRES_MONITOR_PASSWORD', 'METRICS_PASSWORD') {
    if (-not $values[$key]) { $values[$key] = New-LocalPassword }
}
$database = Get-LocalDatabase
$paths = (Invoke-LocalSql $database "select json_build_object('data', current_setting('data_directory'), 'logs', current_setting('log_directory'), 'timezone', current_setting('log_timezone'));") | ConvertFrom-Json
$logPath = if ([IO.Path]::IsPathRooted($paths.logs)) { $paths.logs } else { Join-Path $paths.data $paths.logs }
$values.POSTGRES_LOG_DIR = $logPath.Replace('\', '/')
$values.MONITORING_DB_HOST = 'host.docker.internal'
$values.MONITORING_DB_PORT = [string]$database.Port
$values.API_PORT = [string]$ApiPort
$searchScrape = ''
$searchAlloy = ''
if ($values.SEARCH_MONITORING_ENABLED -eq 'true') {
    $searchPort = [int]$values.SEARCH_METRICS_PORT
    if ($searchPort -lt 1 -or $searchPort -gt 65535) { throw 'Invalid search metrics port.' }
    if (-not (Test-Path -LiteralPath $values.SEARCH_LOG_DIR -PathType Container)) { throw 'Search log directory is unavailable.' }
    if (-not (Test-Path -LiteralPath (Join-Path $RuntimeRoot 'search-engine-password') -PathType Leaf)) { throw 'Search scrape password file is missing.' }
    $searchScrape = (Get-Content -Raw (Join-Path $MonitoringRoot 'prometheus/search-engine.yml.template')).Replace('__SEARCH_PORT__', [string]$searchPort).Replace('__SEARCH_USERNAME__', (ConvertTo-Json -InputObject $values.SEARCH_METRICS_USERNAME -Compress))
    $searchAlloy = (Get-Content -Raw (Join-Path $MonitoringRoot 'alloy/search-engine.alloy.template')).Replace('__SEARCH_PORT__', [string]$searchPort)
} else {
    $values.SEARCH_LOG_DIR = (Join-Path $RuntimeRoot 'search-engine-logs').Replace('\','/')
    $null = New-Item -ItemType Directory -Force $values.SEARCH_LOG_DIR
    if (-not (Test-Path (Join-Path $RuntimeRoot 'search-engine-password'))) { Write-Utf8 (Join-Path $RuntimeRoot 'search-engine-password') '' }
}
Save-MonitoringEnv $values

$template = Get-Content -Raw (Join-Path $MonitoringRoot 'prometheus/prometheus.yml.template')
Write-Utf8 (Join-Path $RuntimeRoot 'prometheus.yml') ($template.Replace('__METRICS_PASSWORD__', $values.METRICS_PASSWORD).Replace('__API_PORT__', [string]$ApiPort).TrimEnd() + "`n" + $searchScrape)
$alloyTemplate = Get-Content -Raw (Join-Path $MonitoringRoot 'alloy/config.alloy.template')
Write-Utf8 (Join-Path $RuntimeRoot 'config.alloy') ($alloyTemplate.Replace('__POSTGRES_LOG_TIMEZONE__', ($paths.timezone | ConvertTo-Json -Compress)) + "`n" + $searchAlloy)
Write-Utf8 (Join-Path $RuntimeRoot 'application.properties') @"
app.monitoring.enabled=true
app.monitoring.password=$($values.METRICS_PASSWORD)
management.endpoints.web.exposure.include=health,info,prometheus
"@
Write-Host 'Local monitoring configuration initialized. Credentials: monitoring/local/runtime/monitoring.env (ignored by Git).'
