#requires -Version 7.0
. "$PSScriptRoot/Common.ps1"
# Keep monitoring history, credentials, PostgreSQL and existing Redis containers.
Invoke-MonitoringCompose stop
