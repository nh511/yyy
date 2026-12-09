param([switch]$Test,[switch]$Stop)
$ErrorActionPreference = 'Stop'
& "$PSScriptRoot\java-env.ps1"
& "$PSScriptRoot\db-env.ps1" -TestDb:$Test
& "$PSScriptRoot\storage-env.ps1" -TestBucket:$Test
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$root = Split-Path $PSScriptRoot
$pidPath = Join-Path $root '.local\t002-backend.pid'
$modePath = Join-Path $root '.local\t002-backend.mode'
if ($Stop) {
    $id = [int](Get-Content -LiteralPath $pidPath -Raw)
    $listener = Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort 8080 -State Listen
    $running = Get-Process -Id $id
    $mode = if ($Test) { 'test' } else { 'dev' }
    if ($listener.OwningProcess -ne $id -or $running.Path -ne $java -or (Get-Content -LiteralPath $modePath) -ne $mode) {
        throw 'The requested project backend is not the listener.'
    }
    Stop-Process -Id $id
    if (!$running.WaitForExit(10000)) { throw 'Backend stop timed out.' }
    return
}
if (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue) { throw 'Port 8080 is already occupied.' }
$process = Start-Process -FilePath $java -ArgumentList '-jar','backend/target/accounts-0.1.0.jar' -WorkingDirectory $root -WindowStyle Hidden -RedirectStandardOutput (Join-Path $root '.local\t002-backend.stdout.log') -RedirectStandardError (Join-Path $root '.local\t002-backend.stderr.log') -PassThru
Set-Content -LiteralPath $pidPath -Value $process.Id -Encoding ascii
Set-Content -LiteralPath $modePath -Value $(if ($Test) { 'test' } else { 'dev' }) -Encoding ascii
for ($i = 0; $i -lt 40; $i++) {
    if ($process.HasExited) { throw "Backend exited $($process.ExitCode)." }
    try { if ((Invoke-WebRequest 'http://127.0.0.1:8080/api/health' -TimeoutSec 1).StatusCode -eq 200) { 'Backend ready on 127.0.0.1:8080'; return } } catch {}
    Start-Sleep -Milliseconds 500
}
throw 'Backend readiness timed out.'
