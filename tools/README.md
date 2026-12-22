# Java 21 build toolchain

All project Java modules compile for Java 21 and require JDK 21 or newer.
Setup and CI pin Temurin 21.0.11+10 and Apache Maven 3.9.9 in
[target-build-toolchain.json](target-build-toolchain.json). Newer JDKs may be
selected explicitly but are outside the validated support matrix.

## Setup

On Windows, install the pinned JDK using [Windows setup](../docs/windows-development-setup.md),
then run from the repository root:

```powershell
./tools/bootstrap.ps1
./tools/target-build.ps1 info
./tools/test-tooling.ps1
```

To select an existing JDK, including on Linux:

```powershell
./tools/bootstrap.ps1 -JavaHome '/absolute/path/to/jdk-21'
./tools/target-build.ps1 info
```

[Ubuntu setup](../docs/ubuntu-development-setup.md) installs the pinned Linux JDK.
Bootstrap installs Maven under ignored `.tools/`, validates the existing JDK and
saves its absolute path in `.tools/java-home.txt`. Rerun it after moving a checkout
or changing JDK installations. It does not install a second Java runtime.
An explicit `-JavaHome` overrides the saved selection for one build.

PowerShell 5.1 and 7 are supported. If Windows execution policy blocks scripts,
use a process-only invocation such as:
`powershell.exe -NoProfile -ExecutionPolicy Bypass -File tools/bootstrap.ps1`.
Machine execution policy stays unchanged.

## Build and tests

```powershell
./tools/target-build.ps1 info
./tools/target-build.ps1 test -Module ffb-statetest -Test BlockTest
./tools/target-build.ps1 test -Module ffb-statetest -Test 'BlockTest#bothDownResolvesBothPlayersToProne'
./tools/target-build.ps1 install
./tools/target-build.ps1 verify
```

`install` performs `clean install`; `verify` performs `clean verify` across the
four-module reactor. Focused selectors include prerequisite modules with `-am`;
check the nonzero test count because a mistyped selector may match nothing.
`build.ps1` remains a compatibility alias for this same launcher, including its
`focused` characterization subset. There is one current Java baseline and no
Mockito compatibility profile. The standalone service is verified separately:

```powershell
mvn -B -f game-service/pom.xml clean verify
```

Run that command with JDK 21 and Maven 3.9.9; both POM roots enforce the minimum
Java version. Browser validation remains separate; see the root README.

## Reproducibility and offline use

Bootstrap verifies the Maven ZIP against the manifest SHA-512 before extraction.
It checks `.tools/downloads` and the historical Maven audit archive first. For
downloads, Maven Central is the primary source and the Apache archive is the
fallback. Bootstrap retries transient HTTP and connection failures with bounded
backoff. If a download fails its checksum, bootstrap reports each source it
tried and stops. Rerun bootstrap for a fresh download.

Offline setup requires the pinned Maven archive and an installed JDK. Run
`./tools/bootstrap.ps1 -JavaHome /path/to/jdk -Offline`.
After dependencies have been downloaded, add `-Offline` to the build launcher.

The launcher uses the project Maven installation, `.tools/repository`, checked-in
empty user/global settings, UTF-8 Maven options and no ambient Maven startup
customizations. It restores the caller's environment and location and returns
Maven's exit status. Test reports are in module `target/surefire-reports` directories;
save evidence before another clean run. Packaging retains legacy timestamps and
Built-By metadata, so fixed tools do not imply byte-identical archives.

Tooling checks exercise offline setup, corrupt archives, paths containing spaces,
Java version rejection, caller environment restoration and Maven failure propagation.
A loopback HTTP server tests retries, `Retry-After`, the Apache fallback path,
checksum diagnostics and cleanup after interrupted downloads.

CI uses the same bootstrap with the pinned Java 21 JDK. Validate and the Java
state-test shards restore the Maven ZIP before bootstrap. They share a separate
dependency cache that can restore a previous key after a POM change. A clean
build recompiles project classes for release 21.

## Historical references and runtime retirement

The frozen Java 8 characterization belongs to revision
`56c19c80070861e89f465f1989be403d3aad0ffd`. Its scripts exist at that revision;
current scripts build current Java 21 sources. Preserve the
[archived evidence](../.notes/overhaul-analysis/verification/r1/java8-baseline/README.md)
for historical interpretation. Current setup no longer provisions or requires
that runtime. Existing ignored tool archives are machine-local artifacts and
are not automatically deleted.

See [runtime compatibility](../containers/local/runtime-compatibility.md) before
retiring old processes or handling stored matches. Build success alone does not
establish recovery or deployment acceptance.

## BB2025 engine fuzzing

From the repository root, prepare the test host with `./computer-player/training/prepare.ps1`
on Windows or `sh computer-player/training/prepare.sh` on Linux after bootstrap.
Use Node 26, Git and the pinned JDK on PATH. Once prepared, matches need no network,
database or credentials.

```sh
node --test tools/test/fuzz*.test.mjs
node tools/validation/fuzz.mjs --matches 4 --seed 1
node tools/validation/fuzz.mjs --workers 2 --time-budget-seconds 600 --out .tools/fuzz-nightly
node tools/validation/fuzz.mjs --matches 1 --seed 10
```

| Option | Default | Meaning |
| --- | --- | --- |
| `--matches` | 1, or until the time budget expires | Maximum starts |
| `--seed` | Random, printed at startup | First unsigned 32-bit seed. Subsequent matches increment it by one |
| `--workers` | 1 | Independent JVMs with one active match and a 512 MiB heap each |
| `--time-budget-seconds` | Unlimited | Stop the batch, counting unfinished matches as interrupted |
| `--max-decisions` | 4000 | Fail a match still playing after this many requests |
| `--match-timeout-ms` | 120000 | Wall time per match including host startup |
| `--out` | `.tools/fuzz/` | Failure JSON directory. Repeating a failing seed replaces its file |

Both coaches sample the entire offered menu. An available exit gets an extra 16% chance,
then priority after 30 decisions in the period. A separate random stream builds each
pair of Human and Orc squads. The host validates both, pins the opening and play dice,
and advances a synthetic clock per command. Duplicate and restore probes wait for a
committed revision because staged edits have no durable receipt.

The generator deliberately keeps the original seed mapping so the recorded failures
remain replayable. Its pools omit Ogres and Trolls, so this batch cannot exercise
Throw Team-mate or Big Guy traits. The turn check follows #860 strictly. When
investigating a `turn` failure, check for a late kick-off Time-out, which can
legally move both counters back one turn.

A failed match sets exit status 1. The batch continues with a fresh host. Use the
printed replay command on the same prepared build and compare decision hashes.
The JSON includes the synthetic squads, ordered requests, build identity, failure
code, message and stack. Wrapped engine failures use the root cause's message and
first frame. For uncaught Java errors the fuzzer keeps up to 65,536 characters of exception
text starting at the header. A killed process may leave no Java trace.
Machine timeouts and process exits may depend on local load.
The [initial run and issue draft](../docs/specs/engine-fuzz-testing-outcome.md)
explain why a larger batch can return nonzero even when the smoke seeds pass.
