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
    $revision = & git -C $root rev-parse HEAD
    if ($LASTEXITCODE -ne 0 -or $revision -notmatch '^[0-9a-f]{40}$') {
        throw 'Cannot identify the runner revision.'
    }
    $changes = & git -C $root status --porcelain
    if ($LASTEXITCODE -ne 0 -or $changes) {
        throw 'Run the comparison from a clean runner checkout.'
    }
    # Only pass public revision metadata. Builds and logs stay on Linux.
    & wsl.exe --distribution $Distribution --cd $root --exec bash -l tools/engine-performance/launch.sh $PR $selection $revision
}
exit $LASTEXITCODE
