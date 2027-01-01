#Requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^[0-9a-f]{9,40}$')][string]$Revision
)

# Export only the clean reactor inputs. No checkout changes, installs or shared project JARs.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../..").Path
$manifest = Get-Content -Raw "$root/tools/target-build-toolchain.json" | ConvertFrom-Json
. "$root/tools/check-java.ps1"
$java = Assert-SupportedJava $env:JAVA_HOME $manifest.java
foreach ($property in 'runtime.version','vendor') {
    $expected = if ($property -eq 'vendor') { $manifest.java.vendor } else { $manifest.java.runtimeVersion }
    if ($java -notmatch "(?m)^\s*java\.$([regex]::Escape($property)) = $([regex]::Escape($expected))\r?$") {
        throw "Engine comparison requires java.$property = $expected from tools/target-build-toolchain.json"
    }
}
$commit = git -C $root rev-parse --verify "$Revision^{commit}"
if ($LASTEXITCODE) { throw "Cannot resolve $Revision" }
$head = git -C $root rev-parse --verify HEAD
if ($LASTEXITCODE) { throw 'Cannot identify the comparison tools revision' }
$status = git -C $root status --porcelain
if ($LASTEXITCODE) { throw 'Cannot determine the comparison working tree state' }
$build = "$root/.tools/comparison/$($commit.Substring(0,9))"
New-Item -ItemType Directory -Path $build | Out-Null
$modules = @(git -C $root ls-tree --name-only $commit -- ffb-match-worker ffb-teams ffb-teams-bb2025)
if ($LASTEXITCODE) { throw 'Cannot identify reactor modules' }
git -C $root archive "--output=$build/source.tar" $commit -- pom.xml .mvn ffb-common @modules ffb-server ffb-tools/pom.xml ffb-statetest/pom.xml tools/validation/measurement-suites.txt
if ($LASTEXITCODE) { throw 'Could not export engine sources' }
tar -xf "$build/source.tar" -C $build
if ($LASTEXITCODE) { throw 'Could not extract engine sources' }

$tests = 'ffb-server/src/test/java/com/fumbbl/ffb/server/match'
$overlay = [ordered]@{}
foreach ($file in 'Format4ParityCapture.java','EngineComparison.java','TrainingEngineHost.java') {
    Copy-Item -LiteralPath "$root/$tests/$file" -Destination "$build/$tests/$file"
    $overlay[$file] = (Get-FileHash -Algorithm SHA256 "$build/$tests/$file").Hash
}
# The older fixture exposes the engine directly. Keep both fixtures and their dice hooks intact.
if ($commit -eq '48047183b1809cee44637cd1d71ec4ec2d2ac4f1') {
    $hostFile = "$build/$tests/TrainingEngineHost.java"
    $source = Get-Content -Raw $hostFile
    if (!$source.Contains('active.session.engine()')) { throw 'Check the pre-wrapper session adapter' }
    [IO.File]::WriteAllText($hostFile, $source.Replace('active.session.engine()', 'active.session'))
}

$serverPom = [xml](Get-Content -Raw "$root/ffb-server/pom.xml")
$version = $serverPom.project.properties.'byte-buddy.version'
$maven = "$root/.tools/$($manifest.maven.directory)/bin/mvn"
if ($IsWindows) { $maven += '.cmd' }
Push-Location $build
try {
    & $maven -B -ntp --settings .mvn/settings.xml --global-settings .mvn/settings.xml "-Dmaven.repo.local=$root/.tools/$($manifest.repositoryDirectory)" -pl ffb-server -am clean test-compile dependency:build-classpath '-DexcludeGroupIds=com.fumbbl.ffb' '-Dmdep.outputFile=target/comparison-dependencies.txt'
    if ($LASTEXITCODE) { throw 'Engine comparison build failed' }
    $dependencies = (Get-Content -Raw ffb-server/target/comparison-dependencies.txt).Trim()
    # A and B obtained these transitively. Never silently compare different instrumentations.
    $jars = $dependencies.Split([IO.Path]::PathSeparator) | ForEach-Object { [IO.Path]::GetFileName($_) }
    foreach ($artifact in 'byte-buddy','byte-buddy-agent') {
        if ($jars -notcontains "$artifact-$version.jar") { throw "Expected $artifact $version on the test classpath" }
    }
    $classpath = "$build/ffb-server/target/test-classes","$build/ffb-server/target/classes","$build/ffb-common/target/classes",$dependencies
    foreach ($module in $modules) { $classpath += "$build/$module/target/classes" }
    Set-Content classpath.txt ($classpath -join [IO.Path]::PathSeparator)
    Set-Content revision.txt $commit
    [ordered]@{ head = $head; dirty = [bool]$status; overlaySha256 = $overlay; byteBuddy = $version } |
        ConvertTo-Json | Set-Content provenance.json
} finally { Pop-Location }
