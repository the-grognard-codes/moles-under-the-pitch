package com.fumbbl.ffb.server.match;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Set;

/** Sampled by the single match writer, checked inside the seed transaction under the shared guard. */
record CompactMatchAdmission(long now, Set<String> unresolved, boolean mixed) {
    void reserve(Connection db) throws SQLException {
        try (var lock = db.prepareStatement("SELECT version FROM ffb_local_schema FOR UPDATE");
             var row = lock.executeQuery()) {
            if (!row.next()) throw new SQLException("Missing admission guard");
        }
        // A timed-out renewal can still commit after this read. Reserve each unknown ID exactly once.
        String exclude = unresolved.isEmpty() ? "" : " AND match_id NOT IN ("
            + String.join(",", Collections.nCopies(unresolved.size(), "?")) + ")";
        try (var count = db.prepareStatement("SELECT COUNT(*) FROM compact_state WHERE playable_until>?" + exclude)) {
            count.setLong(1, now);
            int index = 2;
            for (String id : unresolved) count.setString(index++, id);
            try (var row = count.executeQuery()) {
                if (!row.next()) throw new SQLException("Missing admission count");
                if (row.getLong(1) + unresolved.size() + legacyCount(db) >= JdbcRecoveryRepository.MAX_RETAINED_RECORDS)
                    throw new MatchService.Failure("RETENTION_LIMIT");
            }
        }
    }

    private long legacyCount(Connection db) throws SQLException {
        if (!mixed) return 0;
        // Before the summary backfill, a missing projection conservatively retains its slot.
        try (var query = db.prepareStatement("SELECT COUNT(*) FROM ffb_match_recovery r LEFT JOIN ffb_recovery_summary s "
            + "ON r.matchid=s.match_id AND r.generation=s.generation WHERE s.match_id IS NULL OR s.playable_until>?")) {
            query.setLong(1, now);
            try (var rows = query.executeQuery()) {
                rows.next();
                return rows.getLong(1);
            }
        } catch (SQLException unavailable) {
            if (unavailable.getErrorCode() != 1146) throw unavailable;
            try (var query = db.createStatement(); var rows = query.executeQuery("SELECT COUNT(*) FROM ffb_match_recovery")) {
                rows.next();
                return rows.getLong(1);
            }
        }
    }
}
