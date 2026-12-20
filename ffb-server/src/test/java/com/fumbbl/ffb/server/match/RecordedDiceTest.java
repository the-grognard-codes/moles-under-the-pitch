package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordedDiceTest {
    private final RecordedDice dice = new RecordedDice(false);
    private final JsonArray results = new JsonArray().add(2).add(4);
    private final JsonObject roll = new JsonObject().add("index", 7).add("purpose", "block").add("type", "block")
        .add("count", 2).add("sides", 6).add("rerollSource", "Pro").add("results", results);

    private void begin() {
        dice.seek(7);
        dice.begin(new JsonArray().add(roll), new JsonArray().add(new JsonArray().add(2).add(4)));
    }

    private int request() { return dice.request("block", "block", 6, "Pro"); }

    @Test
    void resumesAtPoolBoundaryAndConsumesEachFaceExactlyOnce() {
        begin();
        dice.group(2);
        assertEquals(2, request());
        dice.returned(2);
        assertEquals(4, request());
        dice.returned(4);
        dice.endGroup();
        assertEquals(8, dice.cursor());
        assertThrows(AssertionError.class, this::request);
        dice.finish();
        assertThrows(AssertionError.class, this::request);
    }

    @Test
    void rejectsUnconsumedAndPartialPools() {
        begin();
        assertThrows(AssertionError.class, dice::finish);
        dice.group(2);
        dice.returned(request());
        assertThrows(AssertionError.class, dice::endGroup);
        assertThrows(AssertionError.class, dice::finish);
    }

    @Test
    void checksTheWholeRequestBeforeReturningEvenOneCompatibleFace() {
        begin();
        assertThrows(AssertionError.class, this::request);
        dice.group(2);
        assertThrows(AssertionError.class, () -> dice.request("armour", "number", 6, "Pro"));
        assertThrows(AssertionError.class, () -> dice.request("block", "number", 6, "Pro"));
        assertThrows(AssertionError.class, () -> dice.request("block", "block", 8, "Pro"));
        assertThrows(AssertionError.class, () -> dice.request("block", "block", 6, null));
        roll.set("index", 8);
        assertTrue(assertThrows(AssertionError.class, this::request).getMessage().contains("draw 7 expected"));
        roll.set("index", 7);
        results.set(1, 7);
        assertThrows(AssertionError.class, this::request);
        results.set(1, 0);
        assertThrows(AssertionError.class, this::request);
        assertEquals(7, dice.cursor());
    }

    @Test
    void returnsInputAndChecksTheIndependentWitnessOnlyAfterwards() {
        begin();
        dice.group(2);
        results.set(0, 6);
        assertEquals(6, request());
        assertTrue(assertThrows(AssertionError.class, () -> dice.returned(6)).getMessage().contains("expected result[0] 2, got 6"));
    }

    @Test
    void ignoresObjectOrderButLocatesChangedArrayElementsAndMissingNulls() {
        var original = JsonObject.readFrom("{\"dice\":[3,1],\"other\":null}");
        var reordered = JsonObject.readFrom("{\"other\":null,\"dice\":[3,1]}");
        RecordedMatch.check("record", original, reordered);
        assertTrue(assertThrows(AssertionError.class, () -> RecordedMatch.check("record", original,
            new JsonObject(reordered).set("dice", JsonArray.readFrom("[1,3]")))).getMessage().contains("record.dice[0]"));
        assertThrows(AssertionError.class, () -> RecordedMatch.check("record", original, reordered.remove("other")));
    }
}
