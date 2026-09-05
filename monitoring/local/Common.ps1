#requires -Version 7.0
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$MonitoringRoot = $PSScriptRoot
$ProjectRoot = [IO.Path]::GetFullPath((Join-Path $MonitoringRoot '../..'))
$RuntimeRoot = Join-Path $MonitoringRoot 'runtime'
$RuntimeEnvFile = Join-Path $RuntimeRoot 'monitoring.env'

function Read-EnvFile([string] $Path) {
    $values = @{}
    if (Test-Path -LiteralPath $Path) {
        foreach ($line in Get-Content -LiteralPath $Path) {
            if ($line -match '^\s*([^#=\s]+)\s*=(.*)$') {
                $values[$Matches[1]] = $Matches[2].Trim().Trim('"').Trim("'")
            }
        }
    }
    return $values
}

function Write-Utf8([string] $Path, [string] $Value) {
    [IO.File]::WriteAllText($Path, $Value.Replace("`r`n", "`n"), [Text.UTF8Encoding]::new($false))
}

function Save-MonitoringEnv($Values) {
    Write-Utf8 $RuntimeEnvFile (($Values.GetEnumerator() | Sort-Object Key | ForEach-Object { "{0}={1}" -f $_.Key, $_.Value }) -join "`n")
}

function New-LocalPassword {
    return [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24)).ToLowerInvariant()
}

function Get-LocalDatabase {
    $values = Read-EnvFile (Join-Path $ProjectRoot '.env')
    foreach ($key in 'DB_LOCAL_URL', 'DB_LOCAL_USERNAME', 'DB_LOCAL_PASSWORD') {
        $override = [Environment]::GetEnvironmentVariable($key)
        if ($override) { $values[$key] = $override }
        if (-not $values.ContainsKey($key)) { throw "Missing $key in root .env or process environment." }
    }
    $uri = [Uri]($values.DB_LOCAL_URL -replace '^jdbc:', '')
    if ($uri.Host -notin 'localhost', '127.0.0.1', '::1', '[::1]') {
        throw 'This setup only modifies PostgreSQL on this development PC. DB_LOCAL_URL must use localhost.'
    }
    $psql = Get-Command psql -ErrorAction SilentlyContinue
    if (-not $psql) {
        $psql = Get-ChildItem 'C:/Program Files/PostgreSQL/*/bin/psql.exe' -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending | Select-Object -First 1
    }
    if (-not $psql) { throw 'Install PostgreSQL client tools or put psql on PATH.' }
    $executable = if ($psql -is [IO.FileInfo]) { $psql.FullName } else { $psql.Source }
    return @{ Host = $uri.Host; Port = $(if ($uri.Port -gt 0) { $uri.Port } else { 5432 });
        User = $values.DB_LOCAL_USERNAME; Password = $values.DB_LOCAL_PASSWORD; Psql = $executable }
}

function Invoke-LocalSql($Database, [string] $Sql, [string] $DatabaseName = 'postgres') {
    $previousPassword = $env:PGPASSWORD
    $previousTimeout = $env:PGCONNECT_TIMEOUT
    try {
        $env:PGPASSWORD = $Database.Password
        $env:PGCONNECT_TIMEOUT = '5'
        $output = $Sql | & $Database.Psql -X -qAt -v ON_ERROR_STOP=1 -h $Database.Host -p $Database.Port -U $Database.User -d $DatabaseName
        if ($LASTEXITCODE -ne 0) { throw 'Local PostgreSQL command failed.' }
        return ($output -join "`n").Trim()
    } finally {
        $env:PGPASSWORD = $previousPassword
        $env:PGCONNECT_TIMEOUT = $previousTimeout
    }
}

function Assert-PostgresMonitoring {
    $values = Read-EnvFile $RuntimeEnvFile
    $database = Get-LocalDatabase
    $database.User = 'weasel_monitor'
    $database.Password = $values.POSTGRES_MONITOR_PASSWORD
    $ready = Invoke-LocalSql $database @'
select current_setting('logging_collector') = 'on'
   and 'jsonlog' = any(string_to_array(replace(current_setting('log_destination'), ' ', ''), ','))
   and (select setting::int >= 0 from pg_settings where name = 'log_min_duration_statement')
   and exists(select from pg_extension where extname = 'pg_stat_statements');
select count(*) >= 0 from pg_stat_statements;
'@
    if ($ready -ne "t`nt") { throw 'PostgreSQL monitoring is not configured. Run Start-Monitoring.ps1 -ConfigurePostgres first.' }
}

function Invoke-MonitoringCompose {
    & docker compose --project-directory $ProjectRoot --env-file $RuntimeEnvFile -f (Join-Path $ProjectRoot 'compose.monitoring.yaml') @args
    if ($LASTEXITCODE -ne 0) { throw 'Monitoring Docker Compose command failed.' }
}

function Wait-LocalHttp([string] $Uri, [int] $TimeoutSeconds = 180, [switch] $SkipCertificateCheck) {
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    do {
        try {
            $null = Invoke-WebRequest $Uri -TimeoutSec 5 -SkipCertificateCheck:$SkipCertificateCheck
            return
        } catch { Start-Sleep -Seconds 2 }
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Timed out waiting for $Uri"
}
