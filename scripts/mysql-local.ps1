param([ValidateSet('Start','Stop')][string]$Action = 'Start')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$localPath = Join-Path $root '.local'
$bin = Join-Path $localPath 'tools\mysql-8.4.9-winx64\bin'
$data = Join-Path $localPath 'mysql-instance'
$pidFile = Join-Path $localPath 'mysql.pid'
$server = Join-Path $bin 'mysqld.exe'
$secrets = Join-Path $localPath 'mysql-credentials.clixml'

function Get-LocalServer {
    if (-not (Test-Path -LiteralPath $pidFile)) { return }
    $process = Get-Process -Id ([int](Get-Content -LiteralPath $pidFile -Raw)) -ErrorAction SilentlyContinue
    if ($process -and $process.Path -eq $server) { return $process }
}
function Invoke-Admin([string]$Operation) {
    $old = $env:MYSQL_PWD
    try {
        $env:MYSQL_PWD = (Import-Clixml -LiteralPath $secrets).root.GetNetworkCredential().Password
        & (Join-Path $bin 'mysqladmin.exe') --no-defaults --protocol=TCP -h 127.0.0.1 -P 3307 -u root $Operation
    } finally { $env:MYSQL_PWD = $old }
}

if ($Action -eq 'Stop') {
    $running = Get-LocalServer
    if ($running) {
        Invoke-Admin shutdown
        if ($LASTEXITCODE) { throw 'MySQL shutdown failed.' }
        if (-not $running.WaitForExit(30000)) { throw 'MySQL did not exit after shutdown.' }
    }
    return
}
if (Get-LocalServer) { return }
if (-not (Test-Path -LiteralPath $server)) { throw 'Expected MySQL 8.4.9 under .local/tools.' }
if (Get-NetTCPConnection -LocalPort 3307 -State Listen -ErrorAction SilentlyContinue) { throw 'Port 3307 is already occupied.' }

$init = Join-Path $localPath 'mysql-provision.sql'
$argsLine = '--no-defaults --bind-address=127.0.0.1 --port=3307 --mysqlx=OFF --datadir="{0}" --pid-file="{1}" --log-error="{2}"' -f $data,$pidFile,(Join-Path $localPath 'mysql-server.log')
if (-not (Test-Path -LiteralPath $secrets)) {
    if (Test-Path -LiteralPath $data) { throw 'Existing data without matching credentials; no automatic writes.' }
    $credentials = @{}
    foreach ($name in 'root','yyy_dev','yyy_t001_test') {
        $value = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
        $credentials[$name] = [pscredential]::new($name, (ConvertTo-SecureString $value -AsPlainText -Force))
    }
    $credentials | Export-Clixml -LiteralPath $secrets
    $initializer = Start-Process -FilePath $server -ArgumentList ('--no-defaults --initialize-insecure --datadir="{0}" --log-error="{1}"' -f $data,(Join-Path $localPath 'mysql-init.log')) -WindowStyle Hidden -PassThru -Wait
    if ($initializer.ExitCode) { throw "MySQL init exit $($initializer.ExitCode)" }
    $rootPassword = $credentials.root.GetNetworkCredential().Password
    $sql = @("ALTER USER 'root'@'localhost' IDENTIFIED BY '$rootPassword';")
    foreach ($name in 'yyy_dev','yyy_t001_test') {
        $password = $credentials[$name].GetNetworkCredential().Password
        $sql += "CREATE DATABASE $name CHARACTER SET utf8mb4;"
        $sql += "CREATE USER '$name'@'127.0.0.1' IDENTIFIED BY '$password';"
        $sql += ('GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON `{0}`.* TO ''{0}''@''127.0.0.1'';' -f $name)
    }
    # Initialization SQL is temporary, outside all source and evidence paths.
    Set-Content -LiteralPath $init -Value $sql -Encoding ascii
}
if (Test-Path -LiteralPath $init) { $argsLine += ' --init-file="{0}"' -f $init }
try {
    $process = Start-Process -FilePath $server -ArgumentList $argsLine -WindowStyle Hidden -PassThru
    for ($i=0; $i -lt 40; $i++) {
        if ($process.HasExited) { throw "MySQL start exit $($process.ExitCode)" }
        if (Get-LocalServer) {
            Invoke-Admin status 2>$null | Out-Null
            if ($LASTEXITCODE -eq 0) { Write-Output 'MySQL ready on 127.0.0.1:3307'; return }
        }
        Start-Sleep -Milliseconds 500
    }
    throw 'MySQL readiness timed out.'
} finally {
    if (Test-Path -LiteralPath $init) { Remove-Item -LiteralPath $init }
}
