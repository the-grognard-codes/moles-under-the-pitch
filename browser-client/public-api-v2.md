# Authenticated game protocol v2

V2 match clients bound incoming responses by UTF-8 byte length: `setupState` permits
2 MiB for large legal destination sets such as Solid Defence, `matchTranscript`
permits 768 KiB, and all other families remain limited to 256 KiB. The size gate
does not replace strict projection validation, the 8,192-action limit, recipient
checks, or request correlation. Browser and computer match clients share this gate.

**DEV transport update, 2026-09-21:** the installed backend accepts exactly
`wss://game-dev.molesunderthepitch.org/browser/v2`, Origin
`https://dev.molesunderthepitch.org`, with nginx forwarding only to Java loopback.
The paired DEV browser configuration was published with explicit owner approval;
served-artifact parity and real-browser WSS/reconnect checks passed. Signed-in
gameplay acceptance remains pending. PROD remains unavailable. Local policies remain
unchanged. See [DEV installation evidence](../.notes/overhaul-analysis/verification/r3-d/dev-install-20260921.md).

The game host serves exactly `/browser/v2`. All other routes, including
`/browser/v1`, `/session/v1`, `/spectator`, `/admin`, `/command`, `/gamestate`,
`/backup`, legacy result/replay HTTP endpoints and legacy desktop endpoints, return 404. No proxy to
FUMBBL exists. A normal HTTP request to the socket route is unavailable; invalid
origins, foreign Host headers, raw path variants and query strings (including an
empty `?`) fail the upgrade with 403 (malformed HTTP may receive Jetty's 400;
unmapped paths receive 404). Only HTTP loopback origins
`http://localhost:5173`, `http://127.0.0.1:5173`, `http://localhost:5000` and
`http://127.0.0.1:5000` are accepted currently. Docker publishes the v2
container only as `127.0.0.1:22231`. Native local connectors default to
`127.0.0.1`; the explicit `local.transport.container.forwarding=true` option
requires Docker's container marker and permits in-container forwarding only.
The Compose loopback publication is mandatory when that option is used.
The request Host must be `127.0.0.1:<server.base port>` or
`localhost:<server.base port>`; forwarded headers cannot override it.
Local v2 fixes Firebase to the approved DEV project and forbids emulator
credentials. Browser and hosting configuration reject mixed environment fields
before initializing authentication or opening a game socket. DEV permits only its
exact endpoint above; PROD and arbitrary WSS URLs remain unavailable. The older
service's TLS profile tests are not evidence for this v2 runtime; its actual DEV
listener checks are recorded separately in the installation report.

The `local-dev` browser now connects through loopback nginx at exactly
`ws://127.0.0.1:22232/browser/v2`, not directly to port 22231. The proxy requires
Host `127.0.0.1:22232`, the same exact local Origins, GET and WebSocket Upgrade;
rejects query strings and Authorization/Cookie headers; and supplies the fixed
backend Host `127.0.0.1:22231`. It strips forwarded headers and has no fallback
route or upstream retry. Absent routes remain 404; forbidden upgrades are 403
(malformed HTTP may be 400). This is a local diagnostic WS exception, not TLS
acceptance. See [startup and validation](../deployment/game-service/proxy/LOCAL.md).

An opt-in `local.browser.v2.proxy.profile=dev` handoff is now available for
isolated reverse-proxy validation. It replaces local Origins with exactly
`https://dev.molesunderthepitch.org`, requires Host
`game-dev.molesunderthepitch.org`, and forbids wildcard/container forwarding.
It does not itself publish a hosted browser build.
See the [nginx candidate and cutover limits](../deployment/game-service/proxy/README.md).
The native DEV launcher uses a separate exact marker-6 profile, fixed loopback
JDBC/listener addresses and a process-held storage lock. Startup verifies existing
marker-6 storage only; it cannot initialize or migrate a database. Neither this
launcher nor its systemd candidate is installed or activated by the repository.

Each JSON request has `version:2`, `type`, and a unique `requestId`. Human clients
authenticate first with `{type:"authenticate",bearer:<Firebase ID token>,purpose:"preparation"|"play"}`;
the independent computer service uses `authenticateComputer` with its service
token instead. Neither client
roles, email, name, UID, dice nor legal actions are accepted as authority. A
successful response exposes only the caller's internal account ID for exact
intent recovery. `purpose` is optional and defaults to `"play"` for existing clients.
One preparation and one play connection may coexist per account. The newest successful
connection replaces only the account's previous connection with the same purpose;
other purpose values are rejected. Purpose does not grant scopes or match membership.
Every operation and recipient delivery rechecks expiry, Firebase
disabled/revoked identity state and current MariaDB scopes. Failures are generic;
provider/JDBC exception details and request bodies are not logged.

| Family | Authorization before reads/retries | Recipient data | Mutations / denial |
| --- | --- | --- | --- |
| `catalog`, `validateTeam`, `savedTeam` | PLAYER, active identity | Frozen catalog or caller's own saved team | Existing validation/save/load/list; account document format 2 or named format 3; `AUTHENTICATION_REQUIRED`, `AUTHORIZATION`, existing validation/storage codes; `TEAM_NAME_TAKEN` for a create or rename whose trimmed, NFC-normalized, case-insensitive name matches another team in the account. Creates and renames serialize this check in the write transaction. |
| `preparedMatch` | PLAYER; bearer proof for human join; persisted membership for load/activate/creator operations | Frozen prepared game, caller role; fresh invitation code only for a human match creator | create/createComputer/join/load/activate/reissue/revoke/release; computer creation freezes two caller-owned teams and creates no invitation |
| `authenticateComputer` | Separate 32-byte service token, checked against the configured SHA-256 hash | `computerAuthentication` acknowledgement | Service connections never gain a Firebase account or PLAYER scope |
| `computer` | PLAYER for `status`; service credential for `register` | `READY`, `UNAVAILABLE`, or rejection code | `register` designates the daemon dispatcher; service workers can open separate connections |
| `computerJobs` (server event) | Delivered only to the registered service dispatcher | Active computer match IDs, without team documents | The daemon starts one independent away-side WebSocket client per match, up to its configured capacity |
| `preparationChanged` (server event) | Rechecked PLAYER scope and persisted membership of a preparation subscriber | Match ID only; no invitation or team document | Read invalidation only; recipient denial `VIEW_UNAVAILABLE` |
| `setup` | PLAYER plus account-to-match membership, or a service connection for the verified computer away side, before every load/action/retry | Join and repair snapshots, coach offers for durable moves, full states for the computer | Browser setup requires negotiated coach changes. Missing capability returns `RELOAD_REQUIRED` before execution. Server-issued decisions and exact retries; non-member `NOT_FOUND` |
| `browse` | SPECTATOR | Up to 100 active marker-6 match IDs, Home vs Away | Read only; copied R2-only rows never listed |
| `currentMatches` | PLAYER, current identity | Keyset pages of the caller's durable unfinished marker-6 memberships, frozen team names and public phase | Read only; includes unactivated preparations, excludes completed matches, never restores an engine |
| `watch` | SPECTATOR plus active match with both marker-6 membership rows | Public snapshot with `callerRole:"spectator"`, followed by `spectatorChange` frames | Requires negotiated `liveTranscript: true` and `spectatorChanges: true` on each watch. Missing capability returns `RELOAD_REQUIRED`; unavailable/finished/reference match `NOT_FOUND` |
| `matchResult` | PLAYER plus completed-match participant membership | Final score/metadata on `load`; one bounded recorded event on `replay` | Read-only; spectator and non-member `NOT_FOUND`; existing R2 result codes |
| Admin, support, legacy HTTP routes | Not exposed | None | HTTP 404; unknown protocol message `UNSUPPORTED_MESSAGE` |

An enrolled spectator can repair a missed terminal change through an authorized
watch on the same connection. Completion closes the match to new watchers and browse requests. No spectator chat, account profile,
saved-team document, private dice/checkpoint/request history or replay is sent on the live subscription.
Recipient reauthorization failure stops delivery with `VIEW_UNAVAILABLE`.
The browser clears views on disconnect, sign-out and access loss.

## Hosted match route

The setup page requests `{type:"currentMatches",after:null}` after authentication,
on focus, after preparation changes, and every 30 seconds while connected.
Each response has `code:"ACCEPTED"`, `matches` (at most 100 entries) and `next`
(a match UUID or null). Pass `next` as `after` to read the remaining entries.
Each entry contains exactly `matchId`, `callerRole` (home/away), `lifecycle`,
`homeTeamName`, `awayTeamName`, and `phase`. Names/phase may be null for an
unavailable entry; the away name is null while waiting for an opponent.
Lifecycle is WAITING_FOR_OPPONENT, AWAITING_SETUP, ACTIVATED, or UNAVAILABLE.
The caller supplies no account or role. The server reauthorizes PLAYER scope
before the membership query and excludes completed durable documents. A changed
or unavailable snapshot does not expose private data or create an engine.
Unactivated entries offer Continue setup; activated entries link to Resume.
Activated entries also offer Concede with the existing irreversible-action
confirmation. Confirm reads the authorized retained public revision using
`{type:"setup",operation:"concessionStatus",matchId}` (with the usual version and
request ID, without `expectedRevision`), then submits `setup/concede`
at that revision and refreshes the inventory after its reply. Cancellation sends
no request. A retained concession stays on setup after reload and uses the
ordinary explicit exact-request retry; it never automatically launches the pitch
  or resubmits the mutation. The displayed preparation is reloaded after the native
  reply so its lifecycle subscription and reconnect selection remain current.
  Compatible matches use the native concession flow. Incompatible retained runtimes
  can be conceded without restoring their engine: checksum and frozen identities
  are validated, a terminal result is persisted with compare-and-set protection,
  and the original native checkpoint remains intact. Exact retries reconcile
  uncertain completion; stale revisions, reused request IDs and corrupt data fail closed.
This opt-in response family leaves existing clients' messages and durable
formats unchanged; new clients require a server supporting this read operation.

Before enabling this inventory, invoke the existing explicit
`LocalAcceptanceBootstrap` against the acceptance profile. It verifies the
marker-7 schema and idempotently adds the account/match membership index from
`007-current-matches-index.sql`, without changing documents or the marker.
Ordinary server startup remains read-only and accepts the historical index
layout. The inventory query requires the new index; an unmigrated database
returns an unavailable refresh instead of periodically scanning all accounts.
Verify historical marker-6 copy evidence before applying this additive index.

`/play` shares Team Builder's shell, panels, typography and controls. Human
Opponent and AI Opponent buttons choose the setup mode. The human option shows
the existing invitation setup. AI Opponent shows five illustrated coach cards;
the whole card selects the coach and the chosen card is highlighted. Gobbo
“Wot Now?” Snotpick is configured, with a Skill level: Horrible label and
“Calls plays by throwing a squig at the playbook.” Bogruk is also configured, with
Skill level: Weak and his own durable policy. Grimbald, Morgath and Deep Bruise
have disabled Coming soon! cards with no protocol IDs. Their skill level labels
are Fair, Good and Expert, respectively. Coaches have no roster race restriction.
Gobbo still uses the existing random policy. A temporarily offline configured
coach remains selectable, but cannot create a game until the shared daemon is
available. The opponent roster sits immediately below the coach cards alongside
the player's own saved team; both are caller-owned saved rosters.
The match freezes both rosters immediately; the away clone has a separate
in-match identity and the name **Bugman's Best** for Gobbo or
**Bogruk's Almost Best** for Bogruk. The creator then selects
**Start game**. Computer creation is available while a daemon is registered.
Local and hosted environments use the same v2 messages and each needs its own
service token and running daemon; no computer accounts are required. See
[computer player setup](../computer-player/README.md).
Clicking **Start game** waits for the confirmed `ACTIVATED` response and opens
`/play/match?matchId=<uuid>` in the current tab. **Start game in a new window**
explicitly reserves a browsing context during the user gesture; the browser
decides whether it is a window or tab. If blocked or closed, launch falls back
to the current tab. The other player receives a server notification and a
same-tab continuation link plus an explicit new-window link. For an explicit
window handoff, preparation stays authenticated with its own connection purpose.
Reloading it replaces only preparation and leaves the play socket connected.
Preparation remains usable throughout the active match and for fifteen minutes
after completion. The existing thirty-second inventory poll evaluates cleanup;
legacy format-1 results without a terminal timestamp start retention when completion
is first observed. A spectator uses
the same match route with `watch=1`.
The match route mounts the existing setup/game view and seeds one `V2Client`
subscription from its validated URL. `/play/result?matchId=<uuid>` requests
participant-authorized `matchResult.load` and individual replay events; it is
not available to spectators after completion. Reload and reconnect request a fresh
authorized projection. A retained uncertain setup request takes precedence over
the URL and can only be retried with its original request ID and account. A
signed-out direct match link survives the constrained `/play` sign-in return in
session storage; no bearer or provider identity is placed in the URL. Firebase
Hosting's existing `/play/**` rewrite serves both routes.

Direct-link diagnostic coverage uses synthetic authorized accounts: fresh
connections with the same durable membership load the same role and revision,
and the newest authenticated socket of the same purpose retires the old socket before queued input
can run. A missing account membership (including a copied reference/legacy ID)
returns `NOT_FOUND` before any engine read. An activated match without a retained
checkpoint instead fails `SESSION_UNAVAILABLE`; it is never reinitialized.
The page explains an unavailable account/link without revealing whether another
account owns it. The reported local URL was also reproduced against the running
match-review backend: the preparation, two coach memberships, and checkpoint
existed, but the account owning the browser's uniquely identified saved team had
no membership in that match. The real JDBC access gate returned `NOT_FOUND` for
that account and `home` for its registered home coach. This was a genuine account
membership denial; no admission checks were relaxed. See the
[local diagnosis](../docs/verification/fifth-round-direct-resume.md).

## R3-E recipient contracts and display names

Coach labels remain `You`/`Opponent` for players and `Home`/`Away` for spectators.
Provider email, UID and display name are never a coach-label source. Catalog and
on-pitch player names remain public game text shared with spectators and are
rendered as React text/attributes, never HTML. Custom coach names remain backlogged.
The active v2 protocol has no chat message; the earlier session-chat foundation
does not authorize adding chat to v2.

Every response has exactly `version`, `type`, `requestId` and the fields below.
Unknown families and extra fields fail closed before rendering; nested team,
preparation and game structures retain their existing decoder contracts.

| Recipient response | Additional fields | Projection boundary |
| --- | --- | --- |
| `authentication` | `code`, `accountId` | Caller's internal account only, for retained intent; never a displayed name |
| `error` | `code` | No provider/JDBC exception, account or team payload |
| `browse` | `code`, `matches` | Each entry has exactly `matchId`, `label`; label is Home vs Away |
| `currentMatches` | `code`, `matches`, `next` | Own unfinished match page; no account, invitation, roster, checkpoint, or private retry history |
| `computer` | `code` | Current availability or service registration acknowledgement, with no account or team data |
| `computerAuthentication` | `code` | Service credential acknowledgement, with no account or team data |
| `computerJobs` | `code`, `matches` | Unsolicited match IDs only for the registered service dispatcher |
| `preparationChanged` | `code`, `matchId` | Authorized subscriber invalidation; no team or invitation |
| `preparedMatch` | `code`, `duplicate`, `callerRole`, `document`, `recoveryMatchId`; optional `invitationCode` | Member's frozen public preparation; non-null invitation only for creator/home |
| `savedTeam` | `code`, `document`, `versionStatus`, `validation`, `teams` | Own-account document, including uncertain-save responses; foreign/extra ownership fields rejected |
| `setupState` | `code`, `duplicate`, `state` | Public engine state; watch requires spectator role, player load requires a player role |
| `matchResult` | `code`, `result`, `event` | Completed participant-only metadata and at most one replay event; the v1 nested result decoder remains authoritative |
| `catalog` | Existing catalog metadata, positions, skills, resources and unsupported text | Frozen public catalog; no identity or storage internals |
| `teamValidation` | `catalogVersion`, `ruleset`, `valid`, `budget`, `skillPoints`, `messages`, `total` | Server validation of caller-supplied draft, no other account's data |

`v2-projection.ts` and `v2-projection.test.ts` declare/test all thirteen envelopes.
The existing nested decoders and service/native projection tests cover the
recipient boundaries. New DTOs or fields require explicit positive/negative
projection tests and a reviewed protocol compatibility decision before exposure.

The nested `setupState.state` and replay event state now carry
`projectionVersion:2`. Each player has public `art`, either
`{rosterId,positionId}` derived from the frozen match or `null` when the frozen
identity cannot be matched to an older engine player. The browser accepts the
earlier unversioned state for retained replay compatibility and rejects a
version-two player missing `art` or carrying extra/private art fields. This is
presentation identity only: it conveys no private team document, legality or
odds. Publish the updated game server and browser decoder together; older
browser bundles reject version-two states. The v2 transport envelope and
engine/replay/persistence formats remain unchanged.

The live nested state advances to `projectionVersion:3` for M5d. Every
server-issued action adds `target`: `null`, `{playerId}`, or `{x,y}` in canonical
pitch coordinates. The target is a display and pinning hint for that exact
action ID at that revision. It does not imply a multi-step route, success odds,
or permission to submit a different action. The decoder still accepts retained
unversioned and version-two replay states. New server/browser bundles must be
published together; older browser bundles reject version three. Recovery
compares historic projection versions against their corresponding current
presentation subset while retaining exact checks for the gameplay fields.
See [R3-E evidence and limits](../.notes/overhaul-analysis/verification/r3-e/README.md).

Preparation create selects an owned `teamId` and `expectedDocumentVersion`.
`createComputer` additionally selects `computerId`, an owned `computerTeamId`,
and `expectedComputerDocumentVersion`. The server freezes both saved teams in
one transaction, creates a distinct away clone named Bugman's Best, and adds
synthetic away membership without storing an invitation or a bot account.
Join supplies the transferable 128-bit `invitationCode` plus an owned team.
Invitations expire after one hour, can be revoked/reissued, and are hashed at
rest. A lost creation/reissue reply may recover the match without recovering its
secret code; the creator explicitly reissues it. No raw code is stored in retry
history. Release is a creator command before activation only, authorized by the
server's current connection registry; it removes the disconnected opponent,
rotates the code and retains audit/retry metadata. Active games are not purged or
reinitialized when browsers leave. R4 retains the durable abandonment/retention
and mutual save-for-later policy work.

Successful preparation responses subscribe that connection to changes for the
selected match. Join, activation and other successful preparation mutations
(including exact retries) notify other authorized subscribers with
`{version:2,type:"preparationChanged",requestId:null,code:"ACCEPTED",matchId:...}`.
The browser reloads the selected preparation through the ordinary authorized
`load` request and opens play when its lifecycle is `ACTIVATED`; the creator
does not have to press Resume play. Notifications for another selection are
ignored. An in-flight reload coalesces notifications. Neither notification nor
load acknowledges an uncertain mutation. Same-tab reconnect reloads preparation;
opening a player/watch view replaces that subscription. Deploy this updated
client with the updated server: older v2 clients reject this new event family.

Internally, membership supplies trusted home/away to the unchanged R2 engine.
Prepared/replay formats and the frozen Human catalog remain unchanged. Newly
activated v2 engines use private recovery runtime `ffb-3.4.0-bb2025-r4.1`,
recovery shape 3, for the server-owned default setup and mutual save/resume policy.
Existing `r2.2` and `r2.3` checkpoints keep their recorded policy and version when
restored; no active engine is upgraded in place.
On entering each side's ordinary SETUP phase, the first eleven eligible players
in roster-slot order are placed: first three on the line, remaining eight one
square behind. Unavailable players are skipped and extras remain in reserve.
The formation is editable and never auto-confirmed; native setup legality still
applies (including a required captain outside the first eleven, which the player
must swap in). Reads/retries/restoration do not reapply the template. Deployment
is part of the triggering mutation's checkpoint before acknowledgement, not a
client sequence of placements. No native BB2025 rule, dice or replay schema changed.
Account saved-team format 2 versions the ownership namespace separately; legacy
format-1 rows stay untouched. New account imports copy validated choices into a
new owned document and never adopt client-supplied ownership.

All operations use the existing single communication worker and bounded ingress,
connection and asynchronous delivery budgets. No concurrency expansion is made.
The Firebase lifecycle lookup currently runs on that worker: latency/capacity
has not been measured and no public-service readiness is claimed.

R4 checkpoint-enabled activation can return `ACTIVATION_LIMIT` (32 non-idle
resident engines) or `RETENTION_LIMIT` (1,024 retained checkpoint IDs by default).
Neither rejection activates the prepared game or discards an existing checkpoint.
An already-staged activation and existing gameplay/retries remain usable at the
retention limit. Completed reads/retries consume no resident slot. See the
[local lifecycle contract and measured limits](../containers/local/session-retention.md).

For an r4.1 match, `setup` additionally accepts `saveRequest`, `saveAccept`,
`saveReject`, `saveCancel`, `resumeRequest`, `resumeAccept`, `resumeReject` and
`resumeCancel`. Every operation includes the current `expectedRevision`; accept,
reject and cancel include the server-issued UUID `proposalId`. Membership is checked
before every operation and retry. Either original player may request; only the
other accepts/rejects and the requester cancels. `saveResume` in a live setup state
contains only `status`, `proposalId`, `proposer` and `expiresAt`. It never exposes
the checkpoint, dice, request history or clock base. Save and resume each require
two fresh agreements. A suspended game returns `MATCH_SUSPENDED` for gameplay;
after 30 days without a successful player action/save-control operation/resume it
becomes retained `MATCH_ABANDONED`. See the lifecycle contract for checkpoint,
restart, backup, expiry and deletion limits.

### Reactive decision timing and skill-first prompts

Optional `reaction` metadata in a version-4 setup state contains `id`, `actor`,
`title`, `expiresAt`, `serverNow`, optional `detail`, and optional positive
integer `allowanceMs`. New server projections include `allowanceMs`; older
checkpoints/messages without it use the legacy 30,000 ms allowance. The original
allowance is retained with the reaction checkpoint. This display metadata does
not change the server deadline or its legal timeout continuation.

The browser uses monotonic elapsed time against the reported deadline. Its
circular perimeter and numeric seconds represent the same remaining time,
turning red at 20% of the original allowance. Revisions, source selection and
remounts cannot extend that deadline. The client does not send an action when
the display reaches zero. Untimed decisions have no countdown.

Browser BB2025 built-in rerolls (Pass, Catch, Sure Hands, Dodge and Sure Feet)
retain account Always Use/Always Ask policy. Available skills are offered before
Pro/team alternatives. Declining an available skill resolves the original roll
without offering another reroll source; it does not force a turnover or replace
the native result-resolution sequence. A limited skill spent on an earlier
distinct roll can leave Pro/team alternatives available for a later roll. A roll
already rerolled cannot be rerolled again. Block-dice reroll selection is unchanged.

Older browser bundles reject unknown reaction fields, so deploy the matching
server/browser projection readers together.

### Frozen stadium presentation identity

Projection version 4 optionally carries the paired public fields `homeTeamArt` and `awayTeamArt`, each exactly `{ rosterId: string, league: string | null }`. Both appear or both are absent. The native projection reads League from the Match’s frozen resolved team catalog, even when no player has coordinates. Home League selects venue art; each roster selects its independent supporter and bench art. Viewer role, active player and halftime do not select themes. Older retained v4 views without these fields remain loadable; replay validates present identity against the frozen Match teams. Strict older browser bundles require coordinated rollout with the new server.

### Selected-player threat guidance

Current live `projectionVersion:4` coach states may include
`threats:{version:1,eligiblePlayerIds:[...],zonePlayerIds:[...]}`. IDs refer to
on-pitch public players. `eligiblePlayerIds` contains the acting coach's unfinished
players during their regular turn or Charge!; Charge selection uses the native
event's eligible participants. `zonePlayerIds` contains players from both teams
whose native state currently grants tackle zones, including rooted players and
excluding distracted, prone, stunned and off-pitch players. The browser filters
opposing sources and composes empty-square colors, Tackle symbols and the four
approved movement-skill patterns from existing public skill names.

This optional live decoration is absent from stored checkpoints, request history,
transcript/replay snapshots, spectators, nonacting coaches and paused states.
Retained states without it remain accepted and show no threat markings. Payloads
with unknown, duplicate, off-pitch or wrongly owned eligible IDs are rejected.
The field conveys skill presence and raw zone counts, not movement legality or
roll odds; selection and preference changes send no additional gameplay request.
Rebuild the Java service and browser together: older strict browser decoders
reject the new field, while a new browser against an older service omits threats.

### Selected-player movement reads and commit

Authenticated match coaches may read `{version:2,type:"movementRange",requestId,matchId,expectedRevision,playerId}`. The accepted response is `{version:2,type:"movementRange",requestId,code:"ACCEPTED",matchId,range}`. `range` has `rangeVersion:2`, `playerId`, `from:{x,y}`, integer `remaining` and `normalRemaining`, unique canonical destination arrays `normal` and `full` containing `{x,y}`, and `revision`. The origin is excluded from both arrays, and `normal` is a subset of `full`. Membership includes every valid native ordinary movement path within the respective allowance, regardless of roll difficulty. Leap, Jump and Pogo paths are excluded from this forecast; there are no step risks or roll targets in this response. The match's active team uses current activation eligibility and movement spent, while the inactive team forecasts its next activation with current posture and restrictions. Both coaches see the same forecast for a selected player. Finished active-team and immobile players have empty sets. Native special movement limits apply to Kickoff Return and Pass Block; other special modes omit ordinary range guidance. Reads do not select an actor, roll dice, change a revision, or grant mutation rights. Rebuild the browser and Java game service together when updating this range contract.

The acting coach may read `{version:2,type:"movementPreview",requestId,matchId,expectedRevision,playerId,kind,targetPlayerId,waypoints}`. `kind` is `"move"`, `"blitz"`, `"foul"`, `"pass"` or `"handOff"`; `targetPlayerId` is null for Move, an opponent ID for Blitz/Foul, and a teammate ID for Pass/Hand Off. Move needs one to 20 `{x,y}` waypoints. Blitz/Foul accept `[]` to choose a native-ranked adjacent approach, including zero steps when already adjacent. Supplied Blitz/Foul waypoints remain an unchanged prefix; if the last waypoint is not adjacent to the target, the server appends a reachable approach within the remaining budget and the twenty-waypoint limit. Pass/Hand Off preserve exactly the supplied route, permit zero movement, and require an unactivated source that holds the ball or will enter its grounded square along that route. Hand Off requires adjacency at the final endpoint; implied Pass requires a nonadjacent recipient and native passing range. They never infer extra movement or replace an unavailable declaration. The accepted response contains `plan:{planVersion:1,kind,targetPlayerId,waypoints,route,range?}`, where `route` is the existing route-version-3 preview with selected player, source, remaining movement, entered-square steps, revision, and actor. Optional `range` has the movement-range schema above, with `from` at the planned endpoint and both budgets reduced by entered steps (and native standing costs already included in the route budget). It is bound to the same player and revision. Blitz reserves one native movement for its block. Invalid or stale previews fail before activation. Rebuild the strict browser decoder and server together for the extended plan response.

Confirmed transfers use the same `movement` mutation and persisted pending-route state as Blitz/Foul. Native prompts pause the sequence; successful choices resume it automatically. The transfer executes once only after the expected endpoint is reached and the original recipient/action remains eligible. Interrupted movement, lost possession or invalidated eligibility cancel the pending transfer without choosing a different action or origin. Explicit menu declarations retain their native behavior, including passing to an adjacent square.

During `SELECT_BLITZ_TARGET`, the active blitzer can read its range and preview waypoints with `kind:"move"` without executing them. Its movement commit requires `kind:"blitz"` and a legal declared target. Selecting that target preserves the draft path and previews the completed approach. Other eligible players can still declare their own movement through the existing activation-switch flow.

The reviewed plan commits through the existing version-2 `setup` request with `operation:"movement"`, `matchId`, `expectedRevision`, `playerId`, `kind`, `targetPlayerId`, and canonical `waypoints`. The server revalidates the intent at that revision, declares Move, Blitz, Foul, Pass or Hand Off if needed, executes each native move step, and starts the attack or transfer on arrival without another confirmation. Blitz selects its native target before moving. An already active mover may continue a native movement action with `kind:"move"`; this does not change its declared action. Native prompts pause the committed route, whose remaining intent is saved in the match checkpoint and resumed after the required decision. Exact request retries use the existing setup idempotency history. Spectators cannot call these reads or commit movement.

During native `HIT_AND_RUN` square selection, offered `hitAndRun` actions carry canonical square targets and `hitAndRunDecline` declines the optional move. The browser renders the destinations with the pushback/follow-up arrow graphic, and submits the exact offered action on selection. The command bar labels decline as **Decline Hit and Run**. Pending, spectator and waiting-coach views cannot submit these choices.


## Negotiated coach changes

Play and preparation sockets that use `setup` must negotiate `liveTranscript: true` and `coachChanges: true` at authentication. The server echoes both flags. A browser receiving `RELOAD_REQUIRED` prompts the user to reload the tab.

Authorized `load` and `concessionStatus` reads return a full `setupState` with `coachChanges: true`, the revision and the chat count when available. A live match reads its recorded baseline through `matchTranscript`. The lobby uses the concession status revision to submit its request and needs no playback baseline.

For a committed move, `coachRecord` is an optional, public, uncorrelated frame. It contains the stored record with a whole-section and whole-player patch in place of its state. The base is the previous **recorded** revision. Staged placements, clocks and private offers do not advance this baseline.

The mandatory `coachOffer` names the match, revision and recipient role. Its patch changes the public state at that revision into the role's live state. The acting socket receives its original request ID. An accepted exact retry also returns a correlated offer with `duplicate: true`. Other sockets receive a null ID. A null patch or a missing base triggers one authorized setup load. Transient read failures retry with backoff. When the actor's post-commit grant is unavailable, a correlated `coachReceipt` confirms acceptance without disclosing match data. A reconnecting coach can settle a retained request from either reply before loading a baseline. The live match repairs its view and the lobby can return directly to preparation.

Forward playback keeps its own completed revision while the live state repairs. Missing records are read from the paged transcript. A reconnect establishes a new playback baseline and preserves the unresolved mutation's request ID for an explicit retry.

A play socket can also offer `liveKeyframes: true` with `liveTranscript`. The server echoes the capability if granted. Every 32 committed revisions, a negotiated `coachRecord` or `spectatorChange` can carry a public `keyframe` for that revision within the existing live frame limit. The browser compares the result of applying the record against the keyframe, uses the keyframe as the recorded baseline for playback and later patches, and applies the separate role offer or spectator status. Missing record bases still use the normal authorized repair.

A browser that detects drift can send `{version:2,type:"matchDrift",requestId,matchId,revision,clientBuild,paths}`. The paths are up to 16 distinct recorded section names. The server acknowledges a valid request and logs an admitted report as a single local warning. The client build is the Git commit embedded in the browser bundle, with `development` used when building outside a checkout.
