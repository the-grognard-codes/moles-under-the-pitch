# Check Firebase revocation at authentication

## Accepted amendment: provider checks at authentication only

The maintainer accepted [#772](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/772)
on 2026-12-13 following the [#682 soak](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7681426637).
A Firebase lookup alone exceeded 100 ms in 1,546 of 1,550 slow worker
tasks. While it ran, every queued request waited. See [Changes](#changes).

Every connection and token renewal must authenticate with Firebase and check
revocation. Authentication fails closed if Firebase is unavailable. For the
verified issuer and subject, disablement or deletion retires all play and
preparation sessions. A revoked token retires sessions authenticated before
Firebase's valid-after cutoff. If the cutoff is unavailable, retire only those
authenticated at or before the rejected token's authentication time. An outage
alone does not retire sessions. Retain neither bearer tokens nor user records.

Incoming requests make no provider calls. Each checks token expiry and refreshes
local account, identity, scopes and applicable membership. This supersedes the
five-second reuse rule for incoming requests. Push authorization stays local
under #507. Neither path extends the original token's lifetime.

Firebase-only disablement or revocation can therefore take effect as late as
the next authentication or token expiry, whichever comes first. That permits
continued play and viewing for up to about one hour with standard Firebase ID
tokens, the exposure already accepted for pushes. Use local account and scope
controls for prompt moderation or emergency cutoff.

## Original decision (superseded)

Accepted for [#337](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/337)
on 2026-10-22. Remote Firebase account checks contribute about 102 ms to each
measured gameplay operation; reuse a successful check for at most five seconds
from its start, measured on a monotonic clock, without extending it on hits.
Initial authentication still verifies revocation, and every incoming request checks
token expiry and refreshes local account, identity and scopes; an expired provider
check must refresh successfully before authorization proceeds.

For incoming requests, this deliberately changes Firebase-only disablement/revocation
visibility from per-operation lookup to a maximum five-second cache window. Local lifecycle and
permissions remain immediate. A lookup failure or rejection invalidates cached
sessions for that provider identity, never authorizes from expired data, and is
not cached as success. Entries are bounded to 1,024 per authenticator, keyed by
account, issuer, subject, authentication time and token expiry; bearer tokens are
never retained. Monotonic timing prevents wall-clock changes from extending the
provider window, while token expiry uses UTC wall time. A process restart simply
loses positive checks and requires fresh verification.

## Accepted amendment: local authorization for passive pushes

Accepted on 2026-11-09 for
[#507](https://github.com/the-grognard-codes/fumbbl-rebuild/issues/507).
Approval: [maintainer's option A decision](../specs/engine-worker-publication-authorization.md#maintainer-approval).
This amendment covered unsolicited pushes. The later #772 decision extends
local authorization to incoming requests.

State publication, chat publication and preparation-change notifications refresh
local account, identity, scopes and relevant membership/role state and check the
recipient's existing token expiry before each push. They make no provider call
and do not require a still-fresh provider-success entry. Local authorization or
database failure denies delivery; local suspension or scope/membership removal
stops subsequent pushes. Enrollment alone never grants lasting authority.

An already authenticated, still-locally-authorized recipient may therefore keep
receiving pushes after Firebase-only disablement or token revocation until its
existing ID token expires, unless an earlier authentication detects the
revocation. The maximum passive exposure is the token's remaining lifetime,
roughly up to one hour for standard Firebase ID tokens
([Firebase session documentation](https://firebase.google.com/docs/auth/admin/manage-sessions)).
Push delivery cannot refresh the token or extend its expiry. An explicit
provider rejection must not leave affected sessions subscribed.

Provider outages alone do not stop eligible passive pushes while local checks
and token expiry still pass. Restart and reconnect require authentication.

This accepts delayed passive viewing cutoff for a game service to avoid a
background refresher, extra provider traffic and refresher failure/lifecycle
complexity. A suspended or compromised session could continue receiving its
permitted match state and chat during that window. Use local account/scope
controls for prompt moderation or emergency cutoff. A background provider
refresher is not required. [ADR 0006](0006-single-engine-worker.md) still bounds
local JDBC and aggregate publication work; implementation and validation of
this policy remain tracked by #507.

## Changes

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
