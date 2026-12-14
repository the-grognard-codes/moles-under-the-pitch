# Live viewer credential renewal

[Issue #773](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/773)
follows the [#682 soak](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/682#issuecomment-7681426637)
under [#651](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/651).
[PR #775](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/775)
builds on [authentication-only Firebase revocation checks](firebase-authentication-only-outcome.md).

## Reproduction and result

Before the production changes, commit `5c785ae08` reproduced the idle spectator
stall. The viewer authenticated 3.663 seconds before expiry. With revision 1
applied and no outstanding requests, the next publication produced
`VIEW_UNAVAILABLE`. At five seconds after expiry the page was still at revision 1
with no second authentication or repair. The draft PR recorded this result first.

The same loopback test on `260ee5128` used a real Chromium WebSocket, Jetty,
the Java publisher, its expiry check and the browser V2 client. The fixture
supplies synthetic sign-in, membership, snapshots and repair pages. It exposes
expiry to the client only for the proactive cases. The driver advances play
50 ms after the original deadline, then advances again after the first repair.

| Role | Renewal | Authentication relative to expiry | Revision 3 applied by | Expiry refusals |
| --- | --- | ---: | ---: | ---: |
| Spectator | Reactive | +83 ms | +105 ms | 1 |
| Coach | Reactive | +61 ms | +86 ms | 1 |
| Spectator | Proactive | -1,215 ms | +82 ms | 0 |
| Coach | Proactive | -1,206 ms | +87 ms | 0 |

Each page applied records 1, 2 and 3 exactly once with no reload. Each coach
sent one action, received no acknowledgement and retained that action for
explicit retry. The spectator was idle before publication. These measurements
describe local loopback, without a remote provider or network latency.

With browser dependencies and Chromium installed, run from the root in PowerShell.

```powershell
$env:MUTP_VIEWER_EXPIRY = '1'
./tools/target-build.ps1 test -Module ffb-server -Test 'BrowserV2RouteTest#liveViewerExpiry'
```

## Behavior and limits

- Expiry removes enrollment and produces a data-free `AUTHENTICATION_REQUIRED`
  across live pushes, staged placement, preparation and delayed notices.
  Local denial keeps `VIEW_UNAVAILABLE`. A durable action can still receive
  its state-free receipt. Its ensuing repair requires authorization.
- The client uses JWT expiry only to schedule renewal, leaving one third of
  the remaining lifetime up to one minute. It opens a new socket and uses
  the existing forced token fetch and initial authentication. A different
  account cannot inherit the retained board. A rejected sign-in ends the session.
- A second automatic refresh waits for the 30-second window to end. This
  deliberate throttle can exceed five seconds for repeated short expiries.
  Two rapid attempts without progress exhaust the retry allowance. Successful
  re-enrollment with a later expiry resets it. Disconnect and terminal view
  denial cancel renewal.
- The board stays mounted while the client requests watch or coach repair
  from its recorded base. When only a snapshot is available, the visible
  play page retains its history cursor. The browser regression checks the
  full interval from revision 2 to 12 across multiple transcript pages.
- The [integrated soak](../operations/integrated-format4-soak.md) counts
  same-page recoveries after reauthentication and applied re-enrollment,
  harness reloads and successful reloads separately. Older reports cannot
  establish a client recovery count. No bearer enters this evidence.

## Verification

The 118 focused Java tests and 657 browser unit tests passed. The production
build, asset checks after normal asset sync, BB2025 audit, site checks, site
unit tests, environment verification and local DEV and PROD Hosting assembly
and verification passed. On Windows the initial asset check found a line-ending
difference in the generated stadium catalog. No generated change is included.

43 of 44 hosted browser tests passed, including replay and live history.
The restored chat height assertion in `site/test/play-browser.test.mjs`
also failed on an isolated pre-fix checkout. The chat layout and assertion
are unchanged. The live catch-up, pending recovery and reconnect suites passed, including desktop and mobile denial handling.

The maintainer's remaining measurement is the six-hour DEV soak on the
configured host after merge, using Firebase DEV credentials and Compose.
Token lifetime, provider policy, preview and range errors, and current-match
throttling are unchanged. There is no deployment or cutover in this work.
