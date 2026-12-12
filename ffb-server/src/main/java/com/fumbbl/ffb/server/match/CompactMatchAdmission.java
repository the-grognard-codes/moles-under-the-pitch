package com.fumbbl.ffb.server.match;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Set;

/** Sampled by the single match writer, checked inside the seed transaction under the shared guard. */
record CompactMatchAdmission(long now, Set<String> unresolved) {
    private static final int MAX_PLAYABLE_MATCHES = 1024;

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
                if (row.getLong(1) + unresolved.size() >= MAX_PLAYABLE_MATCHES)
                    throw new MatchService.Failure("RETENTION_LIMIT");
            }
        }
    }

}
