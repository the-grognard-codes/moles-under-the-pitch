package com.fumbbl.ffb.server.match;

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
    private final JdbcRecoveryRepository.Connections connections;
    private final String matchId;
    private final int total;
    private final Format4Json codec = new Format4Json();

    CompactMatchHistory(JdbcRecoveryRepository.Connections connections, String matchId, int total) {
        this.connections = connections;
        this.matchId = matchId;
        this.total = total;
    }

    @Override
    public MatchHistory.Keyframe keyframeAtOrBefore(int target) throws SQLException {
        if (target < 0 || target >= total) throw new IllegalArgumentException("Invalid seek revision");
        int revision = target - target % Format4Records.KEYFRAME_INTERVAL;
        try (Connection db = connections.open(); PreparedStatement query = db.prepareStatement(
            "SELECT IF(OCTET_LENGTH(keyframe)<=?,keyframe,NULL) FROM compact_record WHERE match_id=? AND revision=?")) {
            query.setInt(1, Format4Json.MAX_BYTES);
            query.setString(2, matchId);
            query.setInt(3, revision);
            try (ResultSet row = query.executeQuery()) {
                if (!row.next()) throw corrupt();
                JsonObject view = decode(row.getBytes(1), true).get("view").asObject();
                requireIdentity(view, revision);
                return new MatchHistory.Keyframe(revision, view);
            }
        }
    }

    @Override
    public JsonObject recordPage(int from, int limit) throws SQLException {
        if (from < 0 || from > total || limit < 1 || limit > 8)
            throw new IllegalArgumentException("Invalid record page");
        int count = Math.min(total - from, limit);
        JsonArray records = new JsonArray();
        try (Connection db = connections.open(); PreparedStatement query = db.prepareStatement(
            """
            SELECT sizes.revision, sizes.length,
                IF(sizes.length <= ? AND (sizes.revision = ? OR sizes.running_bytes <= ?), r.record_json, NULL)
            FROM (
                SELECT match_id, revision, OCTET_LENGTH(record_json) AS length,
                    SUM(OCTET_LENGTH(record_json)) OVER (ORDER BY revision) AS running_bytes
                FROM compact_record WHERE match_id=? AND revision>=? AND revision<?
            ) sizes STRAIGHT_JOIN compact_record r USING (match_id, revision)
            ORDER BY sizes.revision
            """)) {
            query.setInt(1, Format4Json.MAX_BYTES);
            query.setInt(2, from);
            query.setInt(3, PAGE_BYTES);
            query.setString(4, matchId);
            query.setInt(5, from);
            query.setInt(6, from + count);
            try (ResultSet rows = query.executeQuery()) {
                for (int offset = 0; offset < count; offset++) {
                    int revision = from + offset;
                    if (!rows.next() || rows.getInt(1) != revision) throw corrupt();
                    int length = rows.getInt(2);
                    if (length > Format4Json.MAX_BYTES) throw corrupt();
                    byte[] payload = rows.getBytes(3);
                    // Once the SQL byte budget is exhausted, still check the remaining revision numbers.
                    if (payload != null) {
                        JsonObject record = decode(payload, false);
                        requireIdentity(record, revision);
                        records.add(record);
                    }
                }
            }
        }
        return new JsonObject().add("formatVersion", 4).add("from", from)
            .add("next", from + records.size()).add("total", total).add("records", records);
    }

    private JsonObject decode(byte[] bytes, boolean keyframe) {
        if (bytes == null) throw corrupt();
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return keyframe ? codec.readKeyframe(json) : codec.readRecord(json);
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
