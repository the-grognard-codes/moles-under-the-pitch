package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Offline, read-only audit of the sealed history. Run against a consistent database snapshot. */
public final class CompactHistoryAudit {
    private final Format4Json format = new Format4Json();

    /** Verify one completed match with a read-only account on the compact database. */
    public static void main(String[] args) throws SQLException {
        if (args.length != 3) throw new IllegalArgumentException("Usage: CompactHistoryAudit JDBC_URL DB_USER MATCH_ID");
        try (var db = DriverManager.getConnection(args[0], args[1], System.getenv("MUTP_AUDIT_DB_PASSWORD"))) {
            db.setReadOnly(true);
            db.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            db.setAutoCommit(false);
            new CompactHistoryAudit().verify(db, args[2]);
            db.commit();
            System.out.println("Verified match " + args[2]);
        }
    }

    /** @throws SQLException if the database is unavailable
     *  @throws IllegalArgumentException if the match is unfinished or the history fails verification */
    public void verify(Connection db, String id) throws SQLException {
        JsonObject seal;
        var codec = new BoundedJsonStorageCodec(BoundedJsonStorageCodec.PREPARED_ENCODED_LIMIT,
            BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT);
        try (var query = db.prepareStatement("SELECT document_json FROM ffb_prepared_matches WHERE match_id=? AND document_version=4")) {
            query.setString(1, id);
            try (var row = query.executeQuery()) {
                if (!row.next()) throw new MatchService.Failure("NOT_COMPLETED");
                var completed = new MatchJson().decode(codec.decode(row.getString(1)), 4);
                seal = JsonObject.readFrom(completed.completion.json());
                if (seal.getInt("formatVersion", -1) != 4 || !id.equals(completed.matchId)) throw corrupt();
            }
        }
        CompactRecordDigest chain = new CompactRecordDigest();
        String digest = CompactRecordDigest.SEED;
        int revision = 0;
        long at = -1;
        JsonObject view = new JsonObject().add("matchId", id);
        Map<String, JsonObject> players = new LinkedHashMap<>();
        try (var query = db.prepareStatement("SELECT revision,record_json,keyframe FROM compact_record WHERE match_id=? ORDER BY revision")) {
            query.setString(1, id);
            query.setFetchSize(1);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    byte[] bytes = rows.getBytes(2);
                    JsonObject record = format.readRecord(new String(bytes, StandardCharsets.UTF_8));
                    if (rows.getInt(1) != revision || record.getInt("revision", -1) != revision
                        || !id.equals(record.getString("matchId", null))) throw corrupt();
                    long nextTime = record.get("at").asLong();
                    if (nextTime < at) throw corrupt();
                    at = nextTime;
                    digest = chain.advance(digest, bytes);
                    view.set("revision", revision);
                    apply(view, players, record.get("patch").asObject());
                    byte[] frame = rows.getBytes(3);
                    if (revision % Format4Json.KEYFRAME_INTERVAL == 0) {
                        var rebuilt = new JsonObject().add("formatVersion", 4).add("view", view);
                        if (!Arrays.equals(frame, format.encode(format.validateKeyframe(rebuilt)).getBytes(StandardCharsets.UTF_8))) throw corrupt();
                    } else if (frame != null) throw corrupt();
                    revision++;
                }
            }
        }
        if (at != seal.getLong("completedAt", -1) || revision != seal.getInt("recordCount", -1) || !digest.equals(seal.getString("digest", null))
            || !"FULL_TIME".equals(format.validateView(view).getString("phase", null)) || !seal.get("homeScore").equals(view.get("homeScore"))
            || !seal.get("awayScore").equals(view.get("awayScore"))) throw corrupt();
    }

    private void apply(JsonObject view, Map<String, JsonObject> players, JsonObject patch) {
        for (var field : patch.get("sections").asObject()) view.set(field.getName(), field.getValue());
        for (var name : patch.get("removeSections").asArray()) view.remove(name.asString());
        for (var id : patch.get("removePlayers").asArray()) players.remove(id.asString());
        for (var value : patch.get("players").asArray()) {
            var player = value.asObject();
            players.put(player.get("id").asString(), player);
        }
        if (patch.get("playerOrder") instanceof JsonArray order) {
            Map<String, JsonObject> ordered = new LinkedHashMap<>();
            for (JsonValue id : order) {
                JsonObject player = players.get(id.asString());
                if (player == null || ordered.put(id.asString(), player) != null) throw corrupt();
            }
            if (ordered.size() != players.size()) throw corrupt();
            players.clear();
            players.putAll(ordered);
        }
        JsonArray roster = new JsonArray();
        players.values().forEach(roster::add);
        view.set("players", roster);
    }

    private MatchService.Failure corrupt() { return new MatchService.Failure("RECOVERY_CORRUPT"); }
}
