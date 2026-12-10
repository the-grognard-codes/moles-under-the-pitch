package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.util.ArrayDeque;
import java.util.function.BiPredicate;

/** Worker-local public records and the settled public keyframe for the first retained record. */
final class MatchCatchupTail {
    private static final int MAX_RECORDS = 32;
    private static final int MAX_BYTES = 64 * 1024;
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private int latest = -1;
    private long recordBytes;
    private String keyframe;
    private long frameBytes;

    private record Entry(String json, long bytes) { }

    int retainedRecords() { return entries.size(); }
    long retainedBytes() { return recordBytes + frameBytes; }

    boolean needs(int revision) { return revision > latest && revision > 0; }

    String latestFrame(int revision) {
        return revision == latest && !entries.isEmpty()
            ? entries.getLast().json() : null;
    }

    void discardThrough(int revision) {
        clear();
        latest = revision;
    }

    void append(CoachChange change) {
        int revision = change.state().get("revision").asInt();
        if (revision <= latest) return;
        if (revision != latest + 1) clear();
        latest = revision;
        String envelope = change.publicFrame();
        long bytes = new Utf8Size().bytes(envelope);
        if (bytes > MAX_BYTES) {
            clear();
            return;
        }
        if (entries.isEmpty()) setFrame(change.state());
        entries.addLast(new Entry(envelope, bytes));
        recordBytes += bytes;
        try {
            while (entries.size() > MAX_RECORDS || frameBytes + recordBytes > MAX_BYTES) {
                recordBytes -= entries.removeFirst().bytes();
                if (entries.isEmpty()) {
                    clear();
                    return;
                }
                setFrame(apply(frameView(), JsonObject.readFrom(entries.getFirst().json())));
            }
        } catch (RuntimeException invalidPatch) {
            clear();
            throw invalidPatch;
        }
    }

    private void clear() {
        entries.clear();
        recordBytes = 0;
        keyframe = null;
        frameBytes = 0;
    }

    private void setFrame(JsonObject view) {
        keyframe = new JsonObject().add("view", view).toString();
        frameBytes = new Utf8Size().bytes(keyframe);
    }

    private JsonObject frameView() {
        return JsonObject.readFrom(keyframe).get("view").asObject();
    }

    private JsonObject apply(JsonObject view, JsonObject envelope) {
        var record = envelope.get("record").asObject();
        return new MatchViewPatch().apply(view, new JsonObject(record).add("matchId", envelope.get("matchId")));
    }

    JsonObject transcript(int from, int limit, int currentRevision) {
        int first = latest - entries.size() + 1;
        if (keyframe == null || currentRevision != latest || from < first || from > latest) return null;
        var page = new PublicTranscriptPage(from, latest + 1, limit);
        walk(from, limit, (record, view) -> {
            var expanded = new JsonObject(record).remove("patch").add("state", view);
            return page.add(expanded, new Utf8Size().bytes(expanded.toString()));
        });
        return page.json();
    }

    JsonObject page(int base, JsonObject state) {
        if (keyframe == null || state.getInt("revision", -1) != latest || base > latest
            || base < latest - entries.size()) return null;
        var records = new JsonArray();
        var view = walk(base + 1, PublicTranscriptPage.MAX_RECORDS, (record, settled) -> {
            records.add(record);
            return true;
        });
        var patch = base + records.size() == latest
            ? new MatchViewPatch().between(view, state) : JsonValue.NULL;
        return new JsonObject().add("matchId", state.get("matchId")).add("base", base)
            .add("revision", latest).add("records", records).add("offer", patch);
    }

    /** Visit a bounded range and return the settled view reached, including for an empty final repair page. */
    private JsonObject walk(int from, int limit, BiPredicate<JsonObject, JsonObject> visitor) {
        int first = latest - entries.size() + 1;
        int revision = first;
        int visited = 0;
        var view = frameView();
        for (var entry : entries) {
            var envelope = JsonObject.readFrom(entry.json());
            if (revision > first) view = apply(view, envelope);
            if (revision >= from) {
                boolean accepted = visitor.test(envelope.get("record").asObject(), view);
                if (!accepted || revision - from + 1 == limit) break;
            }
            revision++;
        }
        return view;
    }
}
