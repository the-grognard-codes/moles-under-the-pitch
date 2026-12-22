[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateRange(1, 2147483647)][int]$PR,
    [ValidateSet('Auto', 'Full', 'Teams', 'Worker', 'Storage', 'Replay', 'Training')]
    [string]$Profile = 'Auto',
    [string]$Distribution = 'Ubuntu-26.04',
    [switch]$PlanOnly
)

$ErrorActionPreference = 'Stop'
$runner = 'tools/engine-performance/cli.mjs'
$root = Split-Path -Parent $PSScriptRoot
$selection = $Profile.ToLowerInvariant()
if ($PlanOnly) {
    & node (Join-Path $root $runner) $PR $selection --plan
} else {
    # Pass only the PR number and a known profile. Keep credentials and build output out of the Windows tree.
    & wsl.exe --distribution $Distribution --cd $root --exec bash -l tools/engine-performance/launch.sh $PR $selection
}
exit $LASTEXITCODE
