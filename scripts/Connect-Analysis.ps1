function Connect-Analysis([int]$Port, [pscredential]$Credential) {
    $base = "http://127.0.0.1:$Port"
    if (-not $Credential) { $Credential = Get-Credential -Message 'MU Sigorta' }
    $session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $csrf = Invoke-RestMethod "$base/csrf" -WebSession $session -TimeoutSec 10
    $form = @{ username = $Credential.UserName
               password = $Credential.GetNetworkCredential().Password
               _csrf = $csrf.token }
    Invoke-WebRequest "$base/login" -Method Post -Body $form -UseBasicParsing -WebSession $session -TimeoutSec 10 | Out-Null
    $status = Invoke-RestMethod "$base/api/analysis/status" -WebSession $session -TimeoutSec 10
    if (-not $status.available) { throw 'AI is unavailable. Check the server configuration.' }
    $csrf = Invoke-RestMethod "$base/csrf" -WebSession $session -TimeoutSec 10
    return @{ Session = $session; Token = $csrf.token; Header = $csrf.headerName }
}
