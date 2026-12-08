param([switch]$TestDb)
$name = if ($TestDb) { 'yyy_t001_test' } else { 'yyy_dev' }
$credentials = Import-Clixml -LiteralPath (Join-Path (Split-Path $PSScriptRoot) '.local\mysql-credentials.clixml') -ErrorAction Stop
$env:YYY_DB_URL = "jdbc:mysql://127.0.0.1:3307/$($name)?sslMode=DISABLED&allowPublicKeyRetrieval=true"
$env:YYY_DB_USER = $name
$env:YYY_DB_PASSWORD = $credentials[$name].GetNetworkCredential().Password
if ($TestDb) {
    $env:YYY_TEST_DB_URL = $env:YYY_DB_URL
    $env:YYY_TEST_DB_USER = $env:YYY_DB_USER
    $env:YYY_TEST_DB_PASSWORD = $env:YYY_DB_PASSWORD
}
