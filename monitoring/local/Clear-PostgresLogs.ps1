#requires -Version 7.0
[CmdletBinding(SupportsShouldProcess)]
param()
. "$PSScriptRoot/Common.ps1"
. "$PSScriptRoot/PostgresLogRetention.ps1"

$database = Get-LocalDatabase
$paths = (Invoke-LocalSql $database @'
select json_build_object('data', current_setting('data_directory'),
    'logs', current_setting('log_directory'), 'filename', current_setting('log_filename'));
'@) | ConvertFrom-Json
$logPath = [IO.Path]::GetFullPath($paths.logs, [IO.Path]::GetFullPath($paths.data))
$values = Read-EnvFile $RuntimeEnvFile
if ($logPath -ne [IO.Path]::GetFullPath($values.POSTGRES_LOG_DIR)) { throw 'PostgreSQL log directory changed. Run Initialize-Monitoring.ps1 before cleanup.' }
if ($paths.filename -ne 'postgresql-%Y-%m-%d_%H%M%S.log') { throw 'Unsupported PostgreSQL log filename. Review retention matching before enabling cleanup.' }
$removed = @(Remove-ExpiredPostgresLogs -DataDirectory $paths.data -LogDirectory $logPath -WhatIf:$WhatIfPreference)
Write-Host "PostgreSQL log retention: 3 days; removed $($removed.Count) closed files."
