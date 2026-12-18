package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

/** Captures a durable revision and an independent spectator projection for browser parity checks. */
final class Format4ParityCapture {
    private final Format4Json codec = new Format4Json();

    JsonObject commit(SetupSession session, long workerStart) {
        return commit(session, workerStart, false);
    }

    JsonObject commit(SetupSession session, long workerStart, boolean comparison) {
        JsonObject row = new JsonObject();
        CompactMatchWrite.Capture capture = session.compactCapture();
        CompactMatchWrite.History history = new CompactMatchWrite.History(session.revision() + 1, 0, "0".repeat(64));
        CompactMatchWrite.Result result = session.writeCompactSnapshot(history, candidate -> {
            if (comparison) {
                row.add("nativeOutcomes", JsonArray.readFrom(capture.nativeOutcomes()));
                row.add("snapshot", JsonObject.readFrom(candidate.snapshot()));
            }
            return CompactMatchWrite.Result.DURABLE;
        }, () -> { throw new IllegalStateException("Format-4 parity write failed"); });
        if (result != CompactMatchWrite.Result.DURABLE) throw new IllegalStateException("Format-4 parity write was not durable");
        long workerNanos = System.nanoTime() - workerStart;

        codec.readRecord(capture.record());
        if (capture.keyframe() != null) codec.readKeyframe(capture.keyframe());
        return row.add("record", capture.record()).add("keyframe", capture.keyframe())
            .add("expected", session.spectatorView()).add("workerNanos", workerNanos);
    }
}
