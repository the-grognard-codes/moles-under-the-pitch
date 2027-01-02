package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.db.JdbcConnections.CommitNotStarted;
import com.fumbbl.ffb.server.match.worker.MatchTurnIndex;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/** Format-4 match persistence. */
final class CompactMatchStore implements MatchRecovery {
    static final int RECEIPT_LIMIT = 64 * 1024;
    // Snapshot, record, keyframe and private receipt, including its indexed identity.
    static final long RESERVATION_BYTES = CompactMatchWrite.SNAPSHOT_LIMIT + 2L * Format4Json.MAX_BYTES + RECEIPT_LIMIT;
    private final JdbcMatchRepository.Connections connections;
    private final CompactMatchChat chat;
    private final JsonDigest hash = new JsonDigest();


    private final LongSupplier availableBytes;
    private long reservedBytes;

    CompactMatchStore(JdbcMatchRepository.Connections connections, LongSupplier availableBytes) {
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

    record Receipt(String actor, String requestId, String fingerprint, int revision, String code, String errors) implements MatchRecovery.Receipt { }
    record State(long generation, int revision, String snapshot, long snapshotBytes, Receipt receipt,
        List<MatchRecordHistory.TurnIndexEntry> turns, boolean incompatible, boolean terminal, long playableUntil, String digest) implements MatchRecovery.Checkpoint {
        @Override public JsonObject payload() {
            return new MatchJson().parse(snapshot, CompactMatchWrite.SNAPSHOT_LIMIT, 96);
        }
    }

    @Override public void verifyResident(MatchDocument document, MatchRulesResolver resolver, long generation, int expected, long now)
        throws SQLException {
        // Chat may hold the state row. The final generation CAS protects this read-only check.
        State state = load(document.matchId, null, null, bytes -> {}, false);
        if (state == null) throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
        if (state.generation() != generation) throw new MatchService.Failure("RECOVERY_CONFLICT");
        state.requireOpen(expected, now);
        try {
            new CompactRetainedConcession(state, document, resolver).requireUnexpired(now);
        } catch (MatchService.Failure failure) {
            throw failure;
        } catch (RuntimeException damaged) {
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        }
        verifyBaseline(document.matchId, state);
    }

    @Override public void verifyBaseline(String id, Checkpoint state) throws SQLException {
        try (var db = openConnection()) {
            var actual = new CompactHistoryAudit().verifyRecords(db, id, state.revision() + 1, state.digest());
            var saved = state.payload();
            var codec = new Format4Json();
            if (actual.at() != saved.get("lastRecordTime").asLong()
                || !codec.encode(actual.view()).equals(codec.encode(saved.get("recordedView").asObject())))
                throw new MatchService.Failure("RECOVERY_CORRUPT");
        } catch (MatchService.Failure failure) {
            throw Contract.RECORD.rejected(failure);
        } catch (RuntimeException damaged) {
            throw Contract.RECORD.rejected(new MatchService.Failure("RECOVERY_CORRUPT"));
        }
    }

    CompactMatchWrite.Result commit(String id, long expected, SetupSession session, Receipt receipt, Runnable release) {
        return commit(id, expected, session, receipt, bytes -> {}, release, new CompactMatchAdmission(System.currentTimeMillis(), Set.of()));
    }

    CompactMatchWrite.Result commit(String id, long expected, SetupSession session, Receipt receipt, LongConsumer admit, Runnable release, CompactMatchAdmission admission) {
        CompactMatchWrite.History previous = session.compactHistory();
        CompactMatchWrite.Capture capture = session.compactCapture();
        String digest = previous == null ? CompactRecordDigest.SEED : previous.digest();
        if (capture != null) digest = new CompactRecordDigest().advance(digest, bytes(capture.record()));
        CompactMatchWrite.Result result = null;
        try (Connection db = openConnection()) {
            // This is a watermark for the snapshot. A chat can commit after the read, before the CAS.
            int chatCount = 0;
            if (expected != 0) {
                try (Scope read = WorkerTask.timing().span(Phase.DB_READ)) {
                    chatCount = chat.watermark(db, id);
                }
            }
            var boundary = new CompactMatchWrite.History(session.revision() + 1, chatCount, digest);
            result = session.writeCompactSnapshot(boundary, candidate -> {
                admit.accept(new Utf8Size().bytes(candidate.snapshot()));
                return write(db, id, expected, candidate, boundary, receipt, session.rowSummary(), session.compactTurnSummary(),
                    session.computerWorkUntil(), session.isComplete(), admission, session.provenance());
            }, release);
            if (WorkerTask.timing().measuringSoak() && result == CompactMatchWrite.Result.DURABLE && capture != null)
                WorkerTask.timing().soakCommitted(capture.revision(), capture.keyframe() != null);
            return result;
        } catch (SQLException failure) {
            if (result != null) return result;
            session.discardCompact(release);
            return CompactMatchWrite.Result.FAILED;
        }
    }

    CompactMatchWrite.Result concedeRetained(String id, State prior, CompactRetainedConcession concession,
        CompactMatchWrite.Capture capture, Receipt receipt, int watermark, LongConsumer admit) throws SQLException {
        String digest = new CompactRecordDigest().advance(prior.digest(), bytes(capture.record()));
        var boundary = new CompactMatchWrite.History(capture.revision() + 1, watermark, digest);
        var candidate = new CompactMatchWrite(concession.snapshot(boundary), capture);
        admit.accept(new Utf8Size().bytes(candidate.snapshot()));
        var turns = new MatchTurnIndex();
        prior.turns().forEach(turns::add);
        CompactMatchWrite.Result result = null;
        try (Connection db = openConnection()) {
            result = write(db, id, prior.generation(), candidate, boundary, receipt, concession.summary(), turns.json(),
                0, true, null, concession.provenance());
            return result;
        } catch (SQLException failure) {
            if (result != null) return result;
            throw failure;
        }
    }

    private CompactMatchWrite.Result write(Connection db, String id, long expected, CompactMatchWrite candidate,
        CompactMatchWrite.History history, Receipt receipt, MatchRowSummary summary, JsonArray turns, long workUntil, boolean terminal, CompactMatchAdmission admission,
        MatchProvenance provenance) {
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
                String indexedSummary = summary.json().add("turns", turns).toString();
                if (expected == 0) {
                    if (revision != 0 || candidate.capture() == null) throw new IllegalArgumentException("Invalid seed");
                    admission.reserve(db);
                    execute(db, "INSERT INTO compact_state(match_id,storage_version,generation,revision,snapshot,checksum,digest,summary,"
                        + "computer_work_until,terminal,playable_until) VALUES (?,4,?,?,?,?,?,?,?,?,?)",
                        id, generation, revision, bytes(candidate.snapshot()), checksum, history.digest(), indexedSummary, workUntil, terminal, summary.playableUntil());
                } else {
                    if (execute(db, "UPDATE compact_state SET generation=?,revision=?,snapshot=?,checksum=?,digest=?,summary=?,computer_work_until=?,terminal=?,playable_until=? "
                        + "WHERE match_id=? AND storage_version=4 AND generation=? AND revision=? AND terminal=FALSE",
                        generation, revision, bytes(candidate.snapshot()), checksum, history.digest(), indexedSummary, workUntil, terminal, summary.playableUntil(), id, expected, priorRevision) != 1) {
                        rollback(db);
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
                if (terminal) {
                    boolean sealed;
                    try (Scope write = WorkerTask.timing().span(Phase.DB_WRITE)) {
                        sealed = sealPreparation(db, id, summary, history, candidate.capture(), provenance);
                    }
                    if (!sealed) {
                        rollback(db);
                        return CompactMatchWrite.Result.CONFLICT;
                    }
                }
                committing = true;
                commit(db);
                return CompactMatchWrite.Result.DURABLE;
            } catch (SQLException | RuntimeException error) {
                if (!committing || error instanceof CommitNotStarted) {
                    try { rollback(db); }
                    catch (SQLException rollbackFailure) { error.addSuppressed(rollbackFailure); }
                }
                throw error;
            }
        } catch (SQLException failure) {
            return committing && !(failure instanceof CommitNotStarted) ? CompactMatchWrite.Result.UNKNOWN : CompactMatchWrite.Result.FAILED;
        }
    }

    private boolean sealPreparation(Connection db, String id, MatchRowSummary summary, CompactMatchWrite.History history, CompactMatchWrite.Capture capture,
        MatchProvenance provenance) throws SQLException {
        var codec = new BoundedJsonStorageCodec(BoundedJsonStorageCodec.PREPARED_ENCODED_LIMIT,
            BoundedJsonStorageCodec.PREPARED_DECODED_LIMIT);
        var json = new MatchJson();
        try (var query = db.prepareStatement("SELECT document_json FROM ffb_prepared_matches "
            + "WHERE match_id=? AND document_version=3 FOR UPDATE")) {
            query.setString(1, id);
            try (var row = query.executeQuery()) {
                if (!row.next()) return false;
                MatchDocument active = json.decode(codec.decode(row.getString(1)), 3);
                var seal = provenance.write(new JsonObject().add("formatVersion", CompletedMatch.SEAL_VERSION)).add("matchId", id)
                    .add("finalRevision", summary.revision()).add("recordCount", history.recordCount())
                    .add("digest", history.digest()).add("completedAt", JsonObject.readFrom(capture.record()).get("at"))
                    .add("homeScore", summary.board().get("homeScore"))
                    .add("awayScore", summary.board().get("awayScore"));
                var result = active.completed(new CompletedMatch(seal, active));
                return execute(db, "UPDATE ffb_prepared_matches SET document_version=4, document_json=? "
                    + "WHERE match_id=? AND document_version=3", codec.encode(json.encodeText(result)), id) == 1;
            }
        }
    }

    boolean contains(String id) throws SQLException {
        try (var db = openConnection(); var query = db.prepareStatement("SELECT storage_version FROM compact_state WHERE match_id=?")) {
            query.setString(1, id);
            try (var row = query.executeQuery()) {
                if (!row.next()) return false;
                requireSupported(row.getInt(1));
                return true;
            }
        }
    }

    private void requireSupported(int storageVersion) {
        if (storageVersion != 4) throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
    }

    Map<String, MatchRowSummary.Stored> summaries(List<String> ids, LobbyReadBudget budget) throws SQLException {
        if (ids.isEmpty()) return Map.of();
        try (var db = openConnection()) {
            try (Scope read = WorkerTask.timing().span(Phase.DB_READ)) {
                return new MatchRowSummaryReader().read(db, ids, budget);
            }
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
            try (Scope write = WorkerTask.timing().span(Phase.DB_WRITE)) {
                return query.executeUpdate();
            }
        }
    }

    private Connection openConnection() throws SQLException {
        try (Scope connect = WorkerTask.timing().span(Phase.DB_CONNECT)) {
            return connections.open();
        }
    }

    private void commit(Connection db) throws SQLException {
        try (Scope commit = WorkerTask.timing().span(Phase.DB_COMMIT)) {
            db.commit();
        }
    }

    private void rollback(Connection db) throws SQLException {
        try (Scope rollback = WorkerTask.timing().span(Phase.DB_ROLLBACK)) {
            db.rollback();
        }
    }

    /** Capture the high-water mark without loading the private restore snapshot. */
    MatchRecordHistory openHistory(String id) throws SQLException {
        try (Connection db = openConnection();
             PreparedStatement query = db.prepareStatement("SELECT storage_version,revision FROM compact_state WHERE match_id=?")) {
            query.setString(1, id);
            try (Scope read = WorkerTask.timing().span(Phase.DB_READ); ResultSet row = query.executeQuery()) {
                if (!row.next()) return null;
                int revision = row.getInt(2);
                requireSupported(row.getInt(1));
                if (revision < 0 || revision == Integer.MAX_VALUE)
                    throw new MatchService.Failure("RECOVERY_CORRUPT");
                return new CompactMatchHistory(connections, id, revision + 1);
            }
        }
    }

    /** Participant result facts from the sealed boundary, without opening the recovery snapshot. */
    ResultSummary resultSummary(String id) throws SQLException {
        try (Connection db = openConnection(); PreparedStatement query = db.prepareStatement(
            "SELECT storage_version,revision,terminal,CASE WHEN OCTET_LENGTH(summary)<=4096 THEN summary END,digest FROM compact_state WHERE match_id=?")) {
            query.setString(1, id);
            try (Scope read = WorkerTask.timing().span(Phase.DB_READ); ResultSet row = query.executeQuery()) {
                if (!row.next()) return null;
                int revision = row.getInt(2);
                requireSupported(row.getInt(1));
                if (revision < 0 || revision == Integer.MAX_VALUE || row.getString(4) == null)
                    throw new MatchService.Failure("RECOVERY_CORRUPT");
                if (!row.getBoolean(3)) throw new MatchService.Failure("NOT_COMPLETED");
                try {
                    JsonObject summary = new MatchJson().parse(row.getString(4), 4096, 16);
                    if (!id.equals(summary.get("matchId").asString()) || revision != summary.get("revision").asInt()
                        || !summary.get("terminal").asBoolean() || summary.get("failed").asBoolean())
                        throw new IllegalArgumentException("Invalid terminal boundary");
                    JsonObject board = summary.get("board").asObject();
                    int home = board.get("homeScore").asInt(), away = board.get("awayScore").asInt();
                    if (!"FULL_TIME".equals(board.getString("phase", null)) || home < 0 || home > 100 || away < 0 || away > 100)
                        throw new IllegalArgumentException("Invalid terminal summary");
                    JsonArray turns;
                    try { turns = turnIndex(summary, id, revision).json(); }
                    catch (RuntimeException malformed) { turns = null; } // Metadata has no dependency on navigation.
                    return new ResultSummary(revision, home, away, turns, row.getString(5));
                } catch (RuntimeException failure) {
                    throw new MatchService.Failure("RECOVERY_CORRUPT");
                }
            }
        }
    }

    private MatchTurnIndex turnIndex(JsonObject summary, String id, int revision) {
        if (!id.equals(summary.getString("matchId", null)) || revision != summary.getInt("revision", -1)
            || !(summary.get("turns") instanceof JsonArray turns))
            throw new IllegalArgumentException("Invalid compact turn summary");
        MatchTurnIndex index = new MatchTurnIndex();
        index.read(turns, revision);
        return index;
    }

    record ResultSummary(int revision, int home, int away, JsonArray turns, String digest) { }

    @Override public Receipt receipt(String id, String actor, String requestId) throws SQLException {
        try (Connection db = openConnection()) {
            return receipt(db, id, actor, requestId);
        } catch (MatchService.Failure failure) {
            throw Contract.RECEIPT.rejected(failure);
        }
    }

    private Receipt receipt(Connection db, String id, String actor, String requestId) throws SQLException {
        if (actor == null) return null;
        try (PreparedStatement query = db.prepareStatement("SELECT r.fingerprint,r.revision,r.code,r.errors,s.storage_version,s.revision "
            + "FROM compact_receipt r JOIN compact_state s ON s.match_id=r.match_id "
            + "WHERE r.match_id=? AND r.actor=? AND r.request_id=?")) {
            query.setString(1, id);
            query.setString(2, actor);
            query.setString(3, requestId);
            try (Scope read = WorkerTask.timing().span(Phase.DB_READ); ResultSet row = query.executeQuery()) {
                if (!row.next()) return null;
                requireSupported(row.getInt(5));
                String fingerprint = row.getString(1), code = row.getString(3);
                int revision = row.getInt(2);
                byte[] errors = row.getBytes(4);
                if (!fingerprint.matches("[0-9a-f]{64}") || revision < 0 || revision > row.getInt(6)
                    || revision == Integer.MAX_VALUE || !("ACCEPTED".equals(code) && errors == null
                    || "ILLEGAL_SETUP".equals(code) && errors != null)
                    || new Utf8Size().bytes(id + actor + requestId + fingerprint + code) + Integer.BYTES
                        + (errors == null ? 0 : errors.length) > RECEIPT_LIMIT)
                    throw new MatchService.Failure("RECOVERY_CORRUPT");
                return new Receipt(actor, requestId, fingerprint, revision, code, errors == null ? null : diagnostics(errors));
            }
        }
    }

    private String diagnostics(byte[] bytes) {
        String text = utf8(bytes);
        try {
            var array = new MatchJson().parse("{\"errors\":" + text + "}", RECEIPT_LIMIT, 2).get("errors").asArray();
            if (array.size() > 32 || !array.toString().equals(text)) throw new IllegalArgumentException();
            for (var error : array)
                if (error.asString().isEmpty() || error.asString().length() > 1000) throw new IllegalArgumentException();
            return text;
        } catch (RuntimeException damaged) {
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        }
    }

    private String utf8(byte[] stored) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(stored)).toString();
        } catch (CharacterCodingException invalid) {
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        }
    }

    /** A lock timeout propagates to the worker, which must keep the outcome unknown. */
    State load(String id, String actor, String requestId) throws SQLException {
        return load(id, actor, requestId, bytes -> {});
    }

    State load(String id, String actor, String requestId, LongConsumer admit) throws SQLException {
        return load(id, actor, requestId, admit, true);
    }

    private State load(String id, String actor, String requestId, LongConsumer admit, boolean lock) throws SQLException {
        try (Connection db = openConnection()) {
            db.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            db.setAutoCommit(false);
            try (PreparedStatement query = db.prepareStatement("SELECT generation,revision,IF(OCTET_LENGTH(snapshot)<=?,snapshot,NULL),checksum,digest,storage_version,OCTET_LENGTH(snapshot), "
                + "CASE WHEN OCTET_LENGTH(summary)<=4096 THEN summary END,terminal,playable_until "
                + "FROM compact_state WHERE match_id=?" + (lock ? " FOR UPDATE WAIT 1" : ""))) {
                query.setInt(1, CompactMatchWrite.SNAPSHOT_LIMIT);
                query.setString(2, id);
                try (Scope read = WorkerTask.timing().span(Phase.DB_READ); ResultSet row = query.executeQuery()) {
                    if (!row.next()) { rollback(db); return null; }
                    requireSupported(row.getInt(6));
                    long generation = row.getLong(1);
                    int revision = row.getInt(2);
                    long size = row.getLong(7);
                    if (size > CompactMatchWrite.SNAPSHOT_LIMIT) throw new MatchService.Failure("RECOVERY_CORRUPT");
                    admit.accept(size);
                    byte[] stored = row.getBytes(3);
                    if (stored == null) throw new MatchService.Failure("RECOVERY_CORRUPT");
                    String snapshot = utf8(stored);
                    String digest = row.getString(5);
                    if (revision < 0 || revision == Integer.MAX_VALUE || generation <= revision
                        || !checksum(id, generation, revision, digest, snapshot).equals(row.getString(4)))
                        throw new MatchService.Failure("RECOVERY_CORRUPT");
                    validateTail(db, id, revision, generation);
                    State state;
                    try {
                        var data = new MatchJson().parse(snapshot, CompactMatchWrite.SNAPSHOT_LIMIT, 96);
                        var history = new CompactMatchWrite.History(data.get("historyBoundary").asObject());
                        if (!id.equals(data.getString("matchId", null)) || revision != data.getInt("revision", -1)
                            || revision + 1 != history.recordCount() || !digest.equals(history.digest()))
                            throw new MatchService.Failure("RECOVERY_CORRUPT");
                        var summary = new MatchJson().parse(row.getString(8), 4096, 16);
                        var turns = turnIndex(summary, id, revision).entries();
                        boolean terminal = row.getBoolean(9);
                        if (summary.get("terminal").asBoolean() != terminal || data.get("retainedConcession") != null
                            && (!terminal || !data.get("retainedConcession").asBoolean()))
                            throw new MatchService.Failure("RECOVERY_CORRUPT");
                        state = new State(generation, revision, snapshot, size, receipt(db, id, actor, requestId), turns,
                            !SetupSession.supportsCompactSnapshot(data), terminal, row.getLong(10), digest);
                    } catch (MatchService.Failure failure) {
                        throw failure;
                    } catch (RuntimeException malformed) {
                        throw new MatchService.Failure("RECOVERY_CORRUPT");
                    }
                    rollback(db); // Release the read lock without a write acknowledgement.
                    return state;
                }
            } catch (SQLException | RuntimeException error) {
                try { rollback(db); }
                catch (SQLException rollbackFailure) { error.addSuppressed(rollbackFailure); }
                throw error;
            }
        }
    }

    private void validateTail(Connection db, String id, int revision, long generation) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT revision,generation FROM compact_record "
            + "WHERE match_id=? AND revision>=? ORDER BY revision DESC LIMIT 32")) {
            query.setString(1, id);
            query.setInt(2, Math.max(0, revision - 31));
            try (Scope read = WorkerTask.timing().span(Phase.DB_READ); ResultSet rows = query.executeQuery()) {
                long upperGeneration = generation;
                for (int offset = 0; offset < 32 && offset <= revision; offset++) {
                    if (!rows.next() || rows.getInt(1) != revision - offset
                        || rows.getLong(2) > upperGeneration || rows.getLong(2) <= revision - offset)
                        throw new MatchService.Failure("RECOVERY_CORRUPT");
                    upperGeneration = rows.getLong(2) - 1;
                }
            }
        }
    }
}
