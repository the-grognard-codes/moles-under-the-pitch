# Check Firebase revocation at authentication

Status: accepted on 2026-10-22 for [#337](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/337). Last decision change on 2026-12-20. See [Changes](#changes).

Firebase checks revocation when a connection authenticates and when its token is renewed. Routine operations use the token's own expiry and the local checks below. A provider call on the single engine worker holds up every match, so routine play makes none.

## Decision and boundaries

### Authentication and token renewal

- Every connection and token renewal must authenticate with Firebase and check revocation. Restart and reconnect require authentication.
- Authentication fails closed if Firebase is unavailable.
- **Disabled or deleted account:** retires all play and preparation sessions for the verified issuer and subject.
- **Revoked token:** retires sessions authenticated before Firebase's valid-after cutoff. If the cutoff is unavailable, retires only those authenticated at or before the rejected token's authentication time.
- An outage alone does not retire sessions.
- Retain neither bearer tokens nor user records.

### Requests

Incoming requests make no provider calls. Each checks token expiry and refreshes local account, identity, scopes and applicable membership.

### Pushes

- Before sending a confirmation, state update, private offer, chat publication, preparation notification or reconnect response, refresh local account, identity, scopes and relevant membership or role state, and check token expiry. The refresh applies even when the message carries staged positions. These checks make no provider calls.
- Local authorization or database failure denies delivery. A local check that detects suspension or loss of scope or membership denies access and removes the viewer from the publication enrollment.
- Only standalone `stagedPlacement` frames skip the local refresh. They carry public unconfirmed positions and selections, leave the durable revision unchanged and carry no private offer. Check current enrollment, token expiry and the remaining worker budget before each send. These checks make no database, provider or service calls. [ADR 0015](0015-engine-separation.md#staged-placements-and-revoked-access)
- A provider outage alone does not stop eligible pushes.

Neither requests nor pushes extend the original token's lifetime.

## Alternatives considered

- **Reuse a successful provider check for a few seconds on requests.** Used until 2026-12-14. An expired check still blocked the worker. See [Changes](#changes).
- **Refresh provider checks in the background.** Not required. It adds provider traffic and a refresher whose failures and lifecycle need handling.

## Consequences and known gaps

- Firebase-only disablement or revocation can take effect as late as the next authentication or token expiry, whichever comes first. That permits continued play and viewing for up to about one hour with standard Firebase ID tokens ([Firebase session documentation](https://firebase.google.com/docs/auth/admin/manage-sessions)).
- A session affected only at Firebase can keep playing and receiving permitted match state and chat during that window. Local account and scope controls take effect at a fresh local check. A locally revoked viewer can keep receiving standalone staged frames until a check detects the denial and removes the viewer or the token expires.
- Local JDBC and aggregate publication work follow [ADR 0006](0006-single-engine-worker.md).

## Changes

### 2026-11-09T11:39:37-05:00 — Pushes

- **Changed:** pushes use local authorization and token expiry only.
- **Previously:** a push needed a provider check no older than five seconds for each recipient.
- **Why:** per-recipient provider calls multiplied provider latency across a publication. A game service can accept a delayed viewing cutoff.
- **Source:** [#507](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/507), [maintainer's option A decision](../specs/engine-worker-publication-authorization.md#maintainer-approval)

### 2026-12-14T05:31:13Z — Title, request policy and #507 amendment

- The title and original decision described reusing successful provider checks
  on incoming requests for five seconds. [#772](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/772)
  supersedes that rule with revocation checks at connection and renewal only.
  The [#682 soak](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7681426637)
  attributed 1,546 of 1,550 slow tasks to provider calls over 100 ms.
- The #507 amendment previously exempted only pushes. It relied on incoming
  requests to detect revocation, fail closed on lookup errors and invalidate
  cached successes. Requests now share local checks and token expiry with
  pushes. The next authentication can detect revocation earlier. We removed
  cache extension and invalidation language because no success cache remains.
  Pushes still cannot extend expiry. Reconnect still requires authentication.

### 2026-12-14T06:00:35Z — Scope of explicit rejection

The initial #772 edit disconnected every session for a verified identity.
As the [review](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/774#discussion_r4908820059)
showed, replaying a stale token could then disconnect a valid later sign-in.
Revocation now uses the Firebase cutoff or, if unavailable, the rejected
authentication time as the last known revoked time. Disablement and deletion
still apply to the whole identity. This entry follows the
[maintainer's revision instructions](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/774#issuecomment-7689126651).

### 2026-12-16T03:57:58Z — Layout

- **Changed:** the amendments are merged into one current decision, and a status line was added. No decision changed.
- **Previously:** [the full earlier text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/4108cd2d5165759583e5e13045d46d56da7e655a/docs/adr/0005-bounded-provider-revalidation.md)
- **Why:** the maintainer asked for ADRs that read as current references, with their history at the bottom.
- **Source:** [PR #783](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/783)

The request rule in force from 2026-10-22 to 2026-12-14:

> Remote Firebase account checks contribute about 102 ms to each measured gameplay operation; reuse a successful check for at most five seconds from its start, measured on a monotonic clock, without extending it on hits. Initial authentication still verifies revocation, and every incoming request checks token expiry and refreshes local account, identity and scopes; an expired provider check must refresh successfully before authorization proceeds.
>
> For incoming requests, this deliberately changes Firebase-only disablement/revocation visibility from per-operation lookup to a maximum five-second cache window. Local lifecycle and permissions remain immediate. A lookup failure or rejection invalidates cached sessions for that provider identity, never authorizes from expired data, and is not cached as success. Entries are bounded to 1,024 per authenticator, keyed by account, issuer, subject, authentication time and token expiry; bearer tokens are never retained. Monotonic timing prevents wall-clock changes from extending the provider window, while token expiry uses UTC wall time. A process restart simply loses positive checks and requires fresh verification.

### 2026-12-20T06:57:01Z — Authorization for staged broadcasts

- **Changed:** only standalone staged frames rely on current enrollment, token expiry and the worker budget. Requests and other deliveries require a fresh local check.
- **Previously:** every state push required a fresh local check, and the push policy said suspension or scope or membership removal stopped subsequent pushes. [Prior text](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/a989d3aec887364056124594ab448b8790ac8a6d/docs/adr/0005-bounded-provider-revalidation.md).
- **Why:** the scoped exception keeps staged broadcasts free of blocking database work on the shared worker.
- **Source:** [maintainer acceptance](../specs/game-engine-review-adr.md#maintainer-acceptance)
