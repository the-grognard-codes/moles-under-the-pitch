# Moles Under the Pitch

An independent browser client and Java server inspired by the venerable tabletop
fantasy-football game. This project is not affiliated with any publisher or existing
online service.

MUTP supports browser clients only. Browser V2 is the sole supported runtime and protocol.
See the [browser client guide](browser-client/README.md),
[development and release guide](docs/development-and-release.md), and
[Unreleased changes](CHANGELOG.md).

## Development startup

The supported full local application starts with:

```powershell
node tools/dev-local.mjs --start
# Rebuild and restart a managed instance:
node tools/dev-local.mjs --restart
```

Follow [deployment usage](deployment/README.md) for prerequisites, local credentials,
and service ownership. This starts local services and does not publish remotely.
The current V2 runtime uses the existing Firebase authentication and separately
provisioned browser database. It exposes `/browser/v2`; other game-server routes
return 404. See [local runtime and retired storage](containers/local/README.md).

## Reproducible build and tests

From the repository root in PowerShell:

```powershell
./tools/bootstrap.ps1
./tools/target-build.ps1 test -Module ffb-server -Test BrowserJettyContractTest
./tools/target-build.ps1 verify
npm test --prefix browser-client
npm run build --prefix browser-client
npm run build:play --prefix browser-client
```

All Java modules require JDK 21 or newer and compile for Java 21. Setup and CI pin
Temurin 21.0.11+10 and Maven 3.9.9; compatibility with newer JDKs is unverified.
Supply `-JavaHome` to bootstrap on Linux or to select an existing JDK. The target
launcher reuses that configured JDK. The server uses Jetty 12. See the
[runtime policy](containers/local/runtime-compatibility.md),
[Windows setup](docs/windows-development-setup.md), and
[Ubuntu setup](docs/ubuntu-development-setup.md).

## Experimental training lab

The optional [training harness](computer-player/training/README.md) runs bounded
local exhibitions and learning experiments. The [Training lab](computer-player/training/UI.md)
provides local controls; the static site's `/training` page is a read-only viewer.
Python and CUDA are optional and are not required to play the game or build the site.

See the [opponent learning roadmap](docs/specs/computer-opponent-learning-roadmap.md)
for the intended four difficulty tiers and imitation-first research plan. AI research
is currently deferred while game polish, graphics, UI, and additional teams take priority.

## Components

| Directory | Purpose |
| --- | --- |
| `ffb-common/` | Shared rules, models and native engine commands used by browser adapters and recovery. |
| `ffb-match-worker/` | Deadlines, timing, phase recording and the replay turn index for the single engine worker. |
| `ffb-teams/` | Versioned catalog lookup, saved teams, validation flow and storage contracts. |
| `ffb-teams-bb2025/` | BB2025 rosters, prices, team validator and draft and frozen catalog formats. |
| `ffb-server/` | Browser endpoints and authoritative game engine. Game sequences use `Step` and `SequenceGenerator` classes. |
| `ffb-tools/` | Roster and engine development utilities. |
| `ffb-statetest/` | Native game-state regression tests. |
| `browser-client/` | TypeScript/React V2 browser application and development previews. |
| `assets/game/` | Canonical browser artwork and asset tooling. |
| `site/` | Public site, authentication entry and merged-PR updates. |
| `computer-player/` | Browser-protocol computer opponent. |

The standard server entry point is
`com.fumbbl.ffb.server.FantasyFootballServer`. It accepts `-inifile path` and
optional `-override path`; only V2 is supported.
Use the supported environment launchers to load secret files, verify the schema,
and enforce local/native profile restrictions. Runtime startup does not provision
or reset a database. Browser-owned match services persist current results/recovery.
