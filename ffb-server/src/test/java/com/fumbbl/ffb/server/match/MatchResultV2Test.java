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
    private final SetupApplication setup = mock(SetupApplication.class);

    @Test void resultMetadataIsSeparateFromRangeHistory() throws Exception {
        var result = new JsonObject().add("formatVersion", 4).add("recordCount", 1);
        var history = new JsonObject().add("turns", new com.eclipsesource.json.JsonArray());
        when(setup.result("home", MATCH)).thenReturn(new JsonObject().add("result", result).add("history", history));

        var response = new MatchResultJson().read(setup, "home", request(MatchResultJson.Kind.METADATA));
        assertEquals("ACCEPTED", response.code());
        assertEquals(result, response.metadata());
        assertNull(response.history());
        assertEquals(history, new MatchResultJson().read(setup, "home",
            request(MatchResultJson.Kind.WITH_HISTORY)).history());
    }

    @Test void retiredEventReadDoesNotOpenStorage() {
        var response = new MatchResultJson().read(setup, "home", request(MatchResultJson.Kind.RETIRED_REPLAY));
        assertEquals("REPLAY_UNSUPPORTED", response.code());
        verifyNoInteractions(setup);
    }

    @Test void failedResultReadKeepsThePersistenceFailureCode() throws Exception {
        when(setup.result("home", MATCH)).thenThrow(new SQLException("synthetic failure"));
        var response = new MatchResultJson().read(setup, "home", request(MatchResultJson.Kind.METADATA));
        assertEquals("PERSISTENCE_FAILED", response.code());
    }

    private MatchResultJson.Query request(MatchResultJson.Kind kind) {
        return new MatchResultJson.Query("result", MATCH, kind);
    }
}
