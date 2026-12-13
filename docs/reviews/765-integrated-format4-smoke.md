# Browser V2 integrated soak

Complete smoke evidence. Budget verdicts are independent.

## Run

- Source d74a6ea8ec367bdf753b924e5f3b427c1c28f8dd (working changes).
- Server sha256:d5ca15f0df41ac3d95ce7469bd4dd2cb475c44ba63a4c1c6c0249d4689093035.
- Browser bundle SHA-256 c23d407f9f94764ffbe72e2dd5a13a273c65652b5578882325ac8f8f0cc5319f.
- Node / Chrome / JVM / MariaDB versions — v26.12.1 / 158.0.8127.108 / 21.0.11+10-LTS / 11.8.9-MariaDB-ubu2404.
- Marker 14, format 4, heap 768 MiB, planned minutes 15.
- Two coaches and three spectators. Restore interval 4 revisions.
- Missing checks — none
- Window 2026-12-12T23:30:35.293Z to 2026-12-12T23:45:35.676Z.
- Verified recipients 5/5. Matches with five recipients 6. Full time 5.
- Measured abandonment confirmed. Heap census and dump captured.
- Cold restores 130 across 6 matches. Pooled native p99 52.6071 ms.
- Other warm setup loads 21.
- Rejected 0, timeout 0, transport failure 0, warm 15, invalid 0.

## Measurements

| Half | Metric | n | p50 ms | p90 ms | p99 ms | Max ms | Target ms | Verdict |
|---|---|---:|---:|---:|---:|---:|---|---|
| 1 | Durable decision | 308 | 35.0574 | 39.3868 | 45.6631 | 54.2776 | p99 ≤ 60 | pass |
| 1 | Healthy worker | 675 | 79.4316 | 142.9341 | 342.5347 | 445.4318 | p99 ≤ 100 | miss |
| 1 | Decision worker | 308 | 121.0481 | 163.0192 | 348.6392 | 382.1556 | p99 ≤ 100 | miss |
| 1 | Decision queue | 308 | 0.1606 | 284.2723 | 748.2568 | 936.5183 | — | observed |
| 1 | Five deliveries | 308 | 51.7597 | 65.9225 | 81.5925 | 95.1809 | p99 ≤ 5 | miss |
| 1 | Keyframe worker | 6 | 134.1965 | 354.8889 | — | 354.8889 | p99 ≤ 100 | insufficient |
| 1 | Ordinary worker | 302 | 121.0481 | 160.6267 | 344.6035 | 382.1556 | p99 ≤ 100 | miss |
| 1 | Native restore | 68 | 33.1095 | 42.7588 | — | 64.0442 | p90 ≤ 60 | pass |
| 1 | Load worker | 68 | 73.0743 | 244.386 | — | 445.4318 | p99 ≤ 100 | insufficient |
| 1 | Load queue | 68 | 0.1531 | 0.4787 | — | 251.1934 | — | observed |
| 2 | Durable decision | 301 | 34.5365 | 39.7947 | 46.1902 | 48.7835 | p99 ≤ 60 | pass |
| 2 | Healthy worker | 595 | 92.9803 | 139.8523 | 327.6063 | 405.7607 | p99 ≤ 100 | miss |
| 2 | Decision worker | 301 | 116.1923 | 147.3942 | 349.9815 | 405.7607 | p99 ≤ 100 | miss |
| 2 | Decision queue | 301 | 0.1479 | 291.3777 | 688.902 | 797.9548 | — | observed |
| 2 | Five deliveries | 300 | 49.21 | 62.8478 | 73.5396 | 120.9254 | p99 ≤ 5 | miss |
| 2 | Keyframe worker | 9 | 96.9261 | 288.8117 | — | 288.8117 | p99 ≤ 100 | insufficient |
| 2 | Ordinary worker | 292 | 117.1571 | 147.3942 | 355.3556 | 405.7607 | p99 ≤ 100 | miss |
| 2 | Native restore | 62 | 32.5434 | 39.6699 | — | 52.6071 | p90 ≤ 60 | pass |
| 2 | Load worker | 62 | 70.7043 | 94.6289 | — | 300.08 | p99 ≤ 100 | insufficient |
| 2 | Load queue | 62 | 0.1426 | 0.1907 | — | 554.7102 | — | observed |
| 2 | Full time | 5 | 113.3217 | 319.3455 | — | 319.3455 | p99 ≤ 100 | insufficient |

- Late / early snapshot ≤ 1.25 — pass (n=5, max 1.0804)
- tailRecords ≤ 32 — pass (n=614, max 5)
- tailBytes ≤ 65536 — pass (n=614, max 63917)
- Failed worker ms ≤ 2000 — pass (n=162, max 257.3204)
- Keyframe every 32 revisions — pass (620 records, 0 violations)
- Failed worker ceiling breaches 0. Browser failures with duration 162, max 1569.1 ms.
- gap 0, disconnect 0, drift 0, rate-limited 14, failure 148, hit-and-run 0, page-crash 0, driver-error 0, delivery-timeout 1, reconnected 1. Unattributed throttles 0.
- Decisions without confirmed five-recipient delivery 1, including 0 still missing an applied revision.
- Stale preview or range responses among browser failures 146.
- Throttled requests by type — currentMatches 14
- Restarts 0, OOM 0, quarantine replies 0.

p99 needs 100 samples per group. Native restore p90 needs 10. No restore p99 target has been adopted.

## Comparison with #650

The #650 keyframe worker p99 ranged from 31.0–45.5 ms early and 31.3–81.3 ms late. Keyframe delivery measured 1.88 and 1.54 ms. Late keyframe writes ranged from 30.2–80.4 ms.

ADR 0014 / #650 reference (early then late, ms) — ordinary write p99 30.7–56.9 and 31.7–98.5, worker 33.5–57.5 and 32.0–99.2, five deliveries 3.06 and 0.65. Late restore p90 50.1 (n=9). Quiet ordinary full time p99 30.5–96.0. Snapshots 91,336 and 86,294 bytes.
