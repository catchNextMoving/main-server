#requires -Version 7.0
param([string] $PostgresServiceName)
. "$PSScriptRoot/Common.ps1"
if (-not (Test-Path $RuntimeEnvFile)) { throw 'Run Initialize-Monitoring.ps1 first.' }
$values = Read-EnvFile $RuntimeEnvFile
$database = Get-LocalDatabase
$snapshotPath = Join-Path $RuntimeRoot 'postgres-settings-before.json'
$settingsSql = @'
select json_object_agg(name, setting) from pg_settings where name in
('shared_preload_libraries','logging_collector','log_destination','log_min_duration_statement',
 'log_parameter_max_length','log_parameter_max_length_on_error','track_io_timing');
'@
$settings = (Invoke-LocalSql $database $settingsSql) | ConvertFrom-Json -AsHashtable
$service = $null
if ($PostgresServiceName) {
    $service = Get-CimInstance Win32_Service | Where-Object Name -eq $PostgresServiceName
    $dataDirectory = Invoke-LocalSql $database 'show data_directory;'
    if (-not $service -or $service.Name -notmatch '^postgresql' -or
        -not $service.PathName.Replace('\', '/').Contains($dataDirectory.Replace('\', '/'))) {
        throw 'The selected Windows service must belong to the PostgreSQL data directory connected by DB_LOCAL_URL.'
    }
}
if (-not (Test-Path $snapshotPath)) { Write-Utf8 $snapshotPath ($settings | ConvertTo-Json) }

$libraries = @($settings.shared_preload_libraries.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_ })
if ('pg_stat_statements' -notin $libraries) { $libraries += 'pg_stat_statements' }
$destinations = @($settings.log_destination.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_ })
if ('jsonlog' -notin $destinations) { $destinations += 'jsonlog' }
$preload = ($libraries -join ',').Replace("'", "''")
$destination = ($destinations -join ',').Replace("'", "''")
$null = Invoke-LocalSql $database @"
ALTER SYSTEM SET shared_preload_libraries = '$preload';
ALTER SYSTEM SET logging_collector = on;
ALTER SYSTEM SET log_destination = '$destination';
ALTER SYSTEM SET log_min_duration_statement = '500ms';
ALTER SYSTEM SET log_parameter_max_length = 0;
ALTER SYSTEM SET log_parameter_max_length_on_error = 0;
ALTER SYSTEM SET track_io_timing = on;
SELECT pg_reload_conf();
"@

$requiresRestart = $settings.shared_preload_libraries -ne ($libraries -join ',') -or $settings.logging_collector -ne 'on'
if ($requiresRestart) {
    if (-not $PostgresServiceName) {
        throw 'PostgreSQL needs one restart. Restart your local DB, then run this script again; on Windows pass -PostgresServiceName <service> to restart automatically.'
    }
    try {
        Restart-Service -Name $service.Name -ErrorAction Stop
    } catch {
        throw "Settings are saved but Windows requires Administrator privileges to restart PostgreSQL. In Administrator PowerShell run: Restart-Service $($service.Name). Then rerun Start-Monitoring.ps1 -ConfigurePostgres."
    }
    (Get-Service -Name $service.Name).WaitForStatus('Running', [TimeSpan]::FromSeconds(30))
}
$previousMonitorPassword = $env:WEASEL_MONITOR_DB_PASSWORD
try {
    $env:WEASEL_MONITOR_DB_PASSWORD = $values.POSTGRES_MONITOR_PASSWORD
    $null = Invoke-LocalSql $database (Get-Content -Raw (Join-Path $MonitoringRoot 'postgres/monitoring.sql'))
} finally { $env:WEASEL_MONITOR_DB_PASSWORD = $previousMonitorPassword }
Assert-PostgresMonitoring
Write-Host 'Local PostgreSQL: pg_stat_statements, JSON slow logs (500ms), and restricted monitoring role configured.'
