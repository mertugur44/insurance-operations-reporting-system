[CmdletBinding()]
param(
    [switch] $Live,
    [ValidateRange(1, 65535)][int] $Port = 8080,
    [ValidateRange(1, 65535)][int] $OraclePort = 1524,
    [string] $Maven,
    [pscredential] $Credential
)

$ErrorActionPreference = 'Stop'
if (-not $Maven) {
    $command = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if ($command) {
        $Maven = $command.Source
    } else {
        $cache = Join-Path $env:USERPROFILE '.m2\wrapper\dists'
        $cached = Get-ChildItem -LiteralPath $cache -Force -Recurse -Filter mvn.cmd -ErrorAction SilentlyContinue |
            Select-Object -First 1
        if ($cached) { $Maven = $cached.FullName }
    }
}
if (-not $Maven) { throw 'Set -Maven to the path of mvn.cmd or add Maven to PATH.' }
if (-not $env:JAVA_HOME) {
    $jdk = 'C:\Program Files\Java\jdk-17'
    if (Test-Path -LiteralPath $jdk) { $env:JAVA_HOME = $jdk }
}

$root = Split-Path -Parent $PSScriptRoot
$dataset = Join-Path $PSScriptRoot 'analysis-evaluation.json'
$previousOraclePort = $env:ORACLE_PORT
$env:ORACLE_PORT = "$OraclePort"
$mode = $Live.IsPresent.ToString().ToLowerInvariant()
Push-Location -LiteralPath $root
try {
    if ($Live) {
        . "$PSScriptRoot/Connect-Analysis.ps1"
        $login = Connect-Analysis $Port $Credential
        $env:INSURANCE_EVAL_COOKIE = $login.Session.Cookies.GetCookieHeader([uri]"http://127.0.0.1:$Port/api/analysis")
        $env:INSURANCE_EVAL_CSRF = $login.Token
    }
    & $Maven -B -ntp -pl main-application -am '-Dtest=AnalysisEvaluationTest' '-Dsurefire.failIfNoSpecifiedTests=false' `
        '-Danalysis.evaluation=true' "-Danalysis.evaluation.live=$mode" "-Danalysis.evaluation.port=$Port" `
        "-Danalysis.evaluation.dataset=$dataset" test
    exit $LASTEXITCODE
} finally {
    if ($Live) {
        $env:INSURANCE_EVAL_COOKIE = $null
        $env:INSURANCE_EVAL_CSRF = $null
    }
    Pop-Location
    $env:ORACLE_PORT = $previousOraclePort
}
