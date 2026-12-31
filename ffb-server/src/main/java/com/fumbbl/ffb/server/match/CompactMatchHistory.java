package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.match.worker.WorkerTask;
import com.fumbbl.ffb.server.match.worker.WorkerTiming.Phase;
import com.fumbbl.ffb.server.match.worker.WorkerTiming.Scope;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Immutable records indexed by (match_id, revision), read up to the boundary captured on open. */
final class CompactMatchHistory implements MatchRecordHistory {
    private static final int PAGE_BYTES = 512 * 1024;
    private final JdbcMatchRepository.Connections connections;
    private final String matchId;
    private final int total;

    private final Format4Json codec = new Format4Json();

    CompactMatchHistory(JdbcMatchRepository.Connections connections, String matchId, int total) {
        this.connections = connections;
        this.matchId = matchId;
        this.total = total;
    }

    @Override
    public MatchRecordHistory.Keyframe keyframeAtOrBefore(int target) throws SQLException {
        if (target < 0 || target >= total) throw new IllegalArgumentException("Invalid seek revision");
        int revision = target - target % Format4Json.KEYFRAME_INTERVAL;
        try (Connection db = openConnection(); PreparedStatement query = db.prepareStatement(
            "SELECT CASE WHEN OCTET_LENGTH(keyframe)<=? THEN keyframe END FROM compact_record WHERE match_id=? AND revision=?")) {
            query.setInt(1, Format4Json.MAX_BYTES);
            query.setString(2, matchId);
            query.setInt(3, revision);
            try (Scope read = WorkerTask.timing().span(Phase.DB_READ); ResultSet row = query.executeQuery()) {
                if (!row.next()) throw corrupt();
                JsonObject view = decode(row.getBytes(1), true).get("view").asObject();
                requireIdentity(view, revision);
                return new MatchRecordHistory.Keyframe(revision, view);
            }
        }
    }

    @Override
    public JsonObject recordPage(int from, int limit) throws SQLException {
        if (from < 0 || from > total || limit < 1 || limit > 8)
            throw new IllegalArgumentException("Invalid record page");
        int count = Math.min(total - from, limit);
        JsonArray records = new JsonArray();
        if (count > 0) {
            try (Connection db = openConnection()) {
                int end = payloadEnd(db, from, from + count);
                try (PreparedStatement query = range(db, "record_json", from, end);
                     Scope read = WorkerTask.timing().span(Phase.DB_READ); ResultSet rows = query.executeQuery()) {
                    for (int revision = from; revision < end; revision++) {
                        if (!rows.next() || rows.getInt(1) != revision) throw corrupt();
                        JsonObject record = decode(rows.getBytes(2), false);
                        requireIdentity(record, revision);
                        records.add(record);
                    }
                }
            }
        }
        return new JsonObject().add("formatVersion", MatchRecordHistory.VERSION).add("from", from)
            .add("next", from + records.size()).add("total", total).add("records", records);
    }

    // Check every expected revision, including those deferred to the next page.
    private int payloadEnd(Connection db, int from, int end) throws SQLException {
        int bytes = 0;
        int next = from;
        try (PreparedStatement query = range(db, "OCTET_LENGTH(record_json)", from, end);
             Scope read = WorkerTask.timing().span(Phase.DB_READ); ResultSet rows = query.executeQuery()) {
            for (int revision = from; revision < end; revision++) {
                if (!rows.next() || rows.getInt(1) != revision) throw corrupt();
                long length = rows.getLong(2);
                if (length <= 0 || length > Format4Json.MAX_BYTES) throw corrupt();
                bytes += (int) length;
                if (revision == from || bytes <= PAGE_BYTES) next = revision + 1;
            }
        }
        return next;
    }

    private Connection openConnection() throws SQLException {
        try (Scope connect = WorkerTask.timing().span(Phase.DB_CONNECT)) {
            return connections.open();
        }
    }

    private PreparedStatement range(Connection db, String column, int from, int end) throws SQLException {
        PreparedStatement query = db.prepareStatement("SELECT revision," + column
            + " FROM compact_record WHERE match_id=? AND revision>=? AND revision<? ORDER BY revision");
        query.setString(1, matchId);
        query.setInt(2, from);
        query.setInt(3, end);
        return query;
    }

    private JsonObject decode(byte[] bytes, boolean keyframe) {
        if (bytes == null) throw corrupt();
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return keyframe ? codec.readKeyframe(json) : codec.readRecord(json);
        } catch (MatchService.Failure failure) {
            throw failure;
        } catch (CharacterCodingException | IllegalArgumentException invalid) {
            throw corrupt();
        }
    }

    private void requireIdentity(JsonObject value, int revision) {
        if (!matchId.equals(value.getString("matchId", null)) || revision != value.getInt("revision", -1))
            throw corrupt();
    }

    private MatchService.Failure corrupt() {
        return new MatchService.Failure("RECOVERY_CORRUPT");
    }
}
