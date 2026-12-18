#Requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^[0-9a-f]{9,40}$')][string]$Revision
)

# Export only the clean reactor inputs. No checkout changes, installs or shared project JARs.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../..").Path
$commit = git -C $root rev-parse --verify "$Revision^{commit}"
if ($LASTEXITCODE) { throw "Cannot resolve $Revision" }
$build = "$root/.tools/comparison/$($commit.Substring(0,9))"
New-Item -ItemType Directory -Path $build | Out-Null
git -C $root archive "--output=$build/source.tar" $commit -- pom.xml .mvn ffb-common ffb-server ffb-tools/pom.xml ffb-statetest/pom.xml tools/validation/measurement-suites.txt
if ($LASTEXITCODE) { throw 'Could not export engine sources' }
tar -xf "$build/source.tar" -C $build
if ($LASTEXITCODE) { throw 'Could not extract engine sources' }

$tests = 'ffb-server/src/test/java/com/fumbbl/ffb/server/match'
foreach ($file in 'Format4ParityCapture.java','EngineComparison.java','TrainingEngineHost.java') {
    Copy-Item -LiteralPath "$root/$tests/$file" -Destination "$build/$tests/$file"
}
# The older fixture exposes the engine directly. Keep both fixtures and their dice hooks intact.
if ($commit -eq '48047183b1809cee44637cd1d71ec4ec2d2ac4f1') {
    $hostFile = "$build/$tests/TrainingEngineHost.java"
    $source = Get-Content -Raw $hostFile
    if (!$source.Contains('active.session.engine()')) { throw 'Check the pre-wrapper session adapter' }
    [IO.File]::WriteAllText($hostFile, $source.Replace('active.session.engine()', 'active.session'))
}

$manifest = Get-Content -Raw "$root/tools/target-build-toolchain.json" | ConvertFrom-Json
. "$root/tools/check-java.ps1"
Assert-SupportedJava $env:JAVA_HOME $manifest.java | Out-Null
$maven = "$root/.tools/$($manifest.maven.directory)/bin/mvn"
if ($IsWindows) { $maven += '.cmd' }
Push-Location $build
try {
    & $maven -B -ntp --settings .mvn/settings.xml --global-settings .mvn/settings.xml "-Dmaven.repo.local=$root/.tools/$($manifest.repositoryDirectory)" -pl ffb-server -am clean test-compile dependency:build-classpath '-Dmdep.excludeGroupIds=com.fumbbl.ffb' '-Dmdep.outputFile=target/comparison-dependencies.txt'
    if ($LASTEXITCODE) { throw 'Engine comparison build failed' }
    $dependencies = (Get-Content -Raw ffb-server/target/comparison-dependencies.txt).Trim()
    $classpath = "$build/ffb-server/target/test-classes","$build/ffb-server/target/classes","$build/ffb-common/target/classes",$dependencies
    Set-Content classpath.txt ($classpath -join [IO.Path]::PathSeparator)
    Set-Content revision.txt $commit
} finally { Pop-Location }
