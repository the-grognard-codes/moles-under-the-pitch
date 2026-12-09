package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchCatchupTailTest {
    private CoachChange change(int revision, String data) {
        var state = new JsonObject().add("matchId", "match").add("revision", revision).add("players", new JsonArray());
        return new CoachChange(new JsonObject().add("revision", revision).add("index", revision).add("data", data)
            .add("patch", new MatchViewPatch().between(new JsonObject(state).set("revision", revision - 1), state)), state);
    }

    @Test void oldestLeavesAtThirtyThreeAndPagesEndWithFreshStatus() {
        var tail = new MatchCatchupTail();
        for (int revision = 1; revision <= 33; revision++) tail.append(change(revision, ""));
        var current = change(33, "").state().add("callerRole", "away");
        assertNull(tail.page(0, current));
        var first = tail.page(1, current);
        assertEquals(8, first.get("records").asArray().size());
        assertEquals(2, first.get("records").asArray().get(0).asObject().getInt("revision", -1));
        assertTrue(first.get("offer").isNull());
        assertEquals(8, tail.transcript(2, 8, 33).get("records").asArray().size());
        var last = tail.page(32, current);
        assertEquals("away", last.get("offer").asObject().get("sections").asObject().getString("callerRole", ""));
        assertEquals("home", tail.page(33, current.set("callerRole", "home"))
            .get("offer").asObject().get("sections").asObject().getString("callerRole", ""));
    }

    @Test void encodedKeyframeAndEnvelopesCountAgainstTheByteLimit() {
        var tail = new MatchCatchupTail();
        var first = change(1, "é".repeat(1_000));
        var second = change(2, "");
        var size = new Utf8Size();
        long fixed = size.bytes(new JsonObject().add("view", first.state()).toString())
            + size.bytes(first.publicFrame()) + size.bytes(second.publicFrame());
        String padding = "x".repeat(Math.toIntExact(64 * 1024 - fixed));
        tail.append(first);
        tail.append(change(2, padding));
        assertNotNull(tail.page(0, second.state()), "Exactly 64 KiB fits");
        tail = new MatchCatchupTail();
        tail.append(first);
        tail.append(change(2, padding + "x"));
        assertNull(tail.page(0, second.state()), "One extra byte evicts the first record");
        assertNotNull(tail.page(1, second.state()));
        var large = change(4, "");
        large.state().add("large", "é".repeat(32_768));
        tail.append(large);
        assertNull(tail.page(4, large.state()));
        tail.append(change(6, ""));
        assertNull(tail.page(4, change(6, "").state()));
    }
}
