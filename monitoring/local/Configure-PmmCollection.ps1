#requires -Version 7.0
. "$PSScriptRoot/Common.ps1"
$values = Read-EnvFile $RuntimeEnvFile
$headers = @{ Authorization = 'Basic ' + [Convert]::ToBase64String(
    [Text.Encoding]::UTF8.GetBytes("admin:$($values.PMM_PASSWORD)")) }
$deadline = [DateTime]::UtcNow.AddSeconds(60)
$agents = @()
do {
    try {
        $inventory = (Invoke-MonitoringCompose exec -T pmm-client pmm-admin list --json) | ConvertFrom-Json
    } catch {
        if ([DateTime]::UtcNow -ge $deadline) { throw }
        Start-Sleep -Seconds 2
        continue
    }
    $service = @($inventory.service | Where-Object service_name -eq 'weasel-local-postgresql')
    $agents = @()
    if ($service.Count -eq 1) {
        $agents = @($inventory.agent | Where-Object {
            $_.service_id -eq $service[0].service_id -and $_.agent_type -eq 'AGENT_TYPE_POSTGRES_EXPORTER'
        })
    }
    if ($agents.Count -eq 1) { break }
    Start-Sleep -Seconds 2
} while ([DateTime]::UtcNow -lt $deadline)
if ($agents.Count -ne 1) { throw 'Expected one registered PostgreSQL exporter before configuring collection.' }
$uri = "https://127.0.0.1:8443/v1/inventory/agents/$($agents[0].agent_id)"
$agent = (Invoke-RestMethod $uri -Headers $headers -SkipCertificateCheck -TimeoutSec 20).postgres_exporter
$disabled = @()
if ($agent.PSObject.Properties['disabled_collectors']) { $disabled = @($agent.disabled_collectors) }
if ('database' -notin $disabled) {
    # Update the existing agent; retain its ID, service, credentials, labels and other exclusions.
    $body = @{postgres_exporter=@{disable_collectors=@($disabled + 'database')}} | ConvertTo-Json -Depth 5
    $null = Invoke-RestMethod $uri -Method Put -Headers $headers -SkipCertificateCheck `
        -ContentType 'application/json' -Body $body -TimeoutSec 20
}
Write-Host 'PMM: duplicate database collector disabled; DB size is owned by the separate postgres_exporter.'
