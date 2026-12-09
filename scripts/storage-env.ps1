param([switch]$TestBucket)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$secrets = Import-Clixml -LiteralPath (Join-Path $root '.local\minio-credentials.clixml')
$app = if ($TestBucket) { $secrets.test.GetNetworkCredential() } else { $secrets.app.GetNetworkCredential() }
$env:YYY_STORAGE_ENDPOINT = 'http://127.0.0.1:9000'
$env:YYY_STORAGE_ACCESS_KEY = $app.UserName
$env:YYY_STORAGE_SECRET_KEY = $app.Password
$env:YYY_STORAGE_BUCKET = if ($TestBucket) { 'yyy-uploads-test' } else { 'yyy-uploads' }
$env:YYY_UPLOAD_TMP_DIR = Join-Path $root '.local\upload-tmp'
New-Item -ItemType Directory -Path $env:YYY_UPLOAD_TMP_DIR -Force | Out-Null
