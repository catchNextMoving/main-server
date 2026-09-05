#requires -Version 7.0
. "$PSScriptRoot/Common.ps1"
Wait-LocalHttp 'https://127.0.0.1:8443/graph/api/health' -SkipCertificateCheck
$values = Read-EnvFile $RuntimeEnvFile
$basic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("admin:$($values.PMM_PASSWORD)"))
$headers = @{ Authorization = "Basic $basic" }
$api = 'https://127.0.0.1:8443/graph/api'

# Some PMM images initialize Grafana before reading GF_SECURITY_ADMIN_PASSWORD.
try {
    $null = Invoke-RestMethod "$api/user" -Headers $headers -SkipCertificateCheck
} catch {
    if (-not $_.Exception.Response -or [int]$_.Exception.Response.StatusCode -ne 401) { throw }
    # Do not echo CLI output: some versions print the new password.
    $null = Invoke-MonitoringCompose exec -T -e "LOCAL_PMM_PASSWORD=$($values.PMM_PASSWORD)" pmm-server sh -c 'grafana cli --homepath /usr/share/grafana --config /etc/grafana/grafana.ini admin reset-admin-password "$LOCAL_PMM_PASSWORD"'
    $null = Invoke-RestMethod "$api/user" -Headers $headers -SkipCertificateCheck
}

if (-not $values['PMM_SERVICE_TOKEN']) {
    $accounts = Invoke-RestMethod "$api/serviceaccounts/search?query=weasel-local-agent" -Headers $headers -SkipCertificateCheck
    $account = $accounts.serviceAccounts | Where-Object { $_.name -eq 'weasel-local-agent' } | Select-Object -First 1
    if (-not $account) {
        $account = Invoke-RestMethod "$api/serviceaccounts" -Method Post -Headers $headers -ContentType 'application/json' -Body '{"name":"weasel-local-agent","role":"Admin"}' -SkipCertificateCheck
    }
    $token = Invoke-RestMethod "$api/serviceaccounts/$($account.id)/tokens" -Method Post -Headers $headers -ContentType 'application/json' -Body '{"name":"local-compose"}' -SkipCertificateCheck
    $values.PMM_SERVICE_TOKEN = $token.key
    Save-MonitoringEnv $values
}

$settings = Invoke-RestMethod 'https://127.0.0.1:8443/v1/server/settings' -Headers $headers -SkipCertificateCheck
if ($settings.settings.data_retention -ne '259200s') {
    throw 'PMM retention must be 3 days. Recreate pmm-server with the current compose.monitoring.yaml.'
}

& "$PSScriptRoot/Initialize-PmmDashboards.ps1"
