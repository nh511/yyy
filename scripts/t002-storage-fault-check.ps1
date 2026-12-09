$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
if ((Get-Content -LiteralPath (Join-Path $root '.local/t002-backend.mode')) -ne 'test') { throw 'Run only against the project test backend.' }
& "$PSScriptRoot\db-env.ps1" -TestDb
$mysql = Join-Path $root '.local/tools/mysql-8.4.9-winx64/bin/mysql.exe'
function Query-TestDb([string]$sql) {
    $old = $env:MYSQL_PWD
    try {
        $env:MYSQL_PWD = $env:YYY_DB_PASSWORD
        $result = & $mysql --no-defaults --protocol=TCP --host=127.0.0.1 --port=3307 --user=$env:YYY_DB_USER --batch --skip-column-names yyy_t001_test -e $sql
        if ($LASTEXITCODE -ne 0) { throw 'Test database query failed.' }
        return $result
    } finally { $env:MYSQL_PWD = $old }
}
function Assert-Private([string]$bucket, [string]$key) {
    foreach ($path in "$bucket`?list-type=2", "$bucket/$key") {
        $response = Invoke-WebRequest -Uri "http://127.0.0.1:9000/$path" -TimeoutSec 5 -SkipHttpErrorCheck
        if ($response.StatusCode -ne 403) { throw 'Anonymous bucket access was not rejected with 403.' }
    }
}
function Test-BrowserPhase([string]$phase) {
    $env:YYY_T002_FAULT_PHASE = $phase
    Push-Location (Join-Path $root 'frontend')
    try {
        npm.cmd run test:e2e -- --grep '@storage-fault' --reporter=line
        if ($LASTEXITCODE -ne 0) { throw "Browser fault phase $phase failed (exit $LASTEXITCODE)." }
    } finally { Pop-Location }
}
$jar = [System.Net.Http.HttpClientHandler]::new()
$jar.UseCookies = $true
$client = [System.Net.Http.HttpClient]::new($jar)
$client.BaseAddress = [uri]'http://127.0.0.1:8080'
$client.Timeout = [TimeSpan]::FromSeconds(10)
$name = 'fault_' + ([guid]::NewGuid().ToString('N').Substring(0, 16))
$password = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
Add-Type -AssemblyName System.Drawing
$bitmap = [Drawing.Bitmap]::new(1,1)
$memory = [IO.MemoryStream]::new()
try {
    $bitmap.SetPixel(0,0,[Drawing.Color]::Teal)
    $bitmap.Save($memory,[Drawing.Imaging.ImageFormat]::Png)
    $png = $memory.ToArray()
} finally { $bitmap.Dispose(); $memory.Dispose() }
function JsonPost([string]$path, [hashtable]$body) {
    $csrf = $jar.CookieContainer.GetCookies($client.BaseAddress)['XSRF-TOKEN'].Value
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Post, $path)
    $request.Headers.Add('X-XSRF-TOKEN', [uri]::UnescapeDataString($csrf))
    $request.Content = [System.Net.Http.StringContent]::new(($body | ConvertTo-Json -Compress), [Text.Encoding]::UTF8, 'application/json')
    return $client.Send($request)
}
try {
    $null = $client.GetAsync('/api/auth/csrf').Result
    $registered = JsonPost '/api/auth/register' @{ username=$name; password=$password }
    if ([int]$registered.StatusCode -ne 201) { throw "register status $([int]$registered.StatusCode)" }
    $login = JsonPost '/api/auth/login' @{ username=$name; password=$password }
    if ([int]$login.StatusCode -ne 200) { throw "login status $([int]$login.StatusCode)" }
    $null = $client.GetAsync('/api/auth/csrf').Result
    $csrf = $jar.CookieContainer.GetCookies($client.BaseAddress)['XSRF-TOKEN'].Value
    $form = [System.Net.Http.MultipartFormDataContent]::new()
    $part = [System.Net.Http.ByteArrayContent]::new($png)
    $part.Headers.ContentType = [Net.Http.Headers.MediaTypeHeaderValue]::new('image/png')
    $form.Add($part, 'file', 'fault.png')
    $uploadRequest = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Post, '/api/uploads')
    $uploadRequest.Headers.Add('X-XSRF-TOKEN', [uri]::UnescapeDataString($csrf))
    $uploadRequest.Content = $form
    $upload = $client.Send($uploadRequest)
    if ([int]$upload.StatusCode -ne 201) { throw "upload status $([int]$upload.StatusCode): $($upload.Content.ReadAsStringAsync().Result)" }
    $id = ($upload.Content.ReadAsStringAsync().Result | ConvertFrom-Json).upload.id
    $id = ([guid]$id).ToString()
    $env:YYY_T002_FAULT_ID = $id
    $env:YYY_T002_FAULT_SESSION = $jar.CookieContainer.GetCookies($client.BaseAddress)['YYY_SESSION'].Value
    $owner = [long](($login.Content.ReadAsStringAsync().Result | ConvertFrom-Json).user.id)
    if ((Query-TestDb "SELECT COUNT(*) FROM uploads WHERE id='$id' AND owner_user_id=$owner AND storage_state='READY'") -ne '1') { throw 'Missing owned metadata.' }
    if (([int]$client.GetAsync("/api/uploads/$id/content").Result.StatusCode) -ne 200) { throw 'initial preview failed' }
    Assert-Private 'yyy-uploads-test' "original/$id"
    $old = $env:MYSQL_PWD
    try {
        & "$PSScriptRoot\db-env.ps1"
        $env:MYSQL_PWD = $env:YYY_DB_PASSWORD
        $devKey = & $mysql --no-defaults --protocol=TCP --host=127.0.0.1 --port=3307 --user=$env:YYY_DB_USER --batch --skip-column-names yyy_dev -e "SELECT object_key FROM uploads WHERE storage_state='READY' LIMIT 1"
        if ($LASTEXITCODE -ne 0) { throw 'Development metadata read failed.' }
    } finally { $env:MYSQL_PWD = $old; & "$PSScriptRoot\db-env.ps1" -TestDb }
    # An absent random key still needs to be forbidden; do not create developer data for the test.
    if (!$devKey) { $devKey = 'original/' + [guid]::NewGuid().ToString() }
    if ($devKey -notmatch '^original/[0-9a-f-]{36}$') { throw 'Unexpected development object key.' }
    Assert-Private 'yyy-uploads' $devKey
    & "$PSScriptRoot\minio-local.ps1" Stop
    $previewDown = $client.GetAsync("/api/uploads/$id/content").Result
    if ([int]$previewDown.StatusCode -ne 503) { throw "preview outage status $([int]$previewDown.StatusCode)" }
    $csrf = $jar.CookieContainer.GetCookies($client.BaseAddress)['XSRF-TOKEN'].Value
    $form2 = [System.Net.Http.MultipartFormDataContent]::new(); $part2 = [System.Net.Http.ByteArrayContent]::new($png)
    $part2.Headers.ContentType = [Net.Http.Headers.MediaTypeHeaderValue]::new('image/png'); $form2.Add($part2, 'file', 'rejected.png')
    $uploadDownRequest = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Post, '/api/uploads')
    $uploadDownRequest.Headers.Add('X-XSRF-TOKEN', [uri]::UnescapeDataString($csrf)); $uploadDownRequest.Content = $form2
    $uploadDown = $client.Send($uploadDownRequest)
    if ([int]$uploadDown.StatusCode -ne 503) { throw "upload outage status $([int]$uploadDown.StatusCode)" }
    if ((Query-TestDb "SELECT COUNT(*) FROM uploads WHERE owner_user_id=$owner AND storage_state='CLEANUP_REQUIRED'") -ne '1') { throw 'Missing recoverable failed record.' }
    Test-BrowserPhase 'down'
    if ((Query-TestDb "SELECT COUNT(*) FROM uploads WHERE owner_user_id=$owner AND storage_state='CLEANUP_REQUIRED'") -ne '3') { throw 'Missing browser failure metadata.' }
    & "$PSScriptRoot\minio-local.ps1" Start
    $previewRecovered = $false
    for ($attempt = 0; $attempt -lt 20; $attempt++) {
        if ([int]$client.GetAsync("/api/uploads/$id/content").Result.StatusCode -eq 200) { $previewRecovered = $true; break }
        Start-Sleep -Milliseconds 500
    }
    if (!$previewRecovered) { throw 'preview did not recover' }
    & "$PSScriptRoot\t002-start-backend.ps1" -Stop -Test
    & "$PSScriptRoot\t002-start-backend.ps1" -Test
    if ([int]$client.GetAsync("/api/uploads/$id/content").Result.StatusCode -ne 200) { throw 'preview did not persist across backend restart' }
    $remaining = $null
    for ($attempt = 0; $attempt -lt 20; $attempt++) {
        $remaining = Query-TestDb "SELECT COUNT(*) FROM uploads WHERE owner_user_id=$owner"
        if ($remaining -eq '1') { break }
        Start-Sleep -Milliseconds 500
    }
    if ($remaining -ne '1') { throw 'Failed metadata was not cleaned.' }
    $recovered = $client.GetAsync("/api/uploads/$id/content").Result.Content.ReadAsByteArrayAsync().Result
    if ([Convert]::ToHexString($recovered) -ne [Convert]::ToHexString($png)) { throw 'Original bytes changed.' }
    Test-BrowserPhase 'up'
    'PASS: private buckets reject anonymous list/read; Chrome and Edge saw preview/upload errors and recovered the original after MinIO/backend restart.'
} finally {
    Remove-Item Env:YYY_T002_FAULT_PHASE,Env:YYY_T002_FAULT_ID,Env:YYY_T002_FAULT_SESSION -ErrorAction SilentlyContinue
    $client.Dispose()
    $jar.Dispose()
    & "$PSScriptRoot\minio-local.ps1" Start
}
