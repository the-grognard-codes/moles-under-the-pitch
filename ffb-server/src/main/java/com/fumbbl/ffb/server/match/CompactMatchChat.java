package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.db.JdbcConnections.CommitNotStarted;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;

/** Indexed public chat for test-activated format-4 matches. */
final class CompactMatchChat {
    private static final String MESSAGE_COLUMNS = "chat_index,at_ms,revision,author_id,author_role,message_text,spectator_number";
    private static final String TAIL = "FROM compact_chat WHERE match_id=? ORDER BY chat_index DESC LIMIT 1";
    private final JdbcRecoveryRepository.Connections connections;
    private final ChatRules rules = new ChatRules();

    CompactMatchChat(JdbcRecoveryRepository.Connections connections) {
        this.connections = connections;
    }

    /** @throws MatchService.Failure if the request is refused or the commit outcome is unknown */
    MatchChat.Outcome append(String id, String author, String role, String requestId, String text, Clock clock) throws SQLException {
        rules.validateSend(author, role, requestId, text);
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(text)) throw new IllegalArgumentException("Invalid chat text");
        boolean committing = false;
        MatchChat.Outcome committed = null;
        try (Connection db = connections.open()) {
            db.setAutoCommit(false);
            try {
                Boundary boundary = lock(db, id);
                Message prior = request(db, id, author, requestId);
                if (prior != null) rules.checkRetry(prior.text(), text);
                else if (boundary.terminal()) throw new MatchService.Failure("MATCH_COMPLETED");

                Tail tail = tail(db, id);
                if (prior != null) {
                    db.rollback();
                    return outcome(prior, tail.next(), true);
                }
                if (tail.next() >= MatchChat.MAX_MESSAGES) throw new MatchService.Failure("CHAT_LIMIT");
                long now = clock.millis();
                if (now < 0) throw new IllegalArgumentException("Invalid chat time");
                Integer number = checkRateAndNumber(db, id, author, role, now);
                var message = new Message(tail.next(), Math.max(now, tail.at()), boundary.revision(), author, role, text, number);
                MatchChat.Outcome outcome = outcome(message, tail.next() + 1, false);
                insert(db, id, requestId, message);
                committing = true;
                db.commit();
                committed = outcome;
                return outcome;
            } catch (SQLException | RuntimeException failure) {
                if (!committing || failure instanceof CommitNotStarted) {
                    try { db.rollback(); }
                    catch (SQLException rollbackFailure) { failure.addSuppressed(rollbackFailure); }
                }
                throw failure;
            }
        } catch (SQLException failure) {
            if (committed != null) return committed;
            if (committing && !(failure instanceof CommitNotStarted)) throw new MatchService.Failure("MATCH_OUTCOME_UNKNOWN");
            throw failure;
        }
    }

    /** A single statement sees the tail and requested range at the same committed boundary. */
    JsonObject page(String id, int from, int limit) throws SQLException {
        rules.validatePage(from, limit, MatchChat.MAX_MESSAGES);
        try (Connection db = connections.open(); var query = db.prepareStatement(
            "SELECT COALESCE((SELECT chat_index+1 " + TAIL + "),0) AS total, page.* FROM compact_state "
                + "LEFT JOIN (SELECT " + MESSAGE_COLUMNS + " FROM compact_chat WHERE match_id=? AND chat_index>=? "
                + "ORDER BY chat_index LIMIT ?) AS page ON TRUE "
                + "WHERE compact_state.match_id=? AND storage_version=4 ORDER BY page.chat_index")) {
            query.setString(1, id);
            query.setString(2, id);
            query.setInt(3, from);
            query.setInt(4, limit);
            query.setString(5, id);
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next()) throw new MatchService.Failure("SESSION_UNAVAILABLE");
                int total = rows.getInt("total");
                rules.validatePage(from, limit, total);
                JsonArray messages = new JsonArray();
                do {
                    if (rows.getObject("chat_index") != null) messages.add(message(rows).json());
                } while (rows.next());
                return rules.page(from, total, messages);
            }
        }
    }

    int watermark(String id) throws SQLException {
        try (Connection db = connections.open()) {
            return watermark(db, id);
        }
    }

    int watermark(Connection db, String id) throws SQLException {
        return tail(db, id).next();
    }

    private Boundary lock(Connection db, String id) throws SQLException {
        // Gameplay and terminal writes take this same row through their generation CAS.
        try (var query = db.prepareStatement("SELECT revision,terminal FROM compact_state "
            + "WHERE match_id=? AND storage_version=4 FOR UPDATE WAIT 1")) {
            query.setString(1, id);
            try (ResultSet row = query.executeQuery()) {
                if (!row.next()) throw new MatchService.Failure("SESSION_UNAVAILABLE");
                return new Boundary(row.getInt(1), row.getBoolean(2));
            }
        }
    }

    private Tail tail(Connection db, String id) throws SQLException {
        try (var query = db.prepareStatement("SELECT chat_index,at_ms " + TAIL)) {
            query.setString(1, id);
            try (ResultSet row = query.executeQuery()) {
                return row.next() ? new Tail(row.getInt(1) + 1, row.getLong(2)) : new Tail(0, 0);
            }
        }
    }

    private Message request(Connection db, String id, String author, String requestId) throws SQLException {
        try (var query = db.prepareStatement("SELECT " + MESSAGE_COLUMNS + " FROM compact_chat "
            + "WHERE match_id=? AND author_id=? AND request_id=?")) {
            query.setString(1, id);
            query.setString(2, author);
            query.setString(3, requestId);
            try (ResultSet row = query.executeQuery()) {
                return row.next() ? message(row) : null;
            }
        }
    }

    private Integer checkRateAndNumber(Connection db, String id, String author, String role, long now) throws SQLException {
        // The newest message sets the author's rate limit across roles. A spectator keeps the number
        // from their first spectator message even if their latest message was sent as a coach.
        try (var query = db.prepareStatement("SELECT "
            + "(SELECT at_ms FROM compact_chat WHERE match_id=? AND author_id=? ORDER BY chat_index DESC LIMIT 1), "
            + "IF(?, COALESCE("
            + "(SELECT spectator_number FROM compact_chat WHERE match_id=? AND author_id=? ORDER BY spectator_number DESC LIMIT 1), "
            + "(SELECT spectator_number+1 FROM compact_chat WHERE match_id=? ORDER BY spectator_number DESC LIMIT 1), 1), NULL)")) {
            query.setString(1, id);
            query.setString(2, author);
            query.setBoolean(3, "spectator".equals(role));
            query.setString(4, id);
            query.setString(5, author);
            query.setString(6, id);
            try (ResultSet row = query.executeQuery()) {
                row.next();
                long last = row.getLong(1);
                if (!row.wasNull()) rules.checkRate(now, last);
                return row.getObject(2, Integer.class);
            }
        }
    }

    private void insert(Connection db, String id, String requestId, Message message) throws SQLException {
        try (var insert = db.prepareStatement("INSERT INTO compact_chat (match_id,request_id," + MESSAGE_COLUMNS
            + ") VALUES (?,?,?,?,?,?,?,?,?)")) {
            insert.setString(1, id);
            insert.setString(2, requestId);
            insert.setInt(3, message.index());
            insert.setLong(4, message.at());
            insert.setInt(5, message.revision());
            insert.setString(6, message.author());
            insert.setString(7, message.role());
            insert.setString(8, message.text());
            insert.setObject(9, message.spectatorNumber());
            insert.executeUpdate();
        }
    }

    private Message message(ResultSet row) throws SQLException {
        return new Message(row.getInt("chat_index"), row.getLong("at_ms"), row.getInt("revision"), row.getString("author_id"),
            row.getString("author_role"), row.getString("message_text"), row.getObject("spectator_number", Integer.class));
    }

    private MatchChat.Outcome outcome(Message message, int total, boolean duplicate) {
        JsonObject value = message.json();
        return new MatchChat.Outcome(value, duplicate, rules.page(message.index(), total, new JsonArray().add(value)));
    }

    private record Boundary(int revision, boolean terminal) { }
    private record Tail(int next, long at) { }

    private record Message(int index, long at, int revision, String author, String role, String text, Integer spectatorNumber) {
        JsonObject json() {
            return new JsonObject().add("index", index).add("at", at).add("revision", revision).add("authorId", author)
                .add("role", role).add("text", text)
                .add("spectatorNumber", spectatorNumber == null ? JsonValue.NULL : JsonValue.valueOf(spectatorNumber));
        }
    }
}
