# G1 remark investigation outcome

[Issue #817](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/817) · [Report](g1-remark-overlap.md) · [Recipient timelines](g1-remark-timelines.md)

**Keep ADR 0014 unchanged.** One of three untouched gates breached early
ordinary delivery at 5.825 ms p99. None of the three diagnostics breached.
Remarks coincided with slow shared projection, a coach send and entry into
a coach reply. One young collection coincided with slow encoding. Four
other remarks during handling missed all seven intervals. This supports
pause overlap as a mechanism without establishing why the clean gate failed.

| Acceptance evidence | Result |
| --- | --- |
| Separate verdicts, ranks and completeness | [Controls](g1-remark-overlap.md#untouched-controls) and [diagnostics](g1-remark-overlap.md#instrumented-diagnostics) cover 5,299 revisions with zero repairs. |
| Matched intervals, uncertainty and overhead | [Thirty selected timelines](g1-remark-timelines.md) include every slow case, same-revision comparisons, remarks, medians and half transitions. |
| Decision and owner | [Storage and live-sync maintainers](g1-remark-overlap.md#uncertainty-and-decision) should measure a breach with fewer probes before proposing a fix. |

Both checkouts built with Maven and compiled server tests. The storage
restore report tests passed. Six storage acceptance workloads and Chromium
playbacks completed. Re-running the stock reporter reproduced all six saved
summaries byte for byte, including HOLD exits. The
[prior audit](live-delivery-latency.md#reproduce-and-audit) checked recipient
counts, terminal repetitions and all 24 ranks. A separate descending sort
selected index floor(n/100) for p99. Synthetic interval checks and exact
nanosecond sums passed.

Only documentation ships. The temporary Java probe, analysis scripts and
raw logs remain local. No production code, UI, assets, Hosting artifacts,
CI gates or budgets changed. Full Java, browser unit, site and static
delivery suites were outside this documentation change. No reference
capture remains for the maintainer.
