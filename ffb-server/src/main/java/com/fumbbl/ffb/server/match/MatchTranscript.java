package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.function.IntFunction;

/** Bounded public record of accepted decisions and the native outcomes they caused. */
final class MatchTranscript {
    static final int FORMAT_VERSION = 2;
    static final int MAX_BYTES = 32 * 1024 * 1024;
    private final List<String> records = new ArrayList<>();
    private long lastRecordedAt;
    private JsonObject unfinishedMovement;
    private int bytes;
    private long frozenBytes;
    private int nativeCursor;

    MatchTranscript() { }

    MatchTranscript(JsonObject saved) {
        exact(saved, "formatVersion", "nativeCursor", "records");
        if (saved.getInt("formatVersion", -1) != FORMAT_VERSION) throw new IllegalArgumentException("Unsupported transcript format");
        int cursor = saved.getInt("nativeCursor", -1);
        if (cursor < 0) throw new IllegalArgumentException("Invalid native cursor");
        int priorNative = 0;
        long priorTime = 0;
        for (JsonValue value : saved.get("records").asArray()) {
            JsonObject record = value.asObject();
            exact(record, "index", "revision", "kind", "actor", "at", "decision", "native", "state");
            int index = record.getInt("index", -1);
            int revision = record.getInt("revision", -1);
            if (index != records.size() || revision != index || revision > 8192) throw new IllegalArgumentException("Transcript gap");
            String kind = record.getString("kind", null);
            if (!("START".equals(kind) || "ACTION".equals(kind) || "SELECTION".equals(kind)
                || "TOUCHDOWN".equals(kind) || "HALFTIME".equals(kind) || "FULL_TIME".equals(kind)))
                throw new IllegalArgumentException("Invalid transcript kind");
            if (index == 0 ? !"START".equals(kind) : "START".equals(kind)) throw new IllegalArgumentException("Invalid start boundary");
            String actor = record.getString("actor", null);
            if (index == 0 ? !"system".equals(actor) : !("home".equals(actor) || "away".equals(actor) || systemSizeLimit(kind, actor, record.get("decision"))))
                throw new IllegalArgumentException("Invalid transcript actor");
            long at = record.get("at").asLong();
            if (at < priorTime || (index == 0 ? !record.get("decision").isNull() : !record.get("decision").isObject()))
                throw new IllegalArgumentException("Invalid transcript decision");
            priorTime = at;
            for (JsonValue nativeValue : record.get("native").asArray()) {
                JsonObject sync = nativeValue.asObject();
                validateBlock(sync, record.get("state").asObject());
                validateReports(sync);
                int number = sync.getInt("commandNr", -1);
                if (number <= priorNative || number > cursor) throw new IllegalArgumentException("Native transcript order");
                priorNative = number;
            }
            if (record.get("state").asObject().getInt("revision", -1) != revision) throw new IllegalArgumentException("Transcript state mismatch");
            add(record);
        }
        if (records.size() == 0) throw new IllegalArgumentException("Empty transcript");
        nativeCursor = cursor;
    }

    void append(int revision, String kind, String actor, long at, JsonValue decision, JsonArray nativeOutcomes, JsonObject state, int cursor) {
        if (revision != records.size() || revision > 8192 || at < 0 || cursor < nativeCursor)
            throw new IllegalArgumentException("Invalid transcript append");
        if (!("START".equals(kind) || "ACTION".equals(kind) || "SELECTION".equals(kind)
            || "TOUCHDOWN".equals(kind) || "HALFTIME".equals(kind) || "FULL_TIME".equals(kind)))
            throw new IllegalArgumentException("Invalid transcript kind");
        if (revision == 0 ? !"START".equals(kind) : "START".equals(kind)) throw new IllegalArgumentException("Invalid start boundary");
        if (decision == null || nativeOutcomes == null || state == null) throw new IllegalArgumentException("Missing transcript data");
        if (records.size() > 0 && at < lastRecordedAt)
            throw new IllegalArgumentException("Transcript time went backwards");
        if (revision == 0 ? !"system".equals(actor) || !decision.isNull() : !("home".equals(actor) || "away".equals(actor) || systemSizeLimit(kind, actor, decision)) || !decision.isObject())
            throw new IllegalArgumentException("Invalid transcript actor or decision");
        if (state.getInt("revision", -1) != revision) throw new IllegalArgumentException("Transcript state mismatch");
        int priorNative = nativeCursor;
        for (JsonValue nativeValue : nativeOutcomes) {
            validateBlock(nativeValue.asObject(), state);
            int number = nativeValue.asObject().getInt("commandNr", -1);
            if (number <= priorNative || number > cursor) throw new IllegalArgumentException("Native transcript order");
            priorNative = number;
        }
        JsonObject record = new JsonObject().add("index", records.size()).add("revision", revision).add("kind", kind)
            .add("actor", actor).add("at", at).add("decision", decision).add("native", nativeOutcomes).add("state", state);
        add(record);
        nativeCursor = cursor;
    }

    private boolean systemSizeLimit(String kind, String actor, JsonValue decision) {
        return "system".equals(actor) && "FULL_TIME".equals(kind) && isSizeLimitDecision(decision);
    }

    static boolean isSizeLimitDecision(JsonValue decision) {
        return decision != null && decision.isObject()
            && "sizeLimit".equals(decision.asObject().getString("operation", null))
            && MatchStopReason.MATCH_SIZE_LIMIT.name().equals(decision.asObject().getString("reason", null));
    }

    /** Materialize frozen history for validation or serialization without retaining its expanded graph. */
    JsonObject json() { return jsonFrom(0); }

    JsonObject jsonFrom(int from) {
        if (from < 0 || from > records.size()) throw new IllegalArgumentException("Invalid transcript cursor");
        JsonArray tail = new JsonArray();
        for (int index = from; index < records.size(); index++) tail.add(JsonObject.readFrom(records.get(index)));
        return new JsonObject().add("formatVersion", FORMAT_VERSION).add("nativeCursor", nativeCursor).add("records", tail);
    }

    JsonObject pendingMovement() {
        return unfinishedMovement == null ? null : JsonObject.readFrom(unfinishedMovement.toString());
    }

    private void validateBlock(JsonObject sync, JsonObject state) {
        JsonValue context = sync.get("blockContext");
        if (context != null && !context.isNull()) new BlockHighlightJson().context(context.asObject(), state.get("players").asArray());
    }

    private void validateReports(JsonObject sync) {
        JsonValue list = sync.get("reportList");
        if (list == null || list.isNull()) return;
        JsonValue reports = list.isObject() ? list.asObject().get("reports") : null;
        if (reports == null || !reports.isArray()) throw new IllegalArgumentException("Invalid native report list");
        for (JsonValue value : reports.asArray()) {
            if (!value.isObject()) throw new IllegalArgumentException("Invalid native report");
            JsonObject report = value.asObject();
            String id = report.getString("reportId", "");
            JsonValue detail = switch (id) {
                case "secretWeaponBan" -> report.get("playerIds");
                case "turnEnd" -> report.get("knockoutRecoveryArray");
                case "kickoffResult" -> report.get("kickoffResult");
                default -> null;
            };
            if (detail != null && !("kickoffResult".equals(id) ? detail.isString() : detail.isArray()))
                throw new IllegalArgumentException("Invalid native report payload");
        }
    }

    int size() { return records.size(); }
    int bytes() { return bytes; }
    long frozenBytes() { return frozenBytes; }
    int nativeCursor() { return nativeCursor; }
    long lastTime() { return lastRecordedAt; }

    JsonObject page(int from, int limit) {
        return page(from, limit, records.size(), records::get);
    }

    static JsonObject savedPage(String matchId, JsonObject saved, int from, int limit) {
        if (saved.getInt("formatVersion", -1) != FORMAT_VERSION) throw new MatchService.Failure("REPLAY_UNSUPPORTED");
        var stored = saved.get("records").asArray();
        return page(from, limit, stored.size(), index -> {
            if (!(stored.get(index) instanceof JsonObject record) || !(record.get("state") instanceof JsonObject state)
                || !matchId.equals(state.getString("matchId", null)) || state.getInt("revision", -1) != index)
                throw new MatchService.Failure("RECOVERY_CORRUPT");
            return record.toString();
        });
    }

    private static JsonObject page(int from, int limit, int total, IntFunction<String> source) {
        var page = new PublicTranscriptPage(from, total, limit);
        var projection = new PublicMatchRecord();
        for (int offset = 0; offset < Math.min(limit, total - from); offset++) {
            String record = source.apply(from + offset);
            if (!page.add(projection.record(JsonObject.readFrom(record)), new Utf8Size().bytes(record))) break;
        }
        return page.json();
    }

    private void add(JsonObject record) {
        String json = record.toString();
        int length = (int) new Utf8Size().bytes(json);
        if (length > 256 * 1024 || bytes + length > MAX_BYTES - 128 * 1024) throw new IllegalArgumentException("Transcript limit");
        records.add(json);
        bytes += length;
        frozenBytes += new FrozenJsonSize().retainedBytes(json);
        lastRecordedAt = record.get("at").asLong();
        unfinishedMovement = new AcceptedActionPresentation().unfinishedMovement(record.get("decision"));
    }

    private static void exact(JsonObject object, String... fields) {
        if (object.size() != fields.length || !new HashSet<>(object.names()).equals(new HashSet<>(Arrays.asList(fields))))
            throw new IllegalArgumentException("Unsupported transcript shape");
    }
}
