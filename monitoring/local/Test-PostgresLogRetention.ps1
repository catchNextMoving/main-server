#requires -Version 7.0
. "$PSScriptRoot/Common.ps1"
. "$PSScriptRoot/PostgresLogRetention.ps1"
$testRoot = Join-Path ([IO.Path]::GetTempPath()) ('weasel-retention-' + [Guid]::NewGuid().ToString('N'))
$logRoot = Join-Path $testRoot 'log'
$null = New-Item -ItemType Directory -Path $logRoot -Force
$cutoff = [DateTime]::UtcNow.AddDays(-3)
$activeName = 'postgresql-2026-01-01_000000.log'
$oldNames = @('postgresql-2026-01-02_000000.log', 'postgresql-2026-01-02_000000.json')
$keepNames = @($activeName, 'postgresql-2026-01-03_000000.log', 'postgresql-2026-01-04_000000.json', 'other.log', 'postgresql-not-a-timestamp.log')
try {
    foreach ($name in $oldNames + $keepNames) {
        $path = Join-Path $logRoot $name
        [IO.File]::WriteAllText($path, 'test log')
        [IO.File]::SetLastWriteTimeUtc($path, $cutoff.AddDays(-1))
    }
    [IO.File]::SetLastWriteTimeUtc((Join-Path $logRoot $keepNames[1]), $cutoff.AddMinutes(1))
    [IO.File]::SetLastWriteTimeUtc((Join-Path $logRoot $keepNames[2]), $cutoff)
    $metadata = Join-Path $testRoot 'current_logfiles'
    [IO.File]::WriteAllText($metadata, "stderr log/$activeName")

    # Missing/empty metadata must abort before deleting anything.
    [IO.File]::WriteAllText($metadata, '')
    $failed = $false
    try { Remove-ExpiredPostgresLogs $testRoot $logRoot -CutoffUtc $cutoff } catch { $failed = $true }
    if (-not $failed -or @(Get-ChildItem -LiteralPath $logRoot -File).Count -ne 7) { throw 'Empty metadata did not fail closed.' }

    [IO.File]::WriteAllText($metadata, 'stderr ../outside.log')
    $failed = $false
    try { Remove-ExpiredPostgresLogs $testRoot $logRoot -CutoffUtc $cutoff } catch { $failed = $true }
    if (-not $failed -or @(Get-ChildItem -LiteralPath $logRoot -File).Count -ne 7) { throw 'Out-of-scope active path did not fail closed.' }

    [IO.File]::WriteAllText($metadata, "stderr log/$activeName")
    $null = Remove-ExpiredPostgresLogs $testRoot $logRoot -CutoffUtc $cutoff -WhatIf
    if (@(Get-ChildItem -LiteralPath $logRoot -File).Count -ne 7) { throw 'Preview deleted files.' }
    $deleted = @(Remove-ExpiredPostgresLogs $testRoot $logRoot -CutoffUtc $cutoff)
    if ($deleted.Count -ne 2) { throw 'Expected exactly two expired closed logs to be deleted.' }
    foreach ($name in $keepNames) {
        if (-not (Test-Path -LiteralPath (Join-Path $logRoot $name))) { throw "Protected file was deleted: $name" }
    }
    if (@(Remove-ExpiredPostgresLogs $testRoot $logRoot -CutoffUtc $cutoff).Count -ne 0) { throw 'Cleanup is not idempotent.' }
    Write-Host 'PASS: expired logs removed; active, fresh, boundary and unrelated files preserved; invalid metadata rejected; preview and repeat runs safe.'
} finally {
    # Only remove the explicitly created test files and empty directories; no recursive deletion.
    foreach ($name in $oldNames + $keepNames) {
        $path = Join-Path $logRoot $name
        if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path }
    }
    $metadata = Join-Path $testRoot 'current_logfiles'
    if (Test-Path -LiteralPath $metadata) { Remove-Item -LiteralPath $metadata }
    [IO.Directory]::Delete($logRoot)
    [IO.Directory]::Delete($testRoot)
}
