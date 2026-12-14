[CmdletBinding()]
param([switch]$NoBrowser)

& "$PSScriptRoot\scripts\LocalApplication.ps1" -Action Restart -NoBrowser:$NoBrowser
