package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import com.fumbbl.ffb.server.FantasyFootballServer;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SetupApplicationTranscriptTest {
    @Test void completedMatchPagesStoredOutcomesWithoutResidentEngine() throws Exception {
        String id = "12345678-1234-1234-1234-123456789abc";
        MatchTranscript transcript = new MatchTranscript();
        transcript.append(0, "START", "system", 100L, JsonValue.NULL, new JsonArray(),
            new JsonObject().add("revision", 0), 0);
        CompletedMatch completed = new CompletedMatch(new JsonObject().add("formatVersion", 2)
            .add("transcript", transcript.json()).toString());
        MatchDocument document = new MatchDocument(id, 4, "away", MatchDocument.Lifecycle.COMPLETED,
            null, null, new java.util.LinkedHashMap<>(), completed);
        MatchService matches = mock(MatchService.class);
        when(matches.load("home", id)).thenReturn(new MatchService.Result(document, false));
        when(matches.openHistory(document)).thenCallRealMethod();
        SetupApplication application = new SetupApplication(mock(FantasyFootballServer.class), matches);

        JsonObject page = application.transcriptPage(id, 0, 8);
        assertEquals(1, page.getInt("total", -1));
        assertEquals("START", page.get("records").asArray().get(0).asObject().getString("kind", null));
        assertEquals(page, application.authorizedTranscriptPage(id, 0, 1, () -> {}));
        assertThrows(IllegalArgumentException.class, () -> application.transcriptPage(id, 0, 9));
    }

    @Test void legacyRepairRetainsCommittedRecordsWithoutChangePublications() throws Exception {
        var engine = new SetupSessionMovementTest.Fixture(0, true);
        String id = engine.document.matchId;
        engine.session.startSaveResumeRetention(System.currentTimeMillis());
        var recovery = new MemoryRecovery(new RecoveryRepository.Record(id, 1, CompactSessionFixture.snapshot(engine.session)));
        MatchService matches = mock(MatchService.class);
        for (String role : new String[] { "home", "away" }) {
            var result = new MatchService.Result(engine.document, false);
            when(matches.load(role, id)).thenReturn(result);
            when(matches.loadForSetup(role, id)).thenReturn(result);
        }
        var application = new SetupApplication(engine.server, matches, recovery);
        JsonObject state = load(application, id, "home");
        int latest = 42;
        for (int revision = 1; revision <= latest; revision++) {
            String actor = state.getString("actor", null);
            if (!actor.equals(state.getString("callerRole", null))) state = load(application, id, actor);
            JsonObject request = BogrukEngineFixture.recordedDecision(id, state, "decision-" + revision, revision % 16 == 0);
            var outcome = application.handleWithOutcome(actor, request);
            assertTrue(outcome.publish());
            state = acceptedState(outcome.response());
            assertEquals(revision, state.getInt("revision", -1), request::toString);
        }
        assertEquals(latest + 1L, recovery.checkpoint.generation);

        SetupSession session = residentSession(application, id);
        assertTrue(session.supportsLegacyTranscript());
        assertTrue(session.catchupTail.needs(latest), "The latest unpublished record is still missing");
        state = load(application, id, state.getString("actor", null));
        assertTrue(!state.get("actions").asArray().isEmpty() || state.get("prompt").isObject());
        JsonObject newest = application.repairPage(latest - 1, state);
        assertNotNull(newest);
        assertEquals(latest, newest.get("records").asArray().get(0).asObject().getInt("revision", -1));
        assertFalse(session.catchupTail.needs(latest), "Repair fills the unpublished latest record");

        assertNull(application.repairPage(latest - 33, state));
        int firstBase = latest - 32;
        while (firstBase < latest - 1 && application.repairPage(firstBase, state) == null) firstBase++;
        assertTrue(latest - firstBase > PublicTranscriptPage.MAX_RECORDS, "The retained window spans multiple pages");
        assertNull(application.repairPage(firstBase - 1, state));

        var patch = new MatchViewPatch();
        var canonical = new CanonicalJson();
        JsonObject reconstructed = CompactSessionFixture.transcriptPage(session, firstBase, 1).get("records").asArray().get(0)
            .asObject().get("state").asObject();
        var authorizationChecks = new AtomicInteger();
        clearInvocations(matches);
        for (int base = firstBase; base < latest; ) {
            JsonObject page = application.repairPage(base, state);
            assertNotNull(page);
            assertEquals(base, page.getInt("base", -1));
            assertEquals(latest, page.getInt("revision", -1));
            JsonArray records = page.get("records").asArray();
            int count = Math.min(PublicTranscriptPage.MAX_RECORDS, latest - base);
            assertEquals(count, records.size());
            JsonObject authorized = application.authorizedTranscriptPage(id, base + 1, count, authorizationChecks::incrementAndGet);
            JsonObject stored = session.transcriptPage(base + 1, count);
            assertEquals(canonical.encode(stored, 512 * 1024), canonical.encode(authorized, 512 * 1024));
            for (JsonValue value : records) {
                JsonObject record = value.asObject();
                assertEquals(base + 1, record.getInt("revision", -1));
                assertEquals(base, record.get("patch").asObject().getInt("baseRevision", -1));
                reconstructed = patch.apply(reconstructed, new JsonObject(record).add("matchId", id));
                assertTrue(reconstructed.get("actions").asArray().isEmpty());
                assertEquals(JsonValue.NULL, reconstructed.get("prompt"));
                base++;
            }
            if (base < latest) assertEquals(JsonValue.NULL, page.get("offer"));
            else {
                JsonObject offer = page.get("offer").asObject();
                assertEquals(latest, offer.getInt("baseRevision", -1));
                JsonObject restoredOffer = patch.apply(reconstructed,
                    new JsonObject().add("matchId", id).add("revision", latest).add("patch", offer));
                assertEquals(canonical.encode(state, 512 * 1024), canonical.encode(restoredOffer, 512 * 1024));
            }
        }
        int pageCount = (latest - firstBase + PublicTranscriptPage.MAX_RECORDS - 1) / PublicTranscriptPage.MAX_RECORDS;
        assertEquals(2 * pageCount, authorizationChecks.get());
        verifyNoInteractions(matches);
    }

    private JsonObject load(SetupApplication application, String id, String role) {
        return acceptedState(application.handle(role, new JsonObject().add("version", 1).add("type", "setup")
            .add("operation", "load").add("requestId", "load").add("matchId", id)));
    }

    private JsonObject acceptedState(JsonObject response) {
        assertEquals("ACCEPTED", response.getString("code", null), response::toString);
        return response.get("state").asObject();
    }

    private SetupSession residentSession(SetupApplication application, String id) throws ReflectiveOperationException {
        var field = SetupApplication.class.getDeclaredField("sessions");
        field.setAccessible(true);
        return (SetupSession) ((Map<?, ?>) field.get(application)).get(id);
    }

    private static final class MemoryRecovery implements RecoveryRepository {
        private Record checkpoint;

        MemoryRecovery(Record checkpoint) { this.checkpoint = checkpoint; }

        @Override public Record find(String id) { return checkpoint; }
        @Override public boolean save(Record next, long expected) {
            assertEquals(checkpoint.generation, expected);
            assertEquals(expected + 1, next.generation);
            checkpoint = next;
            return true;
        }
    }
}
