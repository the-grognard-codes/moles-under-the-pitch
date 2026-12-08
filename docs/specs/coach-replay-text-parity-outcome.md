# Format-4 coach and replay Game Log parity

The two-coach integration test captures the raw records, stored keyframes, and replay name catalogue through the completed match's read paths. The test feeds that history to the browser's replay range reader and compares the presented action labels, announcements, and names against each coach's Java transcript at every revision. The fixture covers 52 records, including the start, the revision-32 keyframe, and the terminal record. Its live-delivery assertions also cover a dropped update repaired from history and a cold terminal read with an unreadable private snapshot. [Issue #746](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/746) · [Ticket 13b](compact-coach-changes-outcome.md)

A focused format-4 fixture exercises chained raised-player suffixes, a Riotous Rookie, a shared-name turnover cause, the default turnover reason, action and reroll labels, a touchdown scorer, half-time and full-time text, and paired kickoff and weather text. Both fixtures use the production presenters. The change affects test coverage only.

Separate replay-only changes to the reroll label and Riotous Rookie name each failed the comparison at the affected revision. The unchanged presenters passed against the same fixture.

The focused Maven run passed the two-coach MariaDB journey, the wording fixture, and the existing publisher tests. A separate Maven run passed all 52 compact-store tests against MariaDB. The Java build, persistence contracts, browser unit tests, hosted replay journeys, and Static delivery checks passed.

The worker killed the full Maven test reactor and the Java CI shards on both this change and the unchanged base. Browser interaction shards and the site browser command also failed on both checkouts with Chromium crashes or Playwright errors.
