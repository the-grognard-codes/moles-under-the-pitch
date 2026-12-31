package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

import java.sql.SQLException;

/** Bounded reads from the recorded public history of a match. */
public interface MatchRecordHistory {
    int VERSION = 4;

    /**
     * Returns the closest keyframe at or before a valid target revision.
     * @throws MatchService.Failure with RECOVERY_UNSUPPORTED for an unsupported keyframe format version,
     * or RECOVERY_CORRUPT if the expected keyframe is missing or invalid
     * @throws IllegalArgumentException if the revision is outside the history
     */
    MatchRecordHistory.Keyframe keyframeAtOrBefore(int revision) throws SQLException;

    /**
     * Contiguous record page starting at {@code from}, capped at 8 records and 512 KiB of record payload.
     * A larger format-4 record travels alone so the cursor can always advance.
     * The end cursor is valid and returns an empty page.
     * @throws MatchService.Failure with RECOVERY_UNSUPPORTED for an unsupported record format version,
     * or RECOVERY_CORRUPT if an expected record is missing or invalid
     * @throws IllegalArgumentException if the cursor or limit is invalid
     */
    JsonObject recordPage(int from, int limit) throws SQLException;

    record Turn(int half, String actor, int number) { }

    record TurnIndexEntry(int revision, Turn turn) { }

    record Keyframe(int revision, JsonObject state) { }
}
