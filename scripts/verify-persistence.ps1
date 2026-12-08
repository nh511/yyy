$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$localPath = Join-Path $root '.local'
$jar = Join-Path $root 'backend\target\accounts-0.1.0.jar'
if (-not (Test-Path -LiteralPath $jar)) { throw 'Build the backend first.' }
if (Get-NetTCPConnection -LocalPort 8081 -State Listen -ErrorAction SilentlyContinue) { throw 'Test port 8081 is occupied.' }
& "$PSScriptRoot\java-env.ps1"
& "$PSScriptRoot\db-env.ps1" -TestDb
$base = 'http://127.0.0.1:8081'
$stdout = Join-Path $localPath 'persistence.stdout.log'
$stderr = Join-Path $localPath 'persistence.stderr.log'
$id = 'restart_' + [Guid]::NewGuid().ToString('N').Substring(0,20)
$secret = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
$body = @{ username=$id; password=$secret } | ConvertTo-Json -Compress

function Start-TestApi {
    Start-Process -WindowStyle Hidden -FilePath (Join-Path $env:JAVA_HOME 'bin\java.exe') `
        -ArgumentList '-jar backend/target/accounts-0.1.0.jar --server.port=8081' -WorkingDirectory $root `
        -RedirectStandardOutput $stdout -RedirectStandardError $stderr -PassThru
}
function Wait-TestApi($process) {
    for ($i = 0; $i -lt 40; $i++) {
        if ($process.HasExited) { throw "Test API exited: $($process.ExitCode)" }
        try { if ((Invoke-RestMethod -Uri "$base/api/health" -TimeoutSec 1).status -eq 'UP') { return } } catch {}
        Start-Sleep -Milliseconds 500
    }
    throw 'Test API did not become ready.'
}
function Stop-TestApi($process) {
    if ($process -and -not $process.HasExited) { Stop-Process -InputObject $process; $process.WaitForExit() }
}
function Invoke-AccountWrite($action) {
    $null = Invoke-WebRequest -Uri "$base/api/auth/csrf" -SessionVariable cookies -TimeoutSec 5
    $csrf = $cookies.Cookies.GetCookies([uri]$base)['XSRF-TOKEN'].Value
    Invoke-RestMethod -Uri "$base/api/auth/$action" -Method Post -WebSession $cookies `
        -Headers @{ 'X-XSRF-TOKEN'=$csrf } -TimeoutSec 5 -ContentType 'application/json' -Body $body
}
function Assert-NoCredentialText {
    $paths = @($stdout, $stderr, (Join-Path $localPath 'mysql-server.log'))
    $paths += @(Get-ChildItem -LiteralPath (Join-Path $root 'frontend\dist') -File -Recurse | ForEach-Object FullName)
    if ($paths | Select-String -SimpleMatch -Pattern @($secret, $env:YYY_DB_PASSWORD) -Quiet) { throw 'Unexpected credential text in logs or bundle.' }
}

$first = $null
$second = $null
try {
    & "$PSScriptRoot\mysql-local.ps1" Start
    $first = Start-TestApi
    Wait-TestApi $first
    $created = (Invoke-AccountWrite register).user.id
    if (-not $created -or (Invoke-AccountWrite login).user.id -ne $created) { throw 'Pre-restart login did not match registered account.' }
    Assert-NoCredentialText
    Stop-TestApi $first
    $before = Get-Content -LiteralPath (Join-Path $localPath 'mysql.pid') -Raw
    & "$PSScriptRoot\mysql-local.ps1" Stop
    & "$PSScriptRoot\mysql-local.ps1" Start
    $after = Get-Content -LiteralPath (Join-Path $localPath 'mysql.pid') -Raw
    if ($before -eq $after) { throw 'MySQL PID did not change.' }
    $second = Start-TestApi
    Wait-TestApi $second
    if ((Invoke-AccountWrite login).user.id -ne $created) { throw 'Post-restart identity did not match.' }
    if (-not (Select-String -LiteralPath $stdout -SimpleMatch 'No migration necessary.' -Quiet)) { throw 'Expected Flyway to validate without reapplying migrations.' }
    Assert-NoCredentialText
    Write-Output 'PASS: MySQL and application restarted; same account logged in; Flyway was up to date; tested credentials absent from logs and bundle.'
} finally {
    Stop-TestApi $first
    Stop-TestApi $second
}
