package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EngineComparisonTest {
    @Test
    void requestsRequireClockAndOnlyCreationRequiresSeed() {
        var comparison = new EngineComparison();
        var command = new JsonObject().add("operation", "create");
        assertEquals("Comparison request needs clockMs",
            assertThrows(IllegalArgumentException.class, () -> comparison.begin(command)).getMessage());
        command.add("clockMs", 100L);
        assertEquals("Comparison request needs seed",
            assertThrows(IllegalArgumentException.class, () -> comparison.begin(command)).getMessage());
        comparison.begin(command.add("seed", 43));
        comparison.begin(new JsonObject().add("operation", "load").add("clockMs", 200L));
    }
}
