package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MatchResultV2Test {
    private static final String MATCH = "12345678-1234-1234-1234-123456789abc";
    private final MatchService matches = mock(MatchService.class);
    private final SetupApplication setup = mock(SetupApplication.class);

    @Test void resultMetadataIsSeparateFromRangeHistory() throws Exception {
        var result = new JsonObject().add("formatVersion", 4).add("recordCount", 1);
        var history = new JsonObject().add("turns", new com.eclipsesource.json.JsonArray());
        when(setup.result("home", MATCH)).thenReturn(new JsonObject().add("result", result).add("history", history));

        JsonObject response = new MatchResultJson().handle(matches, setup, "home", request("load"));
        assertEquals("ACCEPTED", response.getString("code", null));
        assertEquals(result, response.get("result"));
        assertNull(response.get("history"));
        assertEquals(history, new MatchResultJson().handle(matches, setup, "home",
            request("load").add("includeHistory", true)).get("history"));
    }

    @Test void retiredEventReadDoesNotOpenStorage() {
        var response = new MatchResultJson().handle(matches, setup, "home", request("replay").add("index", 0));
        assertEquals("REPLAY_UNSUPPORTED", response.getString("code", null));
        verifyNoInteractions(setup);
    }

    @Test void failedResultReadKeepsThePersistenceFailureCode() throws Exception {
        when(setup.result("home", MATCH)).thenThrow(new SQLException("synthetic failure"));
        var response = new MatchResultJson().handle(matches, setup, "home", request("load"));
        assertEquals("PERSISTENCE_FAILED", response.getString("code", null));
    }

    private JsonObject request(String operation) {
        return new JsonObject().add("version", 1).add("type", "matchResult").add("requestId", "result")
            .add("operation", operation).add("matchId", MATCH);
    }
}
