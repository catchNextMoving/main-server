#requires -Version 7.0
param(
    [switch] $ConfigurePostgres,
    [string] $PostgresServiceName,
    [ValidateRange(1,65535)][int] $ApiPort = 8080
)
. "$PSScriptRoot/Common.ps1"
& docker info --format '{{.ServerVersion}}'
if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop with Linux containers, then retry.' }
& "$PSScriptRoot/Initialize-Monitoring.ps1" -ApiPort $ApiPort
if ($ConfigurePostgres) { & "$PSScriptRoot/Configure-Postgres.ps1" -PostgresServiceName $PostgresServiceName }
Assert-PostgresMonitoring
# Local raw logs are cleaned at monitoring startup; no host scheduled task is installed.
& "$PSScriptRoot/Clear-PostgresLogs.ps1"
Invoke-MonitoringCompose config --quiet

# Start PMM Server before issuing the client registration token.
Invoke-MonitoringCompose up -d prometheus grafana loki alloy postgres-exporter redis-session-exporter redis-search-exporter pmm-server
# Reload generated collector configuration and Grafana provisioning on each start.
Invoke-MonitoringCompose restart prometheus alloy grafana
Wait-LocalHttp 'http://127.0.0.1:3001/api/health'
& "$PSScriptRoot/Initialize-Grafana.ps1"
& "$PSScriptRoot/Initialize-Pmm.ps1"
Invoke-MonitoringCompose up -d pmm-client
& "$PSScriptRoot/Configure-PmmCollection.ps1"
Write-Host 'Grafana: http://localhost:3001 | PMM: http://localhost:8081 | Prometheus: http://localhost:9090'
Write-Host 'Login: admin; passwords are in monitoring/local/runtime/monitoring.env.'
Write-Host 'Start/restart weasel-api with the local profile and repository-root working directory to enable metrics.'
