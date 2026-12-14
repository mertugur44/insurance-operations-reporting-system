[CmdletBinding()]
param(
    [ValidateSet('Start', 'Stop', 'Restart')]
    [Parameter(Mandatory)] [string]$Action,
    [switch]$NoBrowser
)

$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$runtime = Join-Path $root '.local-run'
$url = 'http://127.0.0.1:8080/'
$configKeys = @('INSURANCE_AI_ENABLED', 'CLOUDFLARE_ACCOUNT_ID', 'CLOUDFLARE_API_TOKEN', 'CLOUDFLARE_AI_MODEL')
$sha256 = [Security.Cryptography.SHA256]::Create()
$workspaceId = [BitConverter]::ToString($sha256.ComputeHash([Text.Encoding]::UTF8.GetBytes($root.ToUpperInvariant()))).Replace('-', '')
$ownerArgument = "-Dinsurance.local.workspace=$workspaceId"
$ownerPattern = '(?:^|\s)' + [regex]::Escape($ownerArgument) + '(?:\s|$)'

function Get-LocalConfiguration {
    $settings = @{}
    foreach ($key in $configKeys) {
        $settings[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
    }
    $file = Join-Path $root 'analysis.env'
    if (Test-Path -LiteralPath $file) {
        $settings.Clear()
        $lineNumber = 0
        foreach ($line in [IO.File]::ReadAllLines($file)) {
            $lineNumber++
            if ($line -match '^\s*(?:#.*)?$') { continue }
            if ($line -cnotmatch '^([A-Z_]+)=(.*)$' -or $Matches[1] -cnotin $configKeys -or $settings.ContainsKey($Matches[1])) {
                throw "Invalid or duplicate setting in analysis.env at line $lineNumber. Use the keys in analysis.env.example."
            }
            $settings[$Matches[1]] = $Matches[2].Trim()
        }
    }
    if (-not $settings['INSURANCE_AI_ENABLED']) { $settings['INSURANCE_AI_ENABLED'] = 'false' }
    if ($settings['INSURANCE_AI_ENABLED'] -notin @('true', 'false')) {
        throw 'INSURANCE_AI_ENABLED must be true or false.'
    }
    if ($settings['INSURANCE_AI_ENABLED'] -eq 'true' -and (
        $settings['CLOUDFLARE_ACCOUNT_ID'] -notmatch '\A[0-9a-fA-F]{32}\z' -or
        [string]::IsNullOrWhiteSpace($settings['CLOUDFLARE_API_TOKEN']) -or
        $settings['CLOUDFLARE_API_TOKEN'] -match '\s')) {
        throw 'AI is enabled. Set a valid Cloudflare account ID and API token in analysis.env or disable AI.'
    }
    return $settings
}

function Find-Maven {
    foreach ($mavenHome in @($env:MAVEN_HOME, $env:M2_HOME)) {
        if ($mavenHome) {
            $candidate = Join-Path $mavenHome 'bin\mvn.cmd'
            if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
        }
    }
    $command = Get-Command mvn.cmd -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($command) { return $command.Source }

    $cache = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.m2\wrapper\dists'
    if (Test-Path -LiteralPath $cache) {
        $cached = Get-ChildItem -LiteralPath $cache -Filter mvn.cmd -File -Recurse -Force |
            Sort-Object LastWriteTimeUtc -Descending | Select-Object -First 1
        if ($cached) { return $cached.FullName }
    }
    throw 'Maven was not found. Add Maven to PATH or set MAVEN_HOME.'
}

function Find-Java {
    $ErrorActionPreference = 'Continue'
    $command = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else {
        (Get-Command java.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
    }
    if (-not $command -or -not (Test-Path -LiteralPath $command -PathType Leaf)) {
        throw 'Java was not found. Set JAVA_HOME to a Java 17 JDK or add it to PATH.'
    }
    $properties = (& $command -XshowSettings:properties -version 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0 -or $properties -notmatch '(?m)^\s*java\.specification\.version = 17\s*$' -or
        $properties -notmatch '(?m)^\s*java\.home = ([^\r\n]+)') {
        throw 'Set JAVA_HOME to a Java 17 JDK or put it first on PATH.'
    }
    $jdk = $Matches[1].Trim()
    if (-not (Test-Path -LiteralPath (Join-Path $jdk 'bin\javac.exe') -PathType Leaf)) {
        throw 'Java 17 is installed without javac. Use a Java 17 JDK.'
    }
    return $jdk
}

function Get-ProjectProcess {
    Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" |
        Where-Object { $_.CommandLine -match $ownerPattern }
}

function Stop-Application {
    $processes = @(Get-ProjectProcess)
    if (-not $processes.Count) {
        Write-Host 'MU Sigorta is already stopped. Oracle was left running.'
        return
    }
    foreach ($entry in $processes) {
        $process = Get-Process -Id $entry.ProcessId -ErrorAction SilentlyContinue
        if ($process) {
            $owner = Get-CimInstance Win32_Process -Filter "ProcessId = $($process.Id)"
            if ($owner.CreationDate -eq $entry.CreationDate -and $owner.CommandLine -match $ownerPattern) {
                Stop-Process -InputObject $process
                if (-not $process.WaitForExit(15000)) { throw 'MU Sigorta did not stop within 15 seconds.' }
            }
        }
    }
    Write-Host 'MU Sigorta stopped. Oracle was left running.'
}

function Test-AppPort {
    $client = [Net.Sockets.TcpClient]::new()
    try {
        $client.Connect('127.0.0.1', 8080)
        return $true
    } catch [Net.Sockets.SocketException] {
        return $false
    } finally {
        $client.Dispose()
    }
}

function Get-BuildFingerprint {
    $inputs = @('pom.xml', 'main-application/pom.xml', 'legacy-soap-service/pom.xml')
    $inputs += Get-ChildItem -LiteralPath 'main-application/src/main', 'legacy-soap-service/src/main' -Recurse -File |
        Select-Object -ExpandProperty FullName
    $manifest = ($inputs | Sort-Object | ForEach-Object { "$_ $((Get-FileHash -LiteralPath $_).Hash)" }) -join "`n"
    return [BitConverter]::ToString($sha256.ComputeHash([Text.Encoding]::UTF8.GetBytes($manifest)))
}

function Wait-ForApplication($process) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    while ($timer.Elapsed.TotalSeconds -lt 90 -and -not $process.HasExited) {
        try {
            $status = Invoke-RestMethod -Uri ($url + 'api/analysis/status') -TimeoutSec 2
            if ($status.available -is [bool] -and -not $process.HasExited) { return $status.available }
        } catch {
            # Connection failures are expected while the server is starting.
        }
        Start-Sleep -Seconds 1
    }
    throw "MU Sigorta did not become ready. See application.out.log and application.err.log in $runtime."
}

function Open-Application($process) {
    $aiAvailable = Wait-ForApplication $process
    Write-Host "MU Sigorta is ready at $url (PID $($process.Id), AI available: $aiAvailable)."
    if (-not $NoBrowser) { Start-Process $url }
}

function Start-Application([switch]$Rebuild) {
    $existing = Get-ProjectProcess | Select-Object -First 1
    if ($existing) {
        Write-Host 'MU Sigorta is already running.'
        Open-Application (Get-Process -Id $existing.ProcessId)
        return
    }
    if (Test-AppPort) { throw 'Port 8080 is already in use. Stop its owner before starting MU Sigorta.' }

    $settings = Get-LocalConfiguration
    # Only the application needs Cloudflare credentials. Keep them out of build and Docker processes.
    foreach ($key in $configKeys) { [Environment]::SetEnvironmentVariable($key, $null, 'Process') }
    $env:JAVA_HOME = Find-Java
    $maven = Find-Maven
    $docker = Get-Command docker.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $docker) { throw 'Docker was not found. Install and start Docker Desktop with Docker Compose.' }

    $env:ORACLE_PORT = '1524'
    Write-Host 'Checking demo Oracle on port 1524...'
    & $docker.Source compose -p mu-sigorta-demo up -d --wait --wait-timeout 300 --no-recreate oracle
    if ($LASTEXITCODE -ne 0) { throw 'Demo Oracle did not become healthy. Check Docker Desktop and the Compose output above.' }
    $mapping = & $docker.Source compose -p mu-sigorta-demo port oracle 1521
    if ($LASTEXITCODE -ne 0 -or $mapping -notcontains '127.0.0.1:1524') {
        throw 'The demo Oracle container must publish port 1521 on 127.0.0.1:1524.'
    }

    $jar = Join-Path $root 'main-application\target\main-application-0.1.0-SNAPSHOT.jar'
    $stamp = Join-Path $runtime 'build.sha256'
    $fingerprint = Get-BuildFingerprint
    $built = if (Test-Path -LiteralPath $stamp) { [IO.File]::ReadAllText($stamp) }
    if ($Rebuild -or -not (Test-Path -LiteralPath $jar) -or $built -ne $fingerprint) {
        Write-Host 'Building MU Sigorta...'
        if (Test-Path -LiteralPath $stamp) { Remove-Item -LiteralPath $stamp }
        & $maven -B -ntp -pl main-application -am clean package -DskipTests
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $jar)) {
            throw 'Maven did not build the application. See the build output above.'
        }
        [IO.File]::WriteAllText($stamp, $fingerprint)
    } else {
        Write-Host 'Using the existing MU Sigorta build.'
    }

    $env:INSURANCE_AI_ENABLED = $settings['INSURANCE_AI_ENABLED']
    if ($settings['INSURANCE_AI_ENABLED'] -eq 'true') {
        foreach ($key in $configKeys) { [Environment]::SetEnvironmentVariable($key, $settings[$key], 'Process') }
    }
    $process = Start-Process -FilePath (Join-Path $env:JAVA_HOME 'bin\java.exe') `
        -ArgumentList $ownerArgument, '-jar', ('"{0}"' -f $jar), '--serve', '--server.port=8080' `
        -WorkingDirectory $root -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput (Join-Path $runtime 'application.out.log') `
        -RedirectStandardError (Join-Path $runtime 'application.err.log')
    foreach ($key in $configKeys) { [Environment]::SetEnvironmentVariable($key, $null, 'Process') }

    try {
        $aiAvailable = Wait-ForApplication $process
    } catch {
        if (-not $process.HasExited) { Stop-Process -InputObject $process }
        throw
    }
    Write-Host "MU Sigorta is ready at $url (PID $($process.Id), AI available: $aiAvailable)."
    if (-not $NoBrowser) { Start-Process $url }
}

$lock = [Threading.Mutex]::new($false, "MU-Sigorta-$workspaceId")
$locked = $false
$originalJavaHome = $env:JAVA_HOME
$originalOraclePort = $env:ORACLE_PORT
$originalAiSettings = @{}
foreach ($key in $configKeys) { $originalAiSettings[$key] = [Environment]::GetEnvironmentVariable($key, 'Process') }
try {
    try { $locked = $lock.WaitOne(0) } catch [Threading.AbandonedMutexException] { $locked = $true }
    if (-not $locked) { throw 'Another MU Sigorta startup, stop, or restart is already in progress.' }
    Push-Location -LiteralPath $root
    try {
        if ($Action -ne 'Start') { Stop-Application }
        if ($Action -ne 'Stop') {
            [IO.Directory]::CreateDirectory($runtime) | Out-Null
            Start-Application -Rebuild:($Action -eq 'Restart')
        }
    } finally {
        Pop-Location
    }
} finally {
    $env:JAVA_HOME = $originalJavaHome
    $env:ORACLE_PORT = $originalOraclePort
    foreach ($key in $configKeys) { [Environment]::SetEnvironmentVariable($key, $originalAiSettings[$key], 'Process') }
    if ($locked) { $lock.ReleaseMutex() }
    $lock.Dispose()
    $sha256.Dispose()
}
