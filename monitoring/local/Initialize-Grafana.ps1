#requires -Version 7.0
. "$PSScriptRoot/Common.ps1"
Wait-LocalHttp 'http://127.0.0.1:3001/api/health'
$values = Read-EnvFile $RuntimeEnvFile
$headers = @{ Authorization = 'Basic ' + [Convert]::ToBase64String(
    [Text.Encoding]::UTF8.GetBytes("admin:$($values.GRAFANA_PASSWORD)")) }
$api = 'http://127.0.0.1:3001/api'
$expected = @(Get-ChildItem (Join-Path $RuntimeRoot 'rendered/grafana/dashboards') -Filter '*.json' |
    ForEach-Object { (Get-Content -Raw $_.FullName | ConvertFrom-Json).uid })
$deadline = [DateTime]::UtcNow.AddSeconds(90)
do {
    $dashboards = Invoke-RestMethod "$api/search?type=dash-db&limit=1000" -Headers $headers -TimeoutSec 10
    $uids = @($dashboards | ForEach-Object { $_.uid })
    $missing = @($expected | Where-Object { $_ -notin $uids })
    if ($missing.Count -eq 0) { break }
    Start-Sleep -Seconds 3
} while ([DateTime]::UtcNow -lt $deadline)
if ($missing.Count) { throw "Grafana dashboard provisioning incomplete: $($missing -join ', ')" }

# Patch only the home dashboard; retain the user's theme and other preferences.
foreach ($scope in 'org', 'user') {
    $null = Invoke-RestMethod "$api/$scope/preferences" -Method Patch -Headers $headers `
        -ContentType 'application/json' -Body '{"homeDashboardUID":"weasel-local"}' -TimeoutSec 10
}
foreach ($dashboard in $dashboards | Where-Object { $_.uid -in $expected -and -not $_.isStarred }) {
    $null = Invoke-RestMethod "$api/user/stars/dashboard/uid/$($dashboard.uid)" -Method Post -Headers $headers -TimeoutSec 10
}
Write-Host 'Grafana: CatchNext overview is the home dashboard; local dashboards are starred.'
