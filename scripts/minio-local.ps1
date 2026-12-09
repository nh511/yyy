param([ValidateSet('Start','Stop','Status','Provision')][string]$Action = 'Start')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$local = Join-Path $root '.local'
$server = Join-Path $local 'tools\minio\minio.exe'
$data = Join-Path $local 'minio-instance'
$pidFile = Join-Path $local 'minio.pid'
$secrets = Join-Path $local 'minio-credentials.clixml'
$mc = Join-Path $local 'tools\minio\mc.exe'
$mcConfig = Join-Path $local 'mc-config'

function Invoke-Mc([string[]]$Arguments) {
    & $mc --config-dir $mcConfig @Arguments | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "MinIO administration failed (exit $LASTEXITCODE)." }
}

function Invoke-McAllowExisting([string[]]$Arguments, [string[]]$CheckArguments) {
    & $mc --config-dir $mcConfig @Arguments 2>$null | Out-Null
    if ($LASTEXITCODE -ne 0) {
        & $mc --config-dir $mcConfig @CheckArguments 2>$null | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "MinIO administration failed (exit $LASTEXITCODE)." }
    }
}

function New-LocalCredential([string]$Name) {
    $secret = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    [pscredential]::new($Name, (ConvertTo-SecureString $secret -AsPlainText -Force))
}

function Get-Running {
    if (!(Test-Path -LiteralPath $pidFile)) { return }
    $p = Get-Process -Id ([int](Get-Content -LiteralPath $pidFile -Raw)) -ErrorAction SilentlyContinue
    if ($p -and $p.Path -eq $server) { return $p }
}
if ($Action -eq 'Status') { if (Get-Running) { 'MinIO running on 127.0.0.1:9000' } else { 'MinIO stopped' }; return }
if ($Action -eq 'Stop') {
    $p = Get-Running
    if ($p) {
        Stop-Process -Id $p.Id -Force
        if (!$p.WaitForExit(10000)) { throw 'MinIO stop timed out.' }
        Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue
    }
    return
}
if ($Action -eq 'Provision') {
    if (!(Test-Path -LiteralPath $mc)) { throw 'mc binary missing.' }
    if (!(Get-Running)) { throw 'Start the project MinIO before provisioning.' }
    $c = Import-Clixml -LiteralPath $secrets
    $admin = $c.root.GetNetworkCredential()
    $policyFile = Join-Path $local ('minio-policy-' + [guid]::NewGuid().ToString('N') + '.json')
    New-Item -ItemType Directory -Force -Path $mcConfig | Out-Null
    try {
        & $mc --config-dir $mcConfig alias set yyyminio http://127.0.0.1:9000 $admin.UserName $admin.Password --api S3v4 | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'MinIO admin alias setup failed.' }
        if (!$c.test) {
            $c | Add-Member -NotePropertyName test -NotePropertyValue (New-LocalCredential 'yyyuploadtest')
            $c | Export-Clixml -LiteralPath $secrets
        }
        foreach ($target in @(@{ bucket='yyy-uploads'; policy='yyy-upload'; user=$c.app },
                              @{ bucket='yyy-uploads-test'; policy='yyy-upload-test'; user=$c.test })) {
            $bucket = $target.bucket
            $app = $target.user.GetNetworkCredential()
            Invoke-Mc @('mb','--ignore-existing',"yyyminio/$bucket")
            Invoke-Mc @('anonymous','set','none',"yyyminio/$bucket")
            Set-Content -LiteralPath $policyFile -Encoding ascii -Value (@{
                Version = '2012-10-17'; Statement = @(
                    @{ Action=@('s3:GetBucketLocation','s3:ListBucket'); Effect='Allow'; Resource=@("arn:aws:s3:::$bucket") },
                    @{ Action=@('s3:GetObject','s3:PutObject','s3:DeleteObject','s3:AbortMultipartUpload'); Effect='Allow'; Resource=@("arn:aws:s3:::$bucket/*") }
                )
            } | ConvertTo-Json -Depth 5)
            Invoke-McAllowExisting @('admin','policy','create','yyyminio',$target.policy,$policyFile) @('admin','policy','info','yyyminio',$target.policy)
            Invoke-McAllowExisting @('admin','user','add','yyyminio',$app.UserName,$app.Password) @('admin','user','info','yyyminio',$app.UserName)
            Invoke-Mc @('admin','policy','attach','yyyminio',$target.policy,'--user',$app.UserName)
        }
        'MinIO development and test buckets are private; separate application policies are ready.'
    } finally {
        & $mc --config-dir $mcConfig alias rm yyyminio | Out-Null
        Remove-Item -LiteralPath $policyFile -ErrorAction SilentlyContinue
    }
    return
}
if (!(Test-Path -LiteralPath $server)) { throw 'MinIO binary missing. Obtain the approved Windows release and verify its SHA-256 first.' }
if (Get-Running) { return }
if (Get-NetTCPConnection -LocalPort 9000,9001 -State Listen -ErrorAction SilentlyContinue) { throw 'Port 9000 or 9001 is already occupied.' }
if (!(Test-Path -LiteralPath $secrets)) {
    if (Test-Path -LiteralPath $data) { throw 'Existing MinIO data has no matching credentials; no automatic writes.' }
    [pscustomobject]@{ root=(New-LocalCredential 'yyyminioroot'); app=(New-LocalCredential 'yyyuploadapp'); test=(New-LocalCredential 'yyyuploadtest') } |
        Export-Clixml -LiteralPath $secrets
}
New-Item -ItemType Directory -Force -Path $data | Out-Null
$c = Import-Clixml -LiteralPath $secrets
$env:MINIO_ROOT_USER = $c.root.GetNetworkCredential().UserName
$env:MINIO_ROOT_PASSWORD = $c.root.GetNetworkCredential().Password
try {
    $p = Start-Process -FilePath $server -ArgumentList ('server --address 127.0.0.1:9000 --console-address 127.0.0.1:9001 "{0}"' -f $data) -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $local 'minio.stdout.log') -RedirectStandardError (Join-Path $local 'minio.stderr.log')
    Set-Content -LiteralPath $pidFile -Value $p.Id -Encoding ascii
    for ($i=0; $i -lt 30; $i++) {
        if ($p.HasExited) { throw "MinIO start exit $($p.ExitCode)" }
        try { $r = Invoke-WebRequest -Uri 'http://127.0.0.1:9000/minio/health/live' -TimeoutSec 1; if ($r.StatusCode -eq 200) { 'MinIO ready on 127.0.0.1:9000'; return } } catch {}
        Start-Sleep -Milliseconds 500
    }
    throw 'MinIO readiness timed out.'
} finally { Remove-Item Env:MINIO_ROOT_USER,Env:MINIO_ROOT_PASSWORD -ErrorAction SilentlyContinue }
