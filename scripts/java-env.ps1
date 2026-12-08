$ErrorActionPreference = 'Stop'
$work = Join-Path (Split-Path $PSScriptRoot) '.local'
$env:JAVA_HOME = (Resolve-Path -LiteralPath (Join-Path $work 'tools\jdk-21.0.13.1+2')).Path
$env:TEMP = Join-Path $work 'tmp'
New-Item -ItemType Directory -Path $env:TEMP -Force | Out-Null
$env:TMP = $env:TEMP
# The Windows JDK's selector needs a usable local Unix-domain socket path.
$env:JAVA_TOOL_OPTIONS = '"-Djava.io.tmpdir=' + $env:TEMP + '"'
