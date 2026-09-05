#requires -Version 7.0
param(
    [string] $SearchRoot,
    [string] $PasswordFile,
    [string] $Username = 'prometheus',
    [ValidateRange(1,65535)][int] $Port = 8000
)
. "$PSScriptRoot/Common.ps1"
if (-not $SearchRoot) { $SearchRoot = [IO.Path]::GetFullPath((Join-Path $ProjectRoot '../../analyze')) }
if (-not $PasswordFile) { $PasswordFile = Join-Path $SearchRoot '.run/search-monitoring-password' }
$password = (Get-Content -Raw -LiteralPath $PasswordFile).Trim()
if (-not $password) { throw 'Search monitoring password file is empty.' }
$logDirectory = Join-Path $SearchRoot 'logs'
if (-not (Test-Path -LiteralPath (Join-Path $logDirectory 'search-engine.json') -PathType Leaf)) {
    throw 'Enable MONITORING_JSON_LOGS and MONITORING_LOG_FILE=logs/search-engine.json in the search server first.'
}
$headers = @{Authorization='Basic '+[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${Username}:$password"))}
$response = Invoke-WebRequest "http://127.0.0.1:$Port/metrics" -Headers $headers -TimeoutSec 10
if ($response.Content -notmatch '(?m)^search_worker_limit ') { throw 'Search endpoint did not return the agreed metrics.' }
$null = New-Item -ItemType Directory -Force $RuntimeRoot
Write-Utf8 (Join-Path $RuntimeRoot 'search-engine-password') $password
$values = Read-EnvFile $RuntimeEnvFile
$values.SEARCH_MONITORING_ENABLED = 'true'
$values.SEARCH_METRICS_PORT = [string]$Port
$values.SEARCH_METRICS_USERNAME = $Username
$values.SEARCH_LOG_DIR = [IO.Path]::GetFullPath($logDirectory).Replace('\','/')
Save-MonitoringEnv $values
$apiPort = if ($values.API_PORT) { [int]$values.API_PORT } else { 8080 }
& "$PSScriptRoot/Initialize-Monitoring.ps1" -ApiPort $apiPort
Write-Host 'Search monitoring connected. Recreate/restart the local collectors to apply the generated configuration.'
