package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.db.JdbcConnections.CommitNotStarted;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/** Test-activated format-4 persistence. No production schema or activation selects this store. */
final class CompactMatchStore {
    static final int RECEIPT_LIMIT = 64 * 1024;
    // Snapshot, record, keyframe and private receipt, including its indexed identity.
    static final long RESERVATION_BYTES = CompletedMatch.MAX_BYTES + 2L * Format4Json.MAX_BYTES + RECEIPT_LIMIT;
    private final JdbcRecoveryRepository.Connections connections;
    private final CompactMatchChat chat;
    private final JsonDigest hash = new JsonDigest();

    private final LongSupplier availableBytes;
    private long reservedBytes;

    CompactMatchStore(JdbcRecoveryRepository.Connections connections, LongSupplier availableBytes) {
        this.availableBytes = availableBytes;
        this.connections = connections;
        this.chat = new CompactMatchChat(connections);
    }

    CompactMatchChat chat() { return chat; }

    /** A shared store can have several engine workers preparing candidates at the same time. */
    synchronized Reservation reserve() {
        long available = availableBytes.getAsLong();
        if (available < reservedBytes || available - reservedBytes < RESERVATION_BYTES)
            throw new MatchService.Failure("STORAGE_UNAVAILABLE");
        reservedBytes += RESERVATION_BYTES;
        return new Reservation();
    }

    final class Reservation implements AutoCloseable {
        private boolean closed;
        @Override public void close() {
            synchronized (CompactMatchStore.this) {
                if (!closed) reservedBytes -= RESERVATION_BYTES;
                closed = true;
            }
        }
    }

    record Receipt(String actor, String requestId, String fingerprint, int revision, String code, String errors) { }
    record State(long generation, int revision, String snapshot, long snapshotBytes, Receipt receipt) { }

    CompactMatchWrite.Result commit(String id, long expected, SetupSession session, Receipt receipt, Runnable release) {
        return commit(id, expected, session, receipt, bytes -> {}, release);
    }

    CompactMatchWrite.Result commit(String id, long expected, SetupSession session, Receipt receipt, LongConsumer admit, Runnable release) {
        CompactMatchWrite.History previous = session.compactHistory();
        CompactMatchWrite.Capture capture = session.compactCapture();
        String digest = previous == null ? "0".repeat(64) : previous.digest();
        if (capture != null) digest = advanceDigest(digest, capture.record());
        CompactMatchWrite.Result result = null;
        try (Connection db = connections.open()) {
            // This is a watermark for the snapshot. A chat can commit after the read, before the CAS.
            int chatCount = expected == 0 ? 0 : chat.watermark(db, id);
            var boundary = new CompactMatchWrite.History(session.revision() + 1, chatCount, digest);
            result = session.writeCompactSnapshot(boundary, candidate -> {
                admit.accept(new Utf8Size().bytes(candidate.snapshot()));
                return write(db, id, expected, candidate, boundary, receipt, session.rowSummary(), session.computerWorkUntil(), session.isComplete());
            }, release);
            return result;
        } catch (SQLException failure) {
            if (result != null) return result;
            session.discardCompact(release);
            return CompactMatchWrite.Result.FAILED;
        }
    }

    private CompactMatchWrite.Result write(Connection db, String id, long expected, CompactMatchWrite candidate,
        CompactMatchWrite.History history, Receipt receipt, MatchRowSummary summary, long workUntil, boolean terminal) {
        boolean committing = false;
        try {
            db.setAutoCommit(false);
            try {
                int revision = history.recordCount() - 1;
                long generation = Math.incrementExact(expected);
                String checksum = checksum(id, generation, revision, history.digest(), candidate.snapshot());
                if (receipt != null) {
                    long receiptBytes = new Utf8Size().bytes(id + receipt.actor() + receipt.requestId() + receipt.fingerprint()
                        + receipt.code() + (receipt.errors() == null ? "" : receipt.errors())) + Integer.BYTES;
                    if (receipt.revision() != revision || receiptBytes > RECEIPT_LIMIT)
                        throw new IllegalArgumentException("Invalid receipt boundary");
                }
                int priorRevision = candidate.capture() == null ? revision : revision - 1;
                MatchTurnIndex turns = new MatchTurnIndex();
                if (expected != 0) {
                    String priorSummary;
                    try (PreparedStatement query = db.prepareStatement(
                        "SELECT CASE WHEN OCTET_LENGTH(summary)<=4096 THEN summary END FROM compact_state "
                            + "WHERE match_id=? AND storage_version=4 AND generation=? AND revision=?")) {
                        query.setString(1, id);
                        query.setLong(2, expected);
                        query.setInt(3, priorRevision);
                        try (ResultSet row = query.executeQuery()) {
                            if (!row.next()) { db.rollback(); return CompactMatchWrite.Result.CONFLICT; }
                            priorSummary = row.getString(1);
                        }
                    }
                    turns = turnIndex(db, id, JsonObject.readFrom(priorSummary), priorRevision);
                }
                if (candidate.capture() != null) turns.add(candidate.capture().turn());
                String indexedSummary = summary.json().add("turns", turns.json()).toString();
                if (expected == 0) {
                    if (revision != 0 || candidate.capture() == null) throw new IllegalArgumentException("Invalid seed");
                    execute(db, "INSERT INTO compact_state(match_id,storage_version,generation,revision,snapshot,checksum,digest,summary,"
                        + "computer_work_until,terminal,playable_until) VALUES (?,4,?,?,?,?,?,?,?,?,?)",
                        id, generation, revision, bytes(candidate.snapshot()), checksum, history.digest(), indexedSummary, workUntil, terminal, summary.playableUntil());
                } else {
                    if (execute(db, "UPDATE compact_state SET generation=?,revision=?,snapshot=?,checksum=?,digest=?,summary=?,computer_work_until=?,terminal=?,playable_until=? "
                        + "WHERE match_id=? AND storage_version=4 AND generation=? AND revision=?",
                        generation, revision, bytes(candidate.snapshot()), checksum, history.digest(), indexedSummary, workUntil, terminal, summary.playableUntil(), id, expected, priorRevision) != 1) {
                        db.rollback();
                        return CompactMatchWrite.Result.CONFLICT;
                    }
                }
                if (candidate.capture() != null) {
                    var item = candidate.capture();
                    execute(db, "INSERT INTO compact_record VALUES (?,?,?,?,?)",
                        id, revision, generation, bytes(item.record()), bytes(item.keyframe()));
                }
                if (receipt != null) execute(db, "INSERT INTO compact_receipt VALUES (?,?,?,?,?,?,?)",
                    id, receipt.actor(), receipt.requestId(), receipt.fingerprint(), revision, receipt.code(), bytes(receipt.errors()));
                committing = true;
                db.commit();
                return CompactMatchWrite.Result.DURABLE;
            } catch (SQLException | RuntimeException error) {
                if (!committing || error instanceof CommitNotStarted) {
                    try { db.rollback(); }
                    catch (SQLException rollbackFailure) { error.addSuppressed(rollbackFailure); }
                }
                throw error;
            }
        } catch (SQLException failure) {
            return committing && !(failure instanceof CommitNotStarted) ? CompactMatchWrite.Result.UNKNOWN : CompactMatchWrite.Result.FAILED;
        }
    }

    boolean contains(String id) throws SQLException {
        try (var db = connections.open(); var query = db.prepareStatement("SELECT 1 FROM compact_state WHERE match_id=?")) {
            query.setString(1, id);
            try (var row = query.executeQuery()) { return row.next(); }
        }
    }

    Map<String, MatchRowSummary.Stored> summaries(List<String> ids, LobbyReadBudget budget) throws SQLException {
        if (ids.isEmpty()) return Map.of();
        try (var db = connections.open()) {
            return new MatchRowSummaryReader().read(db, true, ids, budget);
        }
    }

    private String advanceDigest(String prior, String record) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(HexFormat.of().parseHex(prior));
            return HexFormat.of().formatHex(digest.digest(bytes(record)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private byte[] bytes(String value) {
        return value == null ? null : value.getBytes(StandardCharsets.UTF_8);
    }

    private String checksum(String id, long generation, int revision, String digest, String snapshot) {
        return hash.sha256(id + "\n" + generation + "\n" + revision + "\n" + digest + "\n" + snapshot);
    }

    private int execute(Connection db, String sql, Object... values) throws SQLException {
        try (PreparedStatement query = db.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++) query.setObject(index + 1, values[index]);
            return query.executeUpdate();
        }
    }

    /** Capture the high-water mark without loading the private restore snapshot. */
    MatchRecordHistory openHistory(String id) throws SQLException {
        try (Connection db = connections.open();
             PreparedStatement query = db.prepareStatement("SELECT storage_version,revision FROM compact_state WHERE match_id=?")) {
            query.setString(1, id);
            try (ResultSet row = query.executeQuery()) {
                if (!row.next()) return null;
                int revision = row.getInt(2);
                if (row.getInt(1) != 4 || revision < 0 || revision == Integer.MAX_VALUE)
                    throw new MatchService.Failure("RECOVERY_CORRUPT");
                return new CompactMatchHistory(connections, id, revision + 1);
            }
        }
    }

    /** Participant result facts from the sealed boundary, without opening the recovery snapshot. */
    ResultSummary resultSummary(String id) throws SQLException {
        try (Connection db = connections.open(); PreparedStatement query = db.prepareStatement(
            "SELECT storage_version,revision,terminal,CASE WHEN OCTET_LENGTH(summary)<=4096 THEN summary END FROM compact_state WHERE match_id=?")) {
            query.setString(1, id);
            try (ResultSet row = query.executeQuery()) {
                if (!row.next()) return null;
                int revision = row.getInt(2);
                if (row.getInt(1) != 4 || revision < 0 || revision == Integer.MAX_VALUE || row.getString(4) == null)
                    throw new MatchService.Failure("RECOVERY_CORRUPT");
                if (!row.getBoolean(3)) throw new MatchService.Failure("NOT_COMPLETED");
                try {
                    JsonObject summary = JsonObject.readFrom(row.getString(4));
                    JsonObject board = summary.get("board") == null ? summary : summary.get("board").asObject();
                    int home = board.get("homeScore").asInt(), away = board.get("awayScore").asInt();
                    if (!"FULL_TIME".equals(board.getString("phase", null)) || home < 0 || home > 100 || away < 0 || away > 100)
                        throw new IllegalArgumentException("Invalid terminal summary");
                    return new ResultSummary(revision, home, away, turnIndex(db, id, summary, revision).json());
                } catch (RuntimeException failure) {
                    throw new MatchService.Failure("RECOVERY_CORRUPT");
                }
            }
        }
    }

    private MatchTurnIndex turnIndex(Connection db, String id, JsonObject summary, int revision) throws SQLException {
        MatchTurnIndex index = new MatchTurnIndex();
        if (summary.get("turns") != null) {
            index.read(summary.get("turns").asArray(), revision);
            return index;
        }
        // Older format-4 summaries lack the index. Read only the changing turn facts
        // through the captured boundary. The next successful write stores the index.
        try (PreparedStatement query = db.prepareStatement("SELECT revision, JSON_VALUE(record_json,'$.actor.side'), "
            + "JSON_VALUE(record_json,'$.patch.sections.phase'), JSON_VALUE(record_json,'$.patch.sections.half'), "
            + "JSON_VALUE(record_json,'$.patch.sections.homeTurn'), JSON_VALUE(record_json,'$.patch.sections.awayTurn') "
            + "FROM compact_record WHERE match_id=? AND revision<=? ORDER BY revision")) {
            query.setString(1, id);
            query.setInt(2, revision);
            query.setFetchSize(128);
            try (ResultSet rows = query.executeQuery()) {
                JsonObject board = new JsonObject();
                int expected = 0;
                String[] fields = {"phase", "half", "homeTurn", "awayTurn"};
                while (rows.next()) {
                    if (rows.getInt(1) != expected) throw new MatchService.Failure("RECOVERY_CORRUPT");
                    board.set("revision", expected++);
                    for (int field = 0; field < fields.length; field++) {
                        String value = rows.getString(field + 3);
                        if (value == null) continue;
                        if (field == 0) board.set(fields[field], value);
                        else board.set(fields[field], Integer.parseInt(value));
                    }
                    index.add(index.entry(board, rows.getString(2)));
                }
                if (expected != revision + 1) throw new MatchService.Failure("RECOVERY_CORRUPT");
            }
        }
        return index;
    }

    record ResultSummary(int revision, int home, int away, JsonArray turns) { }

    Receipt receipt(String id, String actor, String requestId) throws SQLException {
        try (Connection db = connections.open()) {
            return receipt(db, id, actor, requestId);
        }
    }

    private Receipt receipt(Connection db, String id, String actor, String requestId) throws SQLException {
        if (actor == null) return null;
        try (PreparedStatement query = db.prepareStatement("SELECT fingerprint,revision,code,errors FROM compact_receipt "
            + "WHERE match_id=? AND actor=? AND request_id=?")) {
            query.setString(1, id);
            query.setString(2, actor);
            query.setString(3, requestId);
            try (ResultSet row = query.executeQuery()) {
                return row.next() ? new Receipt(actor, requestId, row.getString(1), row.getInt(2), row.getString(3), row.getString(4)) : null;
            }
        }
    }

    /** A lock timeout propagates to the worker, which must keep the outcome unknown. */
    State load(String id, String actor, String requestId) throws SQLException {
        return load(id, actor, requestId, bytes -> {});
    }

    State load(String id, String actor, String requestId, LongConsumer admit) throws SQLException {
        try (Connection db = connections.open()) {
            db.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            db.setAutoCommit(false);
            try (PreparedStatement query = db.prepareStatement("SELECT generation,revision,IF(OCTET_LENGTH(snapshot)<=?,snapshot,NULL),checksum,digest,storage_version,OCTET_LENGTH(snapshot) "
                + "FROM compact_state WHERE match_id=? FOR UPDATE WAIT 1")) {
                query.setInt(1, CompletedMatch.MAX_BYTES);
                query.setString(2, id);
                try (ResultSet row = query.executeQuery()) {
                    if (!row.next()) { db.rollback(); return null; }
                    long generation = row.getLong(1);
                    int revision = row.getInt(2);
                    long size = row.getLong(7);
                    if (size > CompletedMatch.MAX_BYTES) throw new RecoveryRepository.CorruptRecord(id, generation);
                    admit.accept(size);
                    byte[] stored = row.getBytes(3);
                    if (stored == null) throw new RecoveryRepository.CorruptRecord(id, generation);
                    String snapshot = new String(stored, StandardCharsets.UTF_8);
                    String digest = row.getString(5);
                    if (row.getInt(6) != 4 || revision < 0 || generation <= revision
                        || !checksum(id, generation, revision, digest, snapshot).equals(row.getString(4)))
                        throw new RecoveryRepository.CorruptRecord(id, generation);
                    JsonObject data = new MatchJson().parse(snapshot, CompletedMatch.MAX_BYTES, 96);
                    if (!id.equals(data.getString("matchId", null)) || revision != data.getInt("revision", -1)
                        || !digest.equals(data.get("historyBoundary").asObject().getString("digest", null)))
                        throw new RecoveryRepository.CorruptRecord(id, generation);
                    validateTail(db, id, revision, generation);
                    State state = new State(generation, revision, snapshot, size, receipt(db, id, actor, requestId));
                    db.commit();
                    return state;
                }
            } catch (SQLException | RuntimeException error) {
                db.rollback();
                throw error;
            }
        }
    }

    private void validateTail(Connection db, String id, int revision, long generation) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT revision,generation FROM compact_record "
            + "WHERE match_id=? AND revision>=? ORDER BY revision DESC LIMIT 32")) {
            query.setString(1, id);
            query.setInt(2, Math.max(0, revision - 31));
            try (ResultSet rows = query.executeQuery()) {
                long upperGeneration = generation;
                for (int offset = 0; offset < 32 && offset <= revision; offset++) {
                    if (!rows.next() || rows.getInt(1) != revision - offset
                        || rows.getLong(2) > upperGeneration || rows.getLong(2) <= revision - offset)
                        throw new RecoveryRepository.CorruptRecord(id, generation);
                    upperGeneration = rows.getLong(2) - 1;
                }
            }
        }
    }
}
