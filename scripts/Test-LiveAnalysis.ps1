[CmdletBinding()]
param(
    [ValidateRange(1, 65535)][int] $Port = 8080,
    [switch] $PortfolioOnly,
    [pscredential] $Credential
)

$ErrorActionPreference = 'Stop'
$analysisUrl = "http://127.0.0.1:$Port/api/analysis"
. "$PSScriptRoot/Connect-Analysis.ps1"
$login = Connect-Analysis $Port $Credential
$headers = @{ Accept = 'text/event-stream' }
$headers[$login.Header] = $login.Token

$istanbul = [TimeZoneInfo]::FindSystemTimeZoneById('Turkey Standard Time')
$today = [TimeZoneInfo]::ConvertTimeFromUtc([DateTime]::UtcNow, $istanbul).Date
$month = $today.AddDays(1 - $today.Day)
$presets = @(
    @{ Tool = 'PORTFOLIO'; From = $month.AddMonths(-12); To = $month.AddDays(-1)
       Question = 'Portföyümüzdeki poliçeleri ve primleri ürün bazında karşılaştır.' }
    @{ Tool = 'PAYMENTS'; From = $today.AddDays(-364); To = $today
       Question = 'Gecikmiş ödemeleri ve tahsilat önceliklerini değerlendir.' }
    @{ Tool = 'CLAIMS'; From = $month.AddMonths(-12); To = $month.AddDays(-1)
       Question = 'Hasar dosyalarını, talep tutarlarını ve açık dosyaları incele.' }
    @{ Tool = 'RENEWALS'; From = $today; To = $today.AddDays(30)
       Question = 'Yenileme dönemi yaklaşan poliçeleri incele.' }
    @{ Tool = 'MONTHLY'; From = $month.AddMonths(-3); To = $month.AddDays(-1)
       Question = 'Aylık performansı poliçe, prim, tahsilat ve hasar göstergelerine göre karşılaştır.' }
)
if ($PortfolioOnly) { $presets = @($presets | Where-Object { $_.Tool -eq 'PORTFOLIO' }) }
$expectedStages = 'ANALYSIS_STARTED,TOOL_STARTED,TOOL_COMPLETED,FINDINGS_STARTED,ANALYSIS_VALIDATED,REPORTING_STARTED,REPORTING_COMPLETED'

$failed = 0
foreach ($preset in $presets) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    try {
        $from = $preset.From.ToString('yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
        $to = $preset.To.ToString('yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
        $request = @{ question = $preset.Question; from = $from; to = $to; product = $null } | ConvertTo-Json -Compress
        $response = Invoke-WebRequest -UseBasicParsing -Uri $analysisUrl -TimeoutSec 105 -Method Post `
            -WebSession $login.Session -Headers $headers -ContentType 'application/json; charset=utf-8' `
            -Body ([Text.Encoding]::UTF8.GetBytes($request))

        $eventName = ''
        $steps = @()
        $results = @()
        foreach ($line in ($response.Content -split '\r?\n')) {
            if ($line -match '^event:\s*(step|result)$') {
                $eventName = $Matches[1]
            } elseif ($eventName -and $line -match '^data:\s*(.+)$') {
                $eventData = ConvertFrom-Json -InputObject $Matches[1]
                if ($eventName -eq 'step') { $steps += $eventData }
                if ($eventName -eq 'result') { $results += $eventData }
                $eventName = ''
            }
        }
        $stages = ($steps | Where-Object { $_.stage -ne 'RETRY' } | ForEach-Object { $_.stage }) -join ','
        $toolSteps = @($steps | Where-Object { $_.tool } | ForEach-Object { $_.tool })
        $status = if ($results.Count -eq 1) { $results[0].status } else { 'MISSING_OR_DUPLICATE_RESULT' }
        $result = if ($results.Count -eq 1) { $results[0] }
        if ($PortfolioOnly -and $status -eq 'COMPLETED') {
            $comparisons = @($result.findings | Where-Object {
                $_.comparison -and $_.evidence.source -eq 'PORTFOLIO' -and $_.comparison.source -eq 'PORTFOLIO' -and
                $_.evidence.metric -eq $_.comparison.metric -and $_.evidence.currency -eq $_.comparison.currency -and
                $_.evidence.from -eq $_.comparison.from -and $_.evidence.to -eq $_.comparison.to -and
                $_.evidence.product -ne $_.comparison.product
            })
            if ($comparisons.Count -eq 0) { $status = 'MISSING_PORTFOLIO_COMPARISON' }
        }
        if ($status -eq 'COMPLETED' -and $stages -eq $expectedStages -and
            ($toolSteps -join ',') -eq "$($preset.Tool),$($preset.Tool)" -and
            $result.scope.from -eq $from -and $result.scope.to -eq $to -and $null -eq $result.scope.product -and
            $result.findings.Count -gt 0 -and $result.priorities.Count -gt 0 -and
            @($result.findings | Where-Object { $_.evidence.source -ne $preset.Tool }).Count -eq 0) {
            Write-Output ("{0} PASS {1:N2}s" -f $preset.Tool, $timer.Elapsed.TotalSeconds)
        } else {
            $failed++
            Write-Output ("{0} FAIL ({1}) {2:N2}s" -f $preset.Tool, $status, $timer.Elapsed.TotalSeconds)
        }
    } catch {
        $failed++
        Write-Output ("{0} FAIL ({1}) {2:N2}s" -f $preset.Tool, $_.Exception.GetType().Name, $timer.Elapsed.TotalSeconds)
    }
}

if ($failed -gt 0) { throw "$failed of $($presets.Count) live analysis presets failed. Check the server's analysis diagnostics." }
