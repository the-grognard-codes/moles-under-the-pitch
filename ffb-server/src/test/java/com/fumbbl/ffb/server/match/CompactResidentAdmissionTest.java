package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.db.JdbcRequestConnections;
import com.fumbbl.ffb.server.local.BrowserMatchTransport;
import com.fumbbl.ffb.server.match.worker.WorkerDeadline;
import com.fumbbl.ffb.server.match.worker.WorkerTask;
import com.fumbbl.ffb.server.match.worker.WorkerTiming;
import com.fumbbl.ffb.server.net.ServerCommunication;

import com.eclipsesource.json.JsonObject;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CompactResidentAdmissionTest {
    private static final long MIB = 1024 * 1024;
    private final CompactApplicationFixture storage = new CompactApplicationFixture();
    private final SetupSessionMovementTest.Fixture base = new SetupSessionMovementTest.Fixture();
    private final MatchService matches = mock(MatchService.class);
    private final Clock clock = mock(Clock.class);
    private long now = 1_000_000;
    private int sequence;
    private SetupApplication app;

    CompactResidentAdmissionTest() throws Exception {
        when(clock.millis()).thenAnswer(call -> now);
        app = application(128);
    }

    private SetupApplication application(int heapMiB) {
        return storage.application(base.server, matches, clock, new MatchMemoryBudget(heapMiB * MIB));
    }

    @Test void healthyResidentLoadsOnOneWorkerStayWithinTheExecutionBudget() throws Exception {
        String[] ids = {resident(5), resident(5)};
        var queue = new ServerCommunication(base.server);
        when(base.server.getCommunication()).thenReturn(queue);
        var worker = new Thread(queue);
        var transport = new BrowserMatchTransport(base.server);
        worker.start();
        int warmup = 50;
        long[] samples = new long[200];
        try {
            for (int index = 0; index < warmup + samples.length; index++) {
                var command = request(ids[index % ids.length], "load");
                var reply = new CompletableFuture<JsonObject>();
                assertTrue(transport.submit(() -> reply.complete(app.handle("home", command)), () -> { }));
                assertEquals("ACCEPTED", reply.get(5, TimeUnit.SECONDS).getString("code", null));
            }
        } finally {
            queue.shutdown();
            worker.join(5000);
            transport.destroy();
        }
        // Use the complete transport samples, including cleanup after the reply.
        var tasks = transport.getMetrics().toJson().get("workerTaskSamples").asArray();
        assertEquals(warmup + samples.length, tasks.size());
        for (int index = 0; index < samples.length; index++) {
            samples[index] = tasks.get(warmup + index).asObject().get("executionNanos").asLong();
        }
        Arrays.sort(samples);
        long p99 = samples[99 * samples.length / 100 - 1];
        System.out.printf("RESIDENT_LOAD samples=%d p99Nanos=%d maxNanos=%d%n", samples.length, p99, samples[samples.length - 1]);
        assertTrue(p99 <= TimeUnit.MILLISECONDS.toNanos(100));
    }

    @Test void reachingTheJdbcReserveBeforeApplyKeepsTheUnchangedSessionResident() throws Exception {
        String id = resident(5);
        var initial = storage.row(id);
        var command = request(id, "concede");
        var nanos = new AtomicLong();
        WorkerTiming timing = new WorkerTiming() {
            @Override public Scope span(Phase phase) {
                if (phase == Phase.SESSION_APPLY) nanos.set(1_850_000_000L);
                return EMPTY;
            }
        };
        try (var db = new JdbcRequestConnections("jdbc:mariadb://127.0.0.1:1/synthetic"
                + "?connectTimeout=500&socketTimeout=1500&sessionVariables=innodb_lock_wait_timeout=1",
                "synthetic", "synthetic")) {
            app.configureStorageAdmission(db::requireAvailable);
            try (var task = WorkerTask.enter(nanos::get, 0, timing)) {
                var result = app.handleWithOutcome("home", command);
                assertEquals("PERSISTENCE_FAILED", result.response().getString("code", null));
                assertFalse(result.publish());
                assertEquals(initial, storage.row(id));
                assertEquals(1, metric("residentSessions"));
            }
            try (var next = WorkerTask.enter(nanos::get, nanos.get(), WorkerTiming.NONE)) {
                assertResident(id);
                assertTrue(app.handleWithOutcome("home", command).publish());
                assertEquals(initial.revision() + 1, storage.row(id).revision());
            }
            assertEquals(0, db.connectionAttempts());
        }
    }

    @Test void expiryAfterNativeApplyDiscardsTheCandidateAndAllowsOneDurableRetry() throws Exception {
        String id = resident(5);
        var initial = storage.row(id);
        var command = request(id, "concede");
        AtomicLong nanos = new AtomicLong();
        WorkerTiming timing = new WorkerTiming() {
            @Override public Scope span(Phase phase) {
                return phase == Phase.SESSION_APPLY ? () -> nanos.set(WorkerDeadline.REQUEST_BUDGET_NANOS) : EMPTY;
            }
        };
        try (var task = WorkerTask.enter(nanos::get, 0, timing)) {
            var result = app.handleWithOutcome("home", command);
            assertEquals("PERSISTENCE_FAILED", result.response().getString("code", null));
            assertFalse(result.publish());
            assertEquals(initial, storage.row(id));
            assertEquals(0, metric("residentSessions"));
        }
        try (var next = WorkerTask.enter(nanos::get, nanos.get(), WorkerTiming.NONE)) {
            assertEquals(initial.revision(), load(id).getInt("revision", -1));
            assertTrue(app.handleWithOutcome("home", command).publish());
            var committed = storage.row(id);
            assertEquals(initial.revision() + 1, committed.revision());
            var duplicate = app.handleWithOutcome("home", command);
            assertTrue(duplicate.response().getBoolean("duplicate", false));
            assertFalse(duplicate.publish());
            assertEquals(committed, storage.row(id));
        }
    }

    @Test void expiredMaintenanceLeavesRecoveryPendingForTheNextWorkerTask() throws Exception {
        String id = unknownWrite(5);
        try (var task = WorkerTask.enter(() -> WorkerDeadline.REQUEST_BUDGET_NANOS, 0, WorkerTiming.NONE)) {
            assertTrue(app.expireDecisions().isEmpty());
        }
        try (var next = WorkerTask.enter(() -> 0, 0, WorkerTiming.NONE)) {
            assertTrue(app.expireDecisions().containsKey(id));
            assertTrue(app.expireDecisions().isEmpty());
        }
    }

    @Test void pendingReactionsPreventCheckpointEviction() throws Exception {
        assertRefused(reaction(), reaction());
    }

    @Test void pendingClockCheckAloneProtectsTheSecondResident() throws Exception {
        assertRefused(reaction(), clockCheck());
    }

    private void assertRefused(String first, String second) throws Exception {
        String actor = growingMatch();
        var committed = storage.row(actor);
        var outcome = concede(actor);
        assertEquals("ACTIVATION_LIMIT", outcome.response().getString("code", null));
        assertFalse(outcome.publish());
        assertEquals(committed.generation(), storage.row(actor).generation());
        assertEquals(committed.revision(), storage.row(actor).revision());
        assertEquals(2, metric("residentSessions"));
        assertEquals(0, metric("memoryEvictions"));
        assertResident(first, second);
        long restores = metric("restoredSessions");
        storage.reportSnapshotBytes(actor, 5 * MIB);
        assertEquals(committed.revision(), load(actor).getInt("revision", -1));
        assertEquals(restores + 1, metric("restoredSessions"));
    }

    @Test void admissionRefusalConsumesTheInjectedUnknownWrite() throws Exception {
        String id = resident(5);
        storage.reportSnapshotBytes(id, 13 * MIB);
        storage.unknownNextWrite(id);
        assertEquals("ACTIVATION_LIMIT", concede(id).response().getString("code", null));

        storage.reportSnapshotBytes(id, 5 * MIB);
        var next = app.handle("home", request(id, "saveRequest"));
        assertEquals("ACCEPTED", next.getString("code", null));
        assertEquals(2, storage.row(id).generation());
    }

    @Test void sameCheckpointSucceedsWithoutPins() throws Exception {
        resident(5);
        resident(5);
        String actor = growingMatch();
        var result = concede(actor);
        assertEquals("ACCEPTED", result.response().getString("code", null));
        assertTrue(result.publish());
        assertEquals(1, storage.row(actor).revision());
        assertEquals(1, metric("memoryEvictions"));
    }

    // Three 5 MiB snapshots use 80.75 MiB. Growing one to 8 needs 104.75 of 96 MiB.
    private String growingMatch() throws Exception {
        String actor = resident(5);
        storage.reportSnapshotBytes(actor, 8 * MIB);
        return actor;
    }

    @Test void newerCompletedMatchGoesBeforeOlderActiveMatch() throws Exception {
        String active = resident(7);
        now++;
        String completed = resident(7);
        assertTrue(concede(completed).publish());
        assertTrue(storage.row(completed).terminal());
        String incoming = resident(7);
        assertEquals(1, metric("memoryEvictions"));
        assertEquals(2, metric("residentSessions"));
        assertResident(active, incoming);
    }

    @Test void probeAdmissionEvictsIdleMatchBeforePeriodicCleanup() throws Exception {
        String probe = unknownWrite(5);
        String active = resident(5);
        now++;
        resident(5); // Idle at the exact cutoff.
        now += Duration.ofMinutes(29).toMillis();
        load(active);
        // A newer completion outranks every recent engine, but ties with the older idle one.
        String completed = resident(5);
        assertTrue(concede(completed).publish());
        now += Duration.ofMinutes(1).toMillis();
        // Ordinary loads sweep idle sessions first. Probes run before that sweep.
        assertEquals(Set.of(probe), app.expireDecisions().keySet());
        assertEquals(1, metric("memoryEvictions"));
        assertEquals(0, metric("idleReleases"));
        assertEquals(3, metric("residentSessions"));
        assertResident(active, completed, probe);
    }

    @Test void twelveCheckpointsShareOneSnapshotReserve() throws Exception {
        app = application(768);
        var ids = List.of(resident(25), resident(25), resident(25));
        for (int round = 0; round < 2; round++) {
            for (String id : ids) {
                var state = checkpoint(id, request(id, "saveRequest"));
                checkpoint(id, request(id, "saveCancel").add("proposalId", state.get("saveResume").asObject().get("proposalId")));
            }
        }
        for (String id : ids) assertEquals(5, storage.row(id).generation());
    }

    private JsonObject checkpoint(String id, JsonObject request) {
        var reply = app.handle("home", request);
        assertEquals("ACCEPTED", reply.getString("code", null));
        assertEquals(3, metric("residentSessions"));
        assertEquals(100 * MIB, metric("workingReserveBytes"));
        assertEquals(0, metric("memoryEvictions"));
        return reply.get("state").asObject();
    }

    @Test void detachedProbesReserveBytesAndCanReuseTheirOwnSlotsAtCapacity() throws Exception {
        app = application(768);
        for (int i = 0; i < 30; i++) resident(1);
        long retained = metric("retainedBudgetBytes");
        String first = unknownWrite(1);
        String second = unknownWrite(1);
        assertEquals(30, metric("residentSessions"));
        assertEquals(retained + 2 * MIB, metric("retainedBudgetBytes"));
        String extra = seed(1);
        assertEquals("ACTIVATION_LIMIT", app.handle("home", request(extra, "load")).getString("code", null));
        assertEquals(1, metric("capacityRejections"));
        assertEquals(0, load(first).getInt("revision", -1));
        assertEquals(Set.of(first, second), app.expireDecisions().keySet());
        assertEquals(32, metric("residentSessions"));
        assertEquals(1, metric("capacityRejections"));
        assertTrue(app.expireDecisions().isEmpty());
    }

    @Test void refusedProbeBacksOffUntilClockCheckClears() throws Exception {
        String probe = unknownWrite(8);
        String reaction = reaction();
        String clockPin = clockCheck();
        long generation = storage.row(clockPin).generation();
        // The first pass refuses the probe, then services the clock pin.
        var first = app.expireDecisions();
        assertFalse(first.containsKey(probe));
        assertEquals(generation + 1, storage.row(clockPin).generation());
        assertEquals(0, metric("memoryEvictions"));
        now += 199;
        assertTrue(app.expireDecisions().isEmpty());
        now++;
        var repaired = app.expireDecisions();
        assertEquals(Set.of(probe), repaired.keySet());
        assertEquals(storage.row(probe).revision(), repaired.get(probe).state().getInt("revision", -1));
        assertEquals(1, metric("memoryEvictions"));
        assertResident(probe, reaction);
        now += 5000;
        assertTrue(app.expireDecisions().isEmpty());
    }

    @Test void lobbyHistoryAndChatDoNotAdmitColdEngines() throws Exception {
        String first = resident(7);
        String second = resident(7);
        String id = base.document.matchId;
        register(base.document, base.session, 7);
        storage.stubReads(base.session);
        var ids = List.of(id);
        when(matches.browseDocuments(eq(ids), any())).thenReturn(Map.of(id, base.document));
        var before = app.lifecycleMetrics();
        assertEquals(base.document, app.browseDocument(id));
        assertEquals(base.document, app.browseDocuments(ids, new LobbyReadBudget()).get(id));
        assertTrue(app.browseStates(ids, new LobbyReadBudget()).containsKey(id));
        assertEquals(1, app.matchRecordPage(id, 0, 1).get("records").asArray().size());
        assertTrue(app.seekMatchRecords(id, 0, 1).get("keyframe").isObject());
        assertEquals(1, app.transcriptPage(id, 0, 1).get("records").asArray().size());
        assertEquals(0, app.chatPage(id, 0, 1).getInt("total", -1));
        assertEquals(before, app.lifecycleMetrics());
        assertResident(first, second);
    }

    private String unknownWrite(int size) throws Exception {
        String id = resident(size);
        var row = storage.row(id);
        storage.unknownNextWrite(id);
        var result = concede(id);
        assertEquals("MATCH_OUTCOME_UNKNOWN", result.response().getString("code", null));
        assertFalse(result.publish());
        assertEquals(row, storage.row(id));
        return id;
    }

    private String reaction() throws Exception {
        var fixture = new SetupSessionMovementTest.Fixture(0, true, null, nextId());
        ReactiveDecisionFixture.pendingStandFirm(fixture);
        assertFalse(fixture.session.expireReactiveDecision(now));
        fixture.session.startSaveResumeRetention(now);
        assertTrue(fixture.session.hasPendingReactiveDecision());
        register(fixture.document, fixture.session, 5);
        load(fixture.document.matchId);
        return fixture.document.matchId;
    }

    private String clockCheck() throws Exception {
        var fixture = new SetupSessionMovementTest.Fixture(0, false, "home", nextId());
        assertFalse(fixture.session.hasPendingReactiveDecision());
        assertTrue(fixture.session.engine().needsHumanDecisionClockUpdate());
        register(fixture.document, fixture.session, 5);
        app.spectatorView(fixture.document.matchId);
        return fixture.document.matchId;
    }

    private String nextId() {
        return new UUID(0, ++sequence + 100).toString();
    }

    private String resident(int size) throws Exception {
        String id = seed(size);
        load(id);
        return id;
    }

    private String seed(int size) throws Exception {
        var document = new MatchDocument(nextId(), 3, "away", MatchDocument.Lifecycle.ACTIVATED,
            base.document.home, base.document.away);
        var session = new CompactSessionFixture(base.server, document, -sequence, true, true);
        session.startSaveResumeRetention(now);
        register(document, session, size);
        return document.matchId;
    }

    private void register(MatchDocument document, CompactSessionFixture session, int size) throws Exception {
        when(matches.load("home", document.matchId)).thenReturn(new MatchService.Result(document, false));
        storage.seed(session);
        storage.reportSnapshotBytes(document.matchId, size * MIB);
    }

    private void assertResident(String... ids) {
        long before = metric("restoredSessions");
        for (String id : ids) load(id);
        assertEquals(before, metric("restoredSessions"));
    }

    private long metric(String name) {
        return app.lifecycleMetrics().get(name).asLong();
    }

    private JsonObject load(String id) {
        var reply = app.handle("home", request(id, "load"));
        assertEquals("ACCEPTED", reply.getString("code", null));
        return reply.get("state").asObject();
    }

    private SetupApplication.HandleOutcome concede(String id) {
        return app.handleWithOutcome("home", request(id, "concede"));
    }

    private JsonObject request(String id, String operation) {
        var request = new JsonObject().add("version", 1).add("type", "setup").add("operation", operation)
            .add("matchId", id).add("requestId", operation + "-" + storage.row(id).generation());
        if (!"load".equals(operation)) request.add("expectedRevision", storage.row(id).revision());
        return request;
    }
}
