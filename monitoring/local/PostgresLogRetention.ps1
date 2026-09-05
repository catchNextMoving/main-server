#requires -Version 7.0

function Assert-LogPathWithoutLinks([string] $Path) {
    $item = Get-Item -LiteralPath $Path -Force -ErrorAction Stop
    while ($null -ne $item) {
        if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Refusing linked path: $($item.FullName)" }
        $item = if ($item -is [IO.DirectoryInfo]) { $item.Parent } else { $item.Directory }
    }
}

function Get-PostgresActiveLogs([string] $DataDirectory, [string] $LogDirectory) {
    $metadata = Join-Path $DataDirectory 'current_logfiles'
    Assert-LogPathWithoutLinks $metadata
    $prefix = [IO.Path]::GetFullPath($LogDirectory).TrimEnd('\', '/') + [IO.Path]::DirectorySeparatorChar
    $active = @(foreach ($line in Get-Content -LiteralPath $metadata -ErrorAction Stop) {
        if ($line -notmatch '^(stderr|csvlog|jsonlog) (.+)$') { throw 'Invalid PostgreSQL current_logfiles; cleanup aborted.' }
        $path = [IO.Path]::GetFullPath($Matches[2], [IO.Path]::GetFullPath($DataDirectory))
        if (-not $path.StartsWith($prefix, [StringComparison]::OrdinalIgnoreCase)) { throw 'Active log is outside the configured log directory.' }
        $path
    })
    if ($active.Count -eq 0) { throw 'No active PostgreSQL logs found; cleanup aborted.' }
    return $active
}

function Remove-ExpiredPostgresLogs {
    [CmdletBinding(SupportsShouldProcess)]
    param(
        [Parameter(Mandatory)][string] $DataDirectory,
        [Parameter(Mandatory)][string] $LogDirectory,
        [DateTime] $CutoffUtc = [DateTime]::UtcNow.AddDays(-3)
    )
    Assert-LogPathWithoutLinks $DataDirectory
    Assert-LogPathWithoutLinks $LogDirectory
    $root = [IO.Path]::GetFullPath($LogDirectory).TrimEnd('\', '/')
    if ($root -eq [IO.Path]::GetFullPath($DataDirectory).TrimEnd('\', '/')) { throw 'Log directory must be separate from the PostgreSQL data directory.' }
    # Fail closed before inspecting deletion candidates. Never recurse into directories.
    $null = Get-PostgresActiveLogs $DataDirectory $root
    foreach ($file in Get-ChildItem -LiteralPath $root -File -Force -ErrorAction Stop) {
        if ($file.Name -notmatch '^postgresql-\d{4}-\d{2}-\d{2}_\d{6}\.(log|json|csv)$') { continue }
        if ($file.Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
        if ($file.LastWriteTimeUtc -ge $CutoffUtc) { continue }
        if (-not $file.DirectoryName.Equals($root, [StringComparison]::OrdinalIgnoreCase)) { throw 'Deletion candidate escaped the log directory.' }
        # Re-read rotation metadata immediately before each deletion and recheck modification time.
        $active = @(Get-PostgresActiveLogs $DataDirectory $root)
        $file.Refresh()
        if ($file.FullName -in $active -or $file.LastWriteTimeUtc -ge $CutoffUtc) { continue }
        Assert-LogPathWithoutLinks $file.FullName
        if ($PSCmdlet.ShouldProcess($file.FullName, 'Delete closed PostgreSQL log older than 3 days')) {
            Remove-Item -LiteralPath $file.FullName -ErrorAction Stop
            $file.FullName
        }
    }
}
