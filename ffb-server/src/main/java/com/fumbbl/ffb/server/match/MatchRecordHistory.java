package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

import java.sql.SQLException;

/** Public range operations shared by completed artifacts and the compact match store. */
public interface MatchRecordHistory {
    /**
     * Returns the closest keyframe at or before a valid target revision.
     * @throws MatchService.Failure with RECOVERY_CORRUPT if the expected compact keyframe is missing or invalid
     * @throws IllegalArgumentException if the revision is outside the history
     */
    MatchHistory.Keyframe keyframeAtOrBefore(int revision) throws SQLException;

    /**
     * Contiguous record page starting at {@code from}, capped at 8 records and 512 KiB of record payload.
     * A larger format-4 record travels alone so the cursor can always advance.
     * The end cursor is valid and returns an empty page.
     * @throws MatchService.Failure with REPLAY_UNSUPPORTED for event-only artifacts, or RECOVERY_CORRUPT if an
     * expected compact record is missing or invalid
     * @throws IllegalArgumentException if the cursor or limit is invalid
     */
    JsonObject recordPage(int from, int limit) throws SQLException;
}
