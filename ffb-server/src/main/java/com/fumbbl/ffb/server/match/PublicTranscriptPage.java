package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

/** One bounded page of projected records, including an oversized first record so reads advance. */
final class PublicTranscriptPage {
    static final int MAX_RECORDS = 8;
    private final int from;
    private final int total;
    private final int limit;
    private final JsonArray records = new JsonArray();
    private long bytes;

    PublicTranscriptPage(int from, int total, int limit) {
        if (from < 0 || from > total || limit < 1 || limit > MAX_RECORDS)
            throw new IllegalArgumentException("Invalid transcript page");
        this.from = from;
        this.total = total;
        this.limit = limit;
    }

    boolean add(JsonObject record, long size) {
        if (records.size() >= limit || !records.isEmpty() && bytes + size > 512 * 1024) return false;
        if (record.getInt("revision", -1) != from + records.size() || record.getInt("index", -1) != from + records.size())
            throw new MatchService.Failure("RECOVERY_CORRUPT");
        bytes += size;
        records.add(record);
        return true;
    }

    JsonObject json() {
        return new JsonObject().add("formatVersion", 2).add("from", from).add("next", from + records.size())
            .add("total", total).add("records", records);
    }
}
