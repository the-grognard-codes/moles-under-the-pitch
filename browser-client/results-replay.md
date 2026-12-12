# Match results and replay

Both participants can open a completed BB2025 match through the authenticated
V2 connection. The completed result includes the final scores, frozen catalog
and preset, final revision, and record count. The terminal record and result
seal commit together. Reload or repeat the exact request to reconcile
`MATCH_OUTCOME_UNKNOWN`.

## Result and replay protocol

A result request uses the V2 WebSocket envelope.

```json
{"version":2,"type":"matchResult","operation":"load","requestId":"result-1","matchId":"12345678-1234-1234-1234-123456789abc","includeHistory":true}
```

Include `includeHistory: true` for the turn index, team and player names, and
announcement text. Omit it for result metadata alone. The response uses
`version: 2`, `type: "matchResult"`, `requestId`, `code`, `result` and the
reserved null `event` field, with `history` when requested. The result's
`formatVersion` is 4 and `eventCount` equals `finalRevision + 1`.
The retired single-event `matchResult` replay operation returns
`REPLAY_UNSUPPORTED`.

Replay seeks to the nearest keyframe at or before the target revision and
reconstructs the view with contiguous match record pages. Each page contains up
to eight records with a 512 KiB combined payload limit. A larger record travels
alone so the cursor can advance. The server checks access for each page read.
The browser uses the same recorded changes as live catch-up.

Unknown storage versions return `RECOVERY_UNSUPPORTED`. Missing or invalid
records fail with `RECOVERY_CORRUPT`. Results and replay are read-only and
preserve the stored history. See the
[V2 public protocol](public-api-v2.md) and
[match lifecycle and limits](../containers/local/session-retention.md).
