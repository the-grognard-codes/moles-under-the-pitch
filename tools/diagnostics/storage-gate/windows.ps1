#Requires -Version 7.2
# Run from the checkout root. Each invocation owns one disposable loopback instance.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$MariaBin,
    [Parameter(Mandatory)][string]$Revision,
    [ValidateSet('stock', 'observe', 'watch-close', 'receipt-close', 'notice')][string]$Mode = 'stock',
    [string]$ProbeRoot,
    [string[]]$MavenOptions = @(),
    [string]$JvmOptions = ''
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$bin = (Resolve-Path $MariaBin).Path
if (($Mode -ne 'stock') -ne [bool]$ProbeRoot) { throw 'Supply -ProbeRoot only for instrumented attempts.' }
$build = if ($ProbeRoot) { (Resolve-Path $ProbeRoot).Path } else { $PWD.Path }
if ($ProbeRoot -and !(Test-Path "$build/ffb-server/src/main/java/com/fumbbl/ffb/server/StorageTrace.java")) {
    throw 'Missing instrumented sources'
}
$id = "storage-gate-$Mode-" + [guid]::NewGuid().ToString('N').Substring(0, 10)
$out = (New-Item -ItemType Directory -Path ".tools/$id").FullName
node "$PSScriptRoot/probe/checkout.mjs" $out $Mode $Revision $ProbeRoot
if ($LASTEXITCODE) { throw 'Capture source verification failed' }
Write-Host "Storage gate evidence $id"
$socket = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
$socket.Start()
$port = $socket.LocalEndpoint.Port
$socket.Stop()
$data = "$out/data"
$password = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
$client = @('--no-defaults', '--protocol=tcp', '--connect-timeout=2', '--host=127.0.0.1', "--port=$port", '--user=root')
$previous = @{}
foreach ($name in 'MYSQL_PWD','STORAGE_GATE_OUTPUT','ENVELOPE_TEST_PASSWORD','ENVELOPE_TEST_URL') {
    $previous[$name] = [Environment]::GetEnvironmentVariable($name)
}
$server = $null
try {
    & "$bin/mariadb-install-db.exe" "--datadir=$data" "--password=$password" "--port=$port" *> "$out/install.log"
    if ($LASTEXITCODE) { throw 'MariaDB initialization failed' }
    $server = Start-Process "$bin/mariadbd.exe" -WindowStyle Hidden -PassThru -RedirectStandardError "$out/db.log" -ArgumentList @(
        '--no-defaults', "--datadir=""$data""", '--bind-address=127.0.0.1', "--port=$port", '--max-allowed-packet=256M', '--console')
    $env:MYSQL_PWD = $password
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        if ($server.HasExited) { throw 'MariaDB exited during startup' }
        & "$bin/mariadb.exe" @client -e 'CREATE DATABASE ffb_envelope_test' *> "$out/create.log"
        if (!$LASTEXITCODE) { break }
        Start-Sleep -Milliseconds 250
    }
    if ($LASTEXITCODE) { throw 'Cannot create isolated schema' }
    $env:MYSQL_PWD = $null
    $env:ENVELOPE_TEST_PASSWORD = $password
    $env:ENVELOPE_TEST_URL = "jdbc:mariadb://127.0.0.1:$port/ffb_envelope_test"
    $env:STORAGE_GATE_OUTPUT = "$out/workload.json"
    $flags = "-Xmx768m -XX:+UseG1GC -Dffb.browser.timing=true -Xlog:gc,safepoint:file=""$out/gc.log"":uptimenanos"
    if ($ProbeRoot) { $flags += " -Dstorage.trace=$Mode" }
    & mvn -B @MavenOptions -f "$build/pom.xml" -pl ffb-server -am test '-Dtest=OperatingEnvelopeTest#storageAcceptance' '-Dsurefire.failIfNoSpecifiedTests=false' "-DargLine=$flags $JvmOptions" > "$out/run.log" 2>&1
    $LASTEXITCODE | Set-Content "$out/java.exit"
} finally {
    try {
        if ($server -and !$server.HasExited) {
            $env:MYSQL_PWD = $password
            & "$bin/mariadb-admin.exe" @client shutdown *> "$out/shutdown.log"
            if (!$server.WaitForExit(15000)) { $server.Kill(); $server.WaitForExit() }
        }
    } finally {
        foreach ($name in $previous.Keys) { [Environment]::SetEnvironmentVariable($name, $previous[$name]) }
    }
}
if (Test-Path "$out/playback.json") {
    node browser-client/test/storage-gate-playback.mjs $out > "$out/browser.log" 2>&1
    $LASTEXITCODE | Set-Content "$out/browser.exit"
}
node "$PSScriptRoot/report.mjs" $out
exit $LASTEXITCODE
