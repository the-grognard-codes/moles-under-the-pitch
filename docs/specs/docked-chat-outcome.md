# Docked chat on phones

[Issue #767](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/767) follows [PR #780](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/780) and the [match history cache work](match-history-caches-outcome.md).

When chat has paging controls, the default dock reserves the newest speaker's full rendered name and one message line with their actual spacing. It measures the pager and either the write hint or the open form, including margins. Longer messages scroll. The home dugout follows the dock and the existing HUD limit still caps its height. Minimize keeps the header and Maximize uses the available space.

## Chromium measurements

The original late live history test passed on `4108cd2d5`, which has the same browser and site sources as #780 (`cd5e4739e`). The stronger test caught clipping on first load and after Restore for both coaches and spectators in all three phone sizes. Each row uses the newest of 193 messages with the single-line speaker “Home” at 390 × 844. Heights are in CSS pixels.

| Text | Message | Pane before | Clipped at top | Pane after | Panel after |
| --- | ---: | ---: | ---: | ---: | ---: |
| Small | 43 | 44 | 2 | 49 | 145 |
| Medium | 49 | 44 | 8 | 55 | 151 |
| Large | 55 | 44 | 14 | 61 | 157 |

The fixed pane leaves 3px above and below the message. Switching from small to large and opening or closing the form kept the large message visible. Earlier, the range, Later and Latest fit inside Chat with the existing wrapping. Restoring after an incoming message cleared the unread indicator at the live edge. Desktop retained its 152px panel and 79px pane.

| Medium text | Before | After |
| --- | --- | --- |
| Coach, 390 × 844 | [Before](references/docked-chat/coach-before.png) | [After](references/docked-chat/coach-after.png) |
| Spectator, 390 × 844 | [Before](references/docked-chat/spectator-before.png) | [After](references/docked-chat/spectator-after.png) |
| Coach, 1440 × 1080 | [Before](references/docked-chat/desktop-before.png) | [After](references/docked-chat/desktop-after.png) |

The desktop captures are byte-identical. The phone captures show the dock during initial loading of the pitch. The Game Log retains its independent sizing. No changes to the result tabs, chat paging, storage, protocol, or short-screen breakpoints were needed.

## Verification

Review of [PR #782](https://github.com/the-grognard-codes/moles-under-the-pitch/pull/782) exposed clipping with a wrapped team name. The phone regression now uses matching team names so the speaker includes the side qualifier. It verifies wrapping at every size, checks the return from maximized chat and disables Chromium scroll anchoring during resize and composition. Live-edge readers stay at the bottom while readers browsing older messages keep their place.

The three window sizing tests, chat interaction test and strengthened hosted history regression passed. The remaining maintainer checks are touch and font rendering on a real phone, including Safari on iPhone, and a full `node tools/dev-local.mjs --start` on the local stack.
