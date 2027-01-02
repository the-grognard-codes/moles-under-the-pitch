package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.server.CoachParityVerifier;
import com.fumbbl.ffb.server.db.ContractDatabase;
import com.fumbbl.ffb.server.db.JdbcConnections.CommitNotStarted;
import com.fumbbl.ffb.server.db.JdbcRequestConnections;
import com.fumbbl.ffb.server.factory.SequenceGeneratorFactory;
import com.fumbbl.ffb.server.local.BrowserConnection;
import com.fumbbl.ffb.server.local.BrowserV2Adapter;
import com.fumbbl.ffb.server.local.CaptureRequestProbe;
import com.fumbbl.ffb.server.local.StateSyncWorker;
import com.fumbbl.ffb.server.match.command.PreparationCommand;
import com.fumbbl.ffb.server.match.worker.WorkerDeadline;
import com.fumbbl.ffb.server.match.worker.WorkerTask;
import com.fumbbl.ffb.server.match.worker.WorkerTiming;
import com.fumbbl.ffb.server.step.IStepLabel;
import com.fumbbl.ffb.server.step.generator.EndGame;
import com.fumbbl.ffb.server.step.generator.SequenceGenerator;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CompactMatchStoreTest {
    private static final String URL = ContractDatabase.url("COMPACT_MATCH_TEST_JDBC_URL");
    private static final String PASSWORD = System.getenv("COMPACT_MATCH_TEST_JDBC_PASSWORD");
    private static final String COACH = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    private static final String SPECTATOR = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
    private final AtomicReference<String> fault = new AtomicReference<>();
    private final AtomicReference<Connection> held = new AtomicReference<>();
    private record LockProbe(String sql, CountDownLatch ready) { }
    private final AtomicReference<LockProbe> nextLock = new AtomicReference<>();
    private final AtomicBoolean admit = new AtomicBoolean(true);
    private BogrukEngineFixture fixture;
    private MatchService matches;
    private String id;
    private boolean schema;
    private final CompactMatchStore store = new CompactMatchStore(this::connection, () -> admit.get() ? CompactMatchStore.RESERVATION_BYTES : 0);

    private static Connection direct() throws SQLException {
        return DriverManager.getConnection(URL, ContractDatabase.user(), PASSWORD);
    }

    // Interpose at the driver's acknowledgement boundary. All SQL runs on real InnoDB connections.
    private Connection connection() throws SQLException {
        Connection db = direct();
        var writing = new AtomicBoolean();
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
            (proxy, method, args) -> {
                if ("close".equals(method.getName()) && held.get() == db) return null;
                LockProbe probe = nextLock.get();
                if (probe != null && "prepareStatement".equals(method.getName())
                    && ((String) args[0]).startsWith(probe.sql())) probe.ready().countDown();
                if ("prepareStatement".equals(method.getName()) && ((String) args[0]).startsWith("UPDATE compact_state"))
                    writing.set(true);
                if ("commit".equals(method.getName())) {
                    String mode = fault.getAndUpdate(current -> "hold-write".equals(current) && !writing.get() ? current : null);
                    if ("refuse".equals(mode)) throw new CommitNotStarted();
                    if ("hold".equals(mode) || writing.get() && "hold-write".equals(mode)) {
                        held.set(db);
                        throw new SQLException("Lost acknowledgement while writer is still active");
                    }
                    if ("die-before".equals(mode)) Runtime.getRuntime().halt(41);
                    if ("die-after".equals(mode)) { db.commit(); Runtime.getRuntime().halt(42); }
                }
                try { return method.invoke(db, args); }
                catch (InvocationTargetException e) { throw e.getCause(); }
            });
    }

    @BeforeAll static void requireTestDatabase() {
        assumeTrue(URL != null && PASSWORD != null, "Dedicated compact match schema required");
        assertTrue(ContractDatabase.provisioned() || URL.matches("jdbc:mariadb://127\\.0\\.0\\.1:[0-9]+/(mutp_compact_match|ffb_compact_match_test)"));
    }

    @BeforeEach void setup() throws Exception {
        try (Connection db = direct(); var sql = db.createStatement(); var rows = sql.executeQuery("SHOW TABLES")) {
            assertFalse(rows.next(), "An empty dedicated compact-match schema is required");
        }
        schema = true;
        execute("CREATE TABLE ffb_local_schema (version INT PRIMARY KEY)");
        execute("INSERT INTO ffb_local_schema VALUES (11)");
        schemaResource("/local-schema/012-compact-match.sql");
        schemaResource("/local-schema/013-compact-playable-until.sql");
        initEngine();
        try (var ddl = getClass().getResourceAsStream("/local-schema/003-prepared-matches.sql")) {
            execute(new String(ddl.readAllBytes(), StandardCharsets.UTF_8));
        }
        try (var db = direct(); var insert = db.prepareStatement("INSERT INTO ffb_prepared_matches VALUES (?,3,?)")) {
            insert.setString(1, id);
            insert.setString(2, new MatchJson().encodeText(fixture.document));
            insert.executeUpdate();
        }
        assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, 0, fixture.session.engine(), null, () -> {}));
    }

    private void initEngine() throws Exception {
        fixture = new BogrukEngineFixture("Human", "Orc", 43, true, BogrukEngineFixture.Mode.FORMAT4);
        id = fixture.document.matchId;
        matches = mock(MatchService.class);
        var activated = new MatchService.Result(fixture.document, false);
        when(matches.load(anyString(), anyString())).thenReturn(activated);
    }

    private void execute(String sql) throws SQLException {
        try (Connection db = direct(); var statement = db.createStatement()) { statement.execute(sql); }
    }

    @AfterEach void cleanup() throws Exception {
        if (held.get() != null) held.getAndSet(null).close();
        if (fixture != null) fixture.close();
        if (schema) execute("DROP TABLE IF EXISTS compact_chat, compact_receipt, compact_record, compact_state, ffb_prepared_matches, ffb_v2_match_members, ffb_local_schema");
    }

    private SetupApplication worker() {
        return worker(Clock.systemUTC());
    }

    private SetupApplication worker(Clock clock) {
        return SetupApplication.compactForTests(fixture.server, matches, clock, store);
    }

    private JsonObject request(String key, String operation) {
        JsonObject request = new JsonObject().add("version", 1).add("type", "setup").add("matchId", id)
            .add("requestId", key).add("operation", operation);
        if (!"load".equals(operation) && !"concessionStatus".equals(operation)) request.add("expectedRevision", 0);
        return request;
    }

    private SetupApplication liveWorker() {
        return SetupApplication.forLiveMatches(fixture.server, matches, this::connection, Clock.systemUTC(),
            new MatchMemoryBudget(), new MatchSafetyJournal(MatchSafetyJournal.Tracking.DISABLED));
    }

    @Test void liveWorkerRefusesLegacyAndUnknownStorageOnColdReads() throws Exception {
        String legacy = "00000000-0000-0000-0000-000000000024";
        var base = fixture.document;
        var published = new MatchDocument(legacy, 3, "away", MatchDocument.Lifecycle.ACTIVATED, base.home, base.away);
        when(matches.load("home", legacy)).thenReturn(new MatchService.Result(published, false));
        var app = liveWorker();
        assertEquals("RECOVERY_UNSUPPORTED", app.handle("home", request("load", "load").set("matchId", legacy)).getString("code", null));
        assertEquals("RECOVERY_UNSUPPORTED", assertThrows(MatchService.Failure.class, () -> app.matchRecordPage(legacy, 0, 1)).code);
        assertEquals("RECOVERY_UNSUPPORTED", assertThrows(MatchService.Failure.class, () -> app.chatPage(legacy, 0, 1)).code);
        var oldResult = new MatchResultJson.Query("result", legacy, MatchResultJson.Kind.METADATA);
        assertEquals("RECOVERY_UNSUPPORTED", new MatchResultJson().read(app, "home", oldResult).code());
        oldResult = new MatchResultJson.Query("result", legacy, MatchResultJson.Kind.RETIRED_REPLAY);
        assertEquals("REPLAY_UNSUPPORTED", new MatchResultJson().read(app, "home", oldResult).code());
        assertFalse(store.contains(legacy));
        execute("UPDATE compact_state SET storage_version=3");
        assertEquals("RECOVERY_UNSUPPORTED", app.handle("home", request("load", "load")).getString("code", null));
    }

    @Test void liveActivationRefusesAPublishedLegacyMatch() throws Exception {
        String legacy = "10000000-0000-0000-0000-000000000024";
        var base = fixture.document;
        var published = new MatchDocument(legacy, 3, "away", MatchDocument.Lifecycle.ACTIVATED, base.home, base.away);
        when(matches.load("home", legacy)).thenReturn(new MatchService.Result(published, false));
        var app = liveWorker();
        var activate = new PreparationCommand.Activate("activate", legacy, 2);
        assertEquals("RECOVERY_UNSUPPORTED", app.activate("home", activate).code());
        assertFalse(store.contains(legacy));
    }

    @Test void activationStagesTheFormatAndSeedBeforePublishingThePreparedMatch() throws Exception {
        String fresh = "00000000-0000-0000-0000-000000000022";
        var base = fixture.document;
        var pending = new MatchDocument(fresh, 2, "away", MatchDocument.Lifecycle.AWAITING_SETUP, base.home, base.away);
        when(matches.load("home", fresh)).thenReturn(new MatchService.Result(pending, false));
        when(matches.activate("home", "activate", fresh, 2)).thenAnswer(invocation -> {
            assertEquals(1, store.load(fresh, null, null).generation());
            return new MatchService.Result(pending.activated("home\nactivate", "activate|" + fresh + "|2"), false);
        });
        var activate = new PreparationCommand.Activate("activate", fresh, 2);
        assertEquals("ACCEPTED", liveWorker().activate("home", activate).code());
        try (var db = direct(); var q = db.prepareStatement("SELECT storage_version,revision,keyframe IS NOT NULL "
            + "FROM compact_state JOIN compact_record USING(match_id,revision) WHERE match_id=?")) {
            q.setString(1, fresh);
            try (var row = q.executeQuery()) {
                assertTrue(row.next());
                assertEquals(4, row.getInt(1));
                assertEquals(0, row.getInt(2));
                assertTrue(row.getBoolean(3));
            }
        }
    }

    private String activateAnother(SetupApplication app, int suffix) throws Exception {
        String fresh = "10000000-0000-0000-0000-%012d".formatted(suffix);
        var base = fixture.document;
        var pending = new MatchDocument(fresh, 2, "away", MatchDocument.Lifecycle.AWAITING_SETUP, base.home, base.away);
        when(matches.load("home", fresh)).thenReturn(new MatchService.Result(pending, false));
        when(matches.activate("home", "activate", fresh, 2)).thenReturn(
            new MatchService.Result(pending.activated("home\nactivate", "activate|" + fresh + "|2"), false));
        var activate = new PreparationCommand.Activate("activate", fresh, 2);
        return app.activate("home", activate).code();
    }

    private void fillAdmission() throws SQLException {
        execute("INSERT INTO compact_state SELECT CONCAT('filler-',seq),4,1,0,'','', '', '{}',0,FALSE,9223372036854775807 "
            + "FROM seq_1_to_1023");
    }

    @Test void finishingAtCapacityReleasesOneSlotAndRetainsTheHistory() throws Exception {
        fillAdmission();
        var app = worker();
        assertEquals("RETENTION_LIMIT", activateAnother(app, 1));
        assertEquals("ACCEPTED", app.handle("home", request("finish", "concede")).getString("code", null));
        assertEquals("ACCEPTED", activateAnother(app, 1));
        assertEquals("RETENTION_LIMIT", activateAnother(app, 2));
        try (var db = direct()) { new CompactHistoryAudit().verify(db, id); }
    }

    private long suspendAtCapacity(SetupApplication app) throws Exception {
        fillAdmission();
        var proposed = app.handle("home", request("save", "saveRequest")).get("state").asObject().get("saveResume").asObject();
        assertEquals("ACCEPTED", app.handle("away", request("accept", "saveAccept").add("proposalId", proposed.get("proposalId")))
            .getString("code", null));
        return store.summaries(List.of(id), new LobbyReadBudget()).get(id).summary().playableUntil();
    }

    @Test void untouchedExpiryFreesItsSlotAndClockRollbackCannotReviveIt() throws Exception {
        var clock = mock(Clock.class);
        long started = System.currentTimeMillis();
        var now = new AtomicLong(started);
        when(clock.millis()).thenAnswer(call -> now.get());
        var app = worker(clock);
        long until = suspendAtCapacity(app);
        now.set(until - 1);
        assertEquals("RETENTION_LIMIT", activateAnother(app, 1));
        now.set(until);
        assertEquals("ACCEPTED", activateAnother(app, 1));
        now.set(started);
        assertEquals("MATCH_ABANDONED", app.handle("home", request("load", "load")).getString("code", null));
        var restarted = worker(clock);
        assertEquals("RETENTION_LIMIT", activateAnother(restarted, 2));
        assertEquals("ACCEPTED", restarted.handle("home", request("resume", "resumeRequest")).getString("code", null));
        assertEquals(1, store.openHistory(id).recordPage(0, 1).getInt("total", -1));
    }

    @Test void recordedAbandonmentFreesOneSlotAndKeepsPreparationActivated() throws Exception {
        var app = worker();
        long until = suspendAtCapacity(app);
        var expired = worker(Clock.fixed(Instant.ofEpochMilli(until), ZoneOffset.UTC));
        assertEquals("MATCH_ABANDONED", expired.handle("home", request("resume", "resumeRequest")).getString("code", null));
        assertEquals("ACCEPTED", activateAnother(expired, 1));
        assertEquals(3, new JdbcMatchRepository(this::connection).find(id).documentVersion);
        assertEquals(1, store.openHistory(id).recordPage(0, 1).getInt("total", -1));
    }

    @Test void unknownRenewalStillOccupiesItsSlotAtExpiry() throws Exception { renewalAtExpiry(true); }
    @Test void rolledBackRenewalReleasesItsSlotAfterReconciliation() throws Exception { renewalAtExpiry(false); }

    private void renewalAtExpiry(boolean committed) throws Exception {
        var clock = mock(Clock.class);
        var now = new AtomicLong(System.currentTimeMillis());
        when(clock.millis()).thenAnswer(call -> now.get());
        var app = worker(clock);
        long until = suspendAtCapacity(app);
        now.set(until - 1);
        var proposal = app.handle("home", request("resume", "resumeRequest")).get("state").asObject().get("saveResume").asObject();
        fault.set("hold");
        assertEquals("MATCH_OUTCOME_UNKNOWN", app.handle("away", request("renew", "resumeAccept").add("proposalId", proposal.get("proposalId")))
            .getString("code", null));
        now.set(until);
        assertEquals("RETENTION_LIMIT", activateAnother(app, 1));
        try (var writer = held.getAndSet(null)) {
            if (committed) writer.commit(); else writer.rollback();
        }
        app.expireDecisions();
        assertEquals(committed ? "RETENTION_LIMIT" : "ACCEPTED", activateAnother(app, 1));
    }

    @Test void refusedTerminalCommitCanBeRetriedExactlyOnce() throws Exception {
        var app = worker();
        app.handle("home", request("load", "load"));
        fault.set("refuse");
        var req = request("finish", "concede");
        assertEquals("PERSISTENCE_FAILED", app.handle("home", req).getString("code", null));
        assertEquals(3, new JdbcMatchRepository(this::connection).find(id).documentVersion);
        assertNull(store.receipt(id, "home", "finish"));
        assertEquals("ACCEPTED", worker().handle("home", req).getString("code", null));
        assertTrue(worker().handle("home", req).getBoolean("duplicate", false));
        try (var db = direct()) { new CompactHistoryAudit().verify(db, id); }
    }

    @Test void unsupportedContractsNeverExecuteOrRewriteTheSavedMatch() throws Exception {
        var original = store.load(id, null, null);
        for (String change : List.of("'$.engineVersion','future'", "'$.snapshotVersion',99",
                "'$.snapshotVersion',99,'$.engineVersion','future'", "'$.mode','unknown'",
                "'$.configurationId',REPEAT('a',64)", "'$.recordVersion',99")) {
            try (var db = direct(); var update = db.prepareStatement("UPDATE compact_state SET snapshot=JSON_SET(?," + change + ")")) {
                update.setString(1, original.snapshot());
                assertEquals(1, update.executeUpdate());
            }
            refreshSnapshotChecksum();
            String before = store.load(id, null, null).snapshot();
            assertEquals("RECOVERY_UNSUPPORTED", worker().handle("home", request("load", "load")).getString("code", null), change);
            var after = store.load(id, null, null);
            assertEquals(original.generation(), after.generation());
            assertEquals(before, after.snapshot());
            assertEquals(1, store.openHistory(id).recordPage(0, 1).getInt("total", -1));
        }
    }

    /** Include every durable column, including the private dice cursor and receipt diagnostics. */
    private List<String> evidence() throws SQLException {
        var result = new ArrayList<String>();
        try (var db = direct(); var sql = db.createStatement()) {
            for (var table : List.of("ffb_prepared_matches", "compact_state", "compact_record", "compact_receipt")) {
                try (var rows = sql.executeQuery("SELECT * FROM " + table + " ORDER BY 1,2,3")) {
                    while (rows.next()) {
                        result.add(table);
                        for (int column = 1; column <= rows.getMetaData().getColumnCount(); column++) {
                            Object value = rows.getObject(column);
                            result.add(value instanceof byte[] bytes ? HexFormat.of().formatHex(bytes) : rows.getString(column));
                        }
                    }
                }
            }
        }
        return result;
    }

    private void unchanged(String code, SetupApplication app, JsonObject command) throws SQLException {
        var before = evidence();
        var outcome = app.handleWithOutcome("home", command);
        assertFalse(outcome.publish());
        assertEquals(code, outcome.response().getString("code", ""), command::toString);
        assertTrue(outcome.response().get("state").isNull());
        assertEquals(before, evidence());
    }

    @Test void exactRetryAndConflictAreIndependentOfNativeAndPublicDamage() throws Exception {
        var app = worker();
        var input = request("first", "saveRequest");
        assertEquals("ACCEPTED", app.handle("home", input).getString("code", null));
        for (String damage : List.of("snapshot=JSON_SET(snapshot,'$.engineVersion','other')",
            "snapshot=JSON_SET(snapshot,'$.native',false)", "snapshot='{}'")) {
            execute("UPDATE compact_state SET " + damage);
            refreshSnapshotChecksum();
            var before = evidence();
            var reader = worker();
            var retry = reader.handleWithOutcome("home", input);
            assertFalse(retry.publish());
            assertTrue(retry.response().getBoolean("duplicate", false), retry.response()::toString);
            assertEquals("ACCEPTED", retry.response().getString("code", null));
            assertEquals(0, retry.response().getInt("acceptedRevision", -1));
            assertTrue(retry.response().get("state").isNull());
            unchanged("REQUEST_ID_REUSED", reader, request("first", "confirm"));
            assertFalse(reader.handle("away", input).getBoolean("duplicate", false));
            assertEquals(before, evidence());
        }
        execute("UPDATE compact_state SET storage_version=99");
        unchanged("RECOVERY_UNSUPPORTED", worker(), input);
    }

    @Test void malformedReceiptsNeverExecuteOrProjectTheirContents() throws Exception {
        var input = request("first", "saveRequest");
        assertEquals("ACCEPTED", worker().handle("home", input).getString("code", null));
        var receipt = store.receipt(id, "home", "first");
        for (var damage : List.of("revision=-1", "revision=99", "code='private'", "errors='[]'",
            "fingerprint='truncated'", "code='ILLEGAL_SETUP',errors='[123]'", "code='ILLEGAL_SETUP',errors='[\"private\"]'")) {
            execute("UPDATE compact_receipt SET revision=0,code='ACCEPTED',errors=NULL,fingerprint='" + receipt.fingerprint() + "'");
            execute("UPDATE compact_receipt SET " + damage);
            unchanged("RECOVERY_CORRUPT", worker(), input);
        }
    }

    @Test void retainedConcessionRejectsDamageEvenWithAValidSnapshotChecksum() throws Exception {
        var original = store.load(id, null, null);
        var concede = request("close", "concede");
        for (var change : List.of("'$.recordedView.homeScore',7", "'$.lastRecordTime',0",
            "'$.recordedView.players',false", "'$.frozen.homeOwner','away'", "'$.historyBoundary.chatCount',-1",
            "'$.modeVersion',false", "'$.writerBuild','broken'")) {
            try (var db = direct(); var sql = db.prepareStatement(
                "UPDATE compact_state SET snapshot=JSON_SET(?,'$.engineVersion','other'," + change + ")")) {
                sql.setString(1, original.snapshot());
                sql.executeUpdate();
            }
            refreshSnapshotChecksum();
            unchanged("RECOVERY_CORRUPT", worker(), concede);
        }
        execute("UPDATE compact_state SET snapshot=JSON_SET(snapshot,'$.writerBuild',REPEAT('a',64),'$.mode','missing')");
        refreshSnapshotChecksum();
        unchanged("RECOVERY_UNSUPPORTED", worker(), concede);
        execute("UPDATE compact_state SET snapshot=JSON_SET(snapshot,'$.mode','standard')");
        refreshSnapshotChecksum();
        unchanged("STALE_REVISION", worker(), new JsonObject(concede).set("expectedRevision", 1));
        execute("UPDATE compact_state SET playable_until=1000");
        unchanged("MATCH_ABANDONED", worker(Clock.fixed(Instant.ofEpochMilli(1000), ZoneOffset.UTC)), concede);
        execute("UPDATE compact_state SET storage_version=99");
        unchanged("RECOVERY_UNSUPPORTED", worker(), concede);
    }

    @Test void incompatibleEngineDoesNotHideAMissingRecordVersionFromRetainedClosure() throws Exception {
        execute("UPDATE compact_state SET snapshot=JSON_REMOVE(JSON_SET(snapshot,'$.engineVersion','other'),'$.recordVersion')");
        refreshSnapshotChecksum();
        unchanged("RECOVERY_CORRUPT", worker(), request("status", "concessionStatus"));
        unchanged("RECOVERY_CORRUPT", worker(), request("close", "concede"));
    }

    @Test void missingVersionIsDamageAndCannotBeGuessedFromThePayload() throws Exception {
        execute("UPDATE compact_state SET snapshot=JSON_REMOVE(snapshot,'$.snapshotVersion')");
        refreshSnapshotChecksum();
        unchanged("RECOVERY_CORRUPT", worker(), request("load", "load"));
        unchanged("RECOVERY_CORRUPT", worker(), request("close", "concede"));
    }

    @Test void damagedNativeStateCannotResumeButVerifiedHistoryCanClose() throws Exception {
        execute("UPDATE compact_state SET snapshot=JSON_SET(snapshot,'$.native',false)");
        refreshSnapshotChecksum();
        unchanged("RECOVERY_CORRUPT", worker(), request("load", "load"));
        assertTrue(worker().handleWithOutcome("home", request("end", "concede")).publish());
    }

    @Test void residentConcessionStillRequiresTheStoredBaselineAndBinding() throws Exception {
        var app = worker();
        assertEquals("ACCEPTED", app.handle("home", request("load", "load")).getString("code", null));
        var close = request("close", "concede");
        execute("UPDATE compact_record SET keyframe=NULL");
        unchanged("RECOVERY_CORRUPT", app, close);
        when(fixture.server.rulesResolver()).thenReturn(new MatchRulesResolver(mock(MatchRulesResolver.Lookup.class)));
        unchanged("RECOVERY_UNSUPPORTED", app, close);
    }

    @Test void staleResidentConcessionReloadsTheOtherWritersRevision() throws Exception {
        var resident = worker();
        var writer = worker();
        var view = resident.handle("home", request("load", "load")).get("state").asObject();
        var role = view.getString("actor", null);
        var offer = writer.handle(role, request("offer", "load")).get("state").asObject();
        var decision = fixture.recordedDecision(offer, "advance", 0);
        assertEquals("ACCEPTED", writer.handle(role, decision).getString("code", null));
        unchanged("STALE_REVISION", resident, request("close", "concede"));
        var current = resident.handle("home", request("reload", "load")).get("state").asObject();
        assertEquals(1, current.getInt("revision", -1));
        var close = request("retry", "concede").set("expectedRevision", 1);
        assertTrue(resident.handleWithOutcome("home", close).publish());
        assertTrue(store.load(id, null, null).terminal());
    }

    @Test void unknownKeyframeVersionBlocksConcession() throws Exception {
        var concede = request("close", "concede");
        execute("UPDATE compact_record SET keyframe=JSON_SET(keyframe,'$.formatVersion',99)");
        unchanged("RECOVERY_UNSUPPORTED", worker(), concede);
    }

    @Test void damagedRecordsBlockNativeAndRetainedConcession() throws Exception {
        var concede = request("close", "concede");
        execute("UPDATE compact_record SET record_json=JSON_SET(record_json,'$.formatVersion',99)");
        unchanged("RECOVERY_UNSUPPORTED", worker(), concede);
        execute("UPDATE compact_state SET snapshot=JSON_SET(snapshot,'$.engineVersion','other')");
        refreshSnapshotChecksum();
        unchanged("RECOVERY_UNSUPPORTED", worker(), concede);
        execute("UPDATE compact_record SET record_json=JSON_SET(record_json,'$.formatVersion',4,'$.at',1)");
        unchanged("RECOVERY_CORRUPT", worker(), concede);
        unchanged("RECOVERY_CORRUPT", worker(), request("status", "concessionStatus"));
        execute("UPDATE compact_record SET record_json='invalid'");
        unchanged("RECOVERY_CORRUPT", worker(), concede);
    }

    @Test void verifiedRecordedFactsAllowConcessionAndResultWithoutTheOriginalEngine() throws Exception {
        var service = new MatchService(new JdbcMatchRepository(CompactMatchStoreTest::direct), null, null);
        var reader = SetupApplication.compactForTests(fixture.server, service, Clock.systemUTC(), store);
        var endpoint = new MatchResultJson();
        var query = new MatchResultJson.Query("result", id, MatchResultJson.Kind.WITH_HISTORY);
        execute("UPDATE compact_state SET snapshot=JSON_SET(snapshot,'$.engineVersion','other','$.native',false)");
        refreshSnapshotChecksum();
        unchanged("RECOVERY_UNSUPPORTED", reader, request("load", "load"));
        var close = request("close", "concede");
        assertTrue(reader.handleWithOutcome("home", close).publish());
        var before = evidence();
        var result = endpoint.read(reader, "away", query);
        assertEquals("ACCEPTED", result.code());
        assertEquals("other", result.metadata().asObject().getString("engineVersion", null));
        assertEquals(2, reader.seekMatchRecords(id, 1, 1).getInt("total", -1));
        assertTrue(reader.handle("home", close).getBoolean("duplicate", false));
        assertEquals(before, evidence());
        when(fixture.server.presentation()).thenReturn(new MatchPresentation(selection -> null));
        assertEquals("REPLAY_UNSUPPORTED", endpoint.read(reader, "away", query).code());
        assertEquals("ACCEPTED", endpoint.read(reader, "away",
            new MatchResultJson.Query("metadata", id, MatchResultJson.Kind.METADATA)).code());
        var sealed = service.load("home", id).document;
        for (var version : List.of(true, false)) {
            var saved = new MatchJson().encode(sealed);
            var seal = saved.get("completion").asObject();
            if (version) seal.set("formatVersion", 99);
            else seal.remove("digest");
            try (var db = direct(); var update = db.prepareStatement("UPDATE ffb_prepared_matches SET document_json=?")) {
                update.setString(1, saved.toString());
                update.executeUpdate();
            }
            var damaged = evidence();
            assertEquals(version ? "RECOVERY_UNSUPPORTED" : "RECOVERY_CORRUPT", endpoint.read(reader, "away", query).code());
            assertTrue(reader.handle("home", close).getBoolean("duplicate", false));
            assertEquals(2, reader.matchRecordPage(id, 0, 2).getInt("total", -1));
            assertEquals(damaged, evidence());
        }
        var saved = new MatchJson().encode(sealed);
        for (var damaged : List.of("{", "{}", new JsonObject(saved).remove("homeOwner").toString(),
            new JsonObject(saved).set("homeOwner", 1).toString(), new JsonObject(saved).set("homeOwner", "other").toString(),
            new JsonObject(saved).remove("invitation").toString(), new JsonObject(saved).set("invitation", false).toString(),
            new JsonObject(saved).set("invitation", new JsonObject()).toString(),
            new JsonObject(saved).set("invitation", new JsonObject().add("intendedOpponent", 1)).toString(),
            new JsonObject(saved).set("invitation", new JsonObject().add("intendedOpponent", "other")).toString())) {
            try (var db = direct(); var update = db.prepareStatement("UPDATE ffb_prepared_matches SET document_json=?")) {
                update.setString(1, damaged);
                update.executeUpdate();
            }
            var beforeDamageRead = evidence();
            assertEquals("RECOVERY_CORRUPT", endpoint.read(reader, "away", query).code());
            var retry = reader.handleWithOutcome("home", close);
            assertFalse(retry.publish());
            assertTrue(retry.response().getBoolean("duplicate", false));
            assertEquals("ACCEPTED", retry.response().getString("code", null));
            assertTrue(retry.response().get("state").isNull());
            assertEquals(beforeDamageRead, evidence());
        }
    }

    private void refreshSnapshotChecksum() throws SQLException {
        execute("UPDATE compact_state SET checksum=SHA2(CONCAT(match_id,CHAR(10),generation,CHAR(10),revision,CHAR(10),digest,CHAR(10),snapshot),256)");
    }

    @Test void checkpointThreeCannotResumeOrConcedeAndRemainsIntact() throws Exception {
        execute("""
            UPDATE compact_state SET snapshot=JSON_REMOVE(JSON_SET(snapshot,'$.snapshotVersion',3),
                '$.recordVersion','$.writerBuild','$.rulesetId','$.rulesetVersion','$.mode','$.modeVersion',
                '$.configurationId','$.defaultSetupEnabled')
            """);
        refreshSnapshotChecksum();
        var before = store.load(id, "home", "concede");
        var app = worker();
        for (String operation : List.of("load", "concessionStatus", "concede")) {
            var reply = app.handle("home", request(operation, operation));
            assertEquals("RECOVERY_UNSUPPORTED", reply.getString("code", null), operation);
            assertEquals(before, store.load(id, "home", "concede"), operation);
        }
        assertEquals(1, store.openHistory(id).recordPage(0, 1).getInt("total", -1));
    }

    @Test void incompatibleNativeSessionConcedesFromItsRecordedView() throws Exception {
        execute("UPDATE compact_state SET snapshot=JSON_SET(snapshot,'$.snapshotVersion',1,'$.native','unsupported')");
        refreshSnapshotChecksum();
        var req = request("retained", "concede");
        var clock = mock(Clock.class);
        var now = new AtomicLong(System.currentTimeMillis());
        when(clock.millis()).thenAnswer(call -> now.get());
        var app = worker(clock);
        assertEquals("ACCEPTED", app.handle("home", request("status", "concessionStatus")).getString("code", null));
        // The retained writer can also lose its acknowledgement. The timer publishes the sealed public view.
        fault.set("hold-write");
        var reply = app.handle("home", req);
        assertEquals("MATCH_OUTCOME_UNKNOWN", reply.getString("code", null), reply::toString);
        try (var writer = held.getAndSet(null)) { writer.commit(); }
        var audit = new LockProbe("SELECT revision,CASE WHEN OCTET_LENGTH(record_json)", new CountDownLatch(1));
        nextLock.set(audit);
        try (var ignored = WorkerTask.enter(() -> audit.ready().getCount() == 0 ? WorkerDeadline.REQUEST_BUDGET_NANOS : 0,
            0, WorkerTiming.NONE)) {
            assertTrue(app.expireDecisions().isEmpty());
            assertTrue(WorkerTask.expired(), "The deadline expired during history verification");
        }
        nextLock.set(null);
        assertTrue(app.expireDecisions().isEmpty(), "Respect the retry delay");
        now.addAndGet(200);
        assertEquals("FULL_TIME", app.expireDecisions().get(id).state().getString("phase", null));
        assertTrue(app.expireDecisions().isEmpty(), "Publish the repaired result once");
        assertTrue(worker().handle("home", req).getBoolean("duplicate", false));
        assertEquals("FULL_TIME", worker().handle("away", request("load", "load")).get("state").asObject().getString("phase", null));
        try (var db = direct()) { new CompactHistoryAudit().verify(db, id); }
    }

    @Test void saveAndResumeAdvanceGenerationAtOneRevision() throws Exception {
        var app = worker();
        int generation = 1;
        for (String operation : new String[]{"saveRequest", "saveAccept", "resumeRequest", "resumeAccept"}) {
            String role = operation.endsWith("Accept") ? "away" : "home";
            JsonObject req = request(operation, operation);
            if (operation.endsWith("Accept")) {
                var state = app.handle(role, request("load", "load")).get("state").asObject();
                req.add("proposalId", state.get("saveResume").asObject().get("proposalId"));
            }
            JsonObject reply = app.handle(role, req);
            assertEquals("ACCEPTED", reply.getString("code", null), reply::toString);
            assertEquals(++generation, reply.get("status").asObject().getLong("generation", 0));
            assertEquals(0, reply.getInt("acceptedRevision", -1));
            var retry = worker().handle(role, req);
            assertTrue(retry.getBoolean("duplicate", false));
            assertEquals(generation, retry.get("status").asObject().getLong("generation", 0));
            assertEquals(generation, worker().handle(role, request("load", "load")).get("status").asObject().getLong("generation", 0));
        }
        assertEquals(5, store.load(id, null, null).generation());
    }

    private void schemaResource(String path) throws Exception {
        try (var input = getClass().getResourceAsStream(path)) {
            for (String statement : new String(input.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?m)--[^\r\n]*", "").split(";"))
                if (!statement.isBlank()) execute(statement);
        }
    }

    @Test void indexedCutoffUsesTheEarlierDeadlineOnlyForActiveComputerTimeouts() {
        long start = 12345;
        for (boolean suspended : List.of(false, true)) {
            long retention = start + (suspended ? SetupSession.SaveResumeState.RETENTION_MILLIS
                : SetupSession.SaveResumeState.COMPUTER_RETENTION_MILLIS);
            for (long due : List.of(retention - 1, retention, retention + 1)) {
                for (boolean proposal : List.of(false, true)) {
                    var state = new SetupSession.SaveResumeState(start);
                    state.humanDecisionSince = start;
                    if (suspended) state.suspendedAt = start;
                    long reaction = proposal ? -1 : due;
                    if (proposal) {
                        var saved = state.summaryJson().set("proposal", new JsonObject().add("id", id).add("revision", 0)
                            .add("intent", suspended ? "RESUME" : "SAVE").add("proposer", "home")
                            .add("createdAt", due - SetupSession.SaveResumeState.PROPOSAL_MILLIS).add("expiresAt", due));
                        state = new SetupSession.SaveResumeState(saved);
                    }
                    boolean resolveFirst = due < retention && (proposal || !suspended);
                    assertEquals(resolveFirst ? Long.MAX_VALUE : retention, state.playableUntil(true, reaction));
                    for (long sample : List.of(retention - 1, retention, retention + 1)) {
                        var lobby = new JsonObject();
                        state.addResumeDetails(lobby, true, sample, reaction);
                        assertEquals(!resolveFirst && sample >= retention, lobby.getBoolean("expired", false));
                    }
                    assertEquals(start + SetupSession.SaveResumeState.RETENTION_MILLIS, state.playableUntil(false, reaction));
                }
            }
        }
    }

    @Test void coldProbesAndLobbyReadsUseCommittedSummaries() throws Exception {
        long now = System.currentTimeMillis();
        var app = worker(Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC));
        var session = fixture.session.engine();
        long current = advanceToHumanDecision(fixture, now);
        session.startSaveResumeRetention(now);
        assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, current, session, null, () -> {}));
        execute("UPDATE compact_state SET snapshot='unreadable'");
        var probe = request("parked", "load").add("seenRevision", session.revision()).add("seenGeneration", current + 1);
        assertEquals("UNCHANGED", app.handleComputerWithOutcome("away", probe).response().getString("code", null));
        long deadline = now + SetupSession.SaveResumeState.COMPUTER_RETENTION_MILLIS;
        for (long time : new long[] {deadline - 1, deadline, deadline + 1}) {
            var page = app.currentMatchStates(List.of(id), Map.of(id, fixture.document), time, new LobbyReadBudget());
            assertEquals(time >= deadline, page.get(id).getBoolean("expired", false));
            if (time < deadline) assertEquals(deadline, page.get(id).getLong("resumeUntil", -1));
        }
        assertEquals(0, app.lifecycleMetrics().getInt("residentSessions", -1));
        probe.set("seenGeneration", current);
        assertEquals("RECOVERY_CORRUPT", app.handleComputerWithOutcome("away", probe).response().getString("code", null));
    }

    private long advanceToHumanDecision(BogrukEngineFixture game, long now) throws Exception {
        var session = game.session.engine();
        long current = 1;
        while (!"home".equals(session.rowSummary().actor())) {
            assertTrue(current < 10);
            var view = session.reply("load", "ACCEPTED", false, "away").get("state").asObject();
            var decision = game.recordedDecision(view, "decision" + current, (int)current);
            assertEquals("ACCEPTED", session.apply("away", decision).getString("code", null));
            session.recordPlayerActivity("away", now);
            assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, current, session, null, () -> {}));
            current++;
        }
        return current;
    }

    @Test void compactInventoryAndProbesFollowSaveAndResumeAtOneRevision() throws Exception {
        execute("CREATE TABLE ffb_v2_match_members(matchid VARCHAR(36), role VARCHAR(5), account_id VARCHAR(128))");
        String computer = new ComputerOpponentService(null).memberId();
        execute("INSERT INTO ffb_v2_match_members VALUES ('" + id + "','away','" + computer + "'),('" + id + "','home','human')");
        var inventory = new V2PreparationService(this::connection, null, null, Clock.systemUTC(), new ComputerOpponentService(null));
        var app = worker();
        long generation = advanceToHumanDecision(fixture, System.currentTimeMillis());
        int revision = fixture.session.engine().revision();
        var probe = request("parked", "load").add("seenRevision", revision).add("seenGeneration", generation);
        assertEquals("UNCHANGED", worker().handleComputerWithOutcome("away", probe).response().getString("code", null));
        for (String operation : List.of("saveRequest", "saveAccept", "resumeRequest", "resumeAccept")) {
            // A computer proposal leaves the human decision clock running, isolating the proposal guard.
            String role = operation.endsWith("Accept") ? "home" : "away";
            var req = request(operation, operation).set("expectedRevision", revision);
            if (operation.endsWith("Accept"))
                req.add("proposalId", app.handle(role, request("load", "load")).get("state").asObject().get("saveResume").asObject().get("proposalId"));
            var outcome = app.handleWithOutcome(role, req);
            assertTrue(outcome.publish(), outcome.response()::toString);
            assertEquals(revision, outcome.response().getInt("acceptedRevision", -1));
            assertEquals(++generation, outcome.response().get("status").asObject().getLong("generation", -1));
            probe.set("seenGeneration", generation);
            var reply = worker().handleComputerWithOutcome("away", probe).response();
            assertEquals(operation.equals("resumeAccept") ? "UNCHANGED" : "ACCEPTED", reply.getString("code", null), reply::toString);
            assertEquals(!operation.equals("saveAccept"), inventory.activeComputerMatches().matches().contains(id));
        }
    }

    @Test void coldResumeCannotRenewExpiredSuspension() throws Exception {
        var app = worker();
        var proposal = app.handle("home", request("save", "saveRequest")).get("state").asObject().get("saveResume").asObject();
        var accept = request("accept", "saveAccept").add("proposalId", proposal.get("proposalId"));
        assertEquals("ACCEPTED", app.handle("away", accept).getString("code", null));
        long until = store.summaries(List.of(id), new LobbyReadBudget()).get(id).summary().playableUntil();
        var expired = SetupApplication.compactForTests(fixture.server, matches, Clock.fixed(Instant.ofEpochMilli(until), ZoneOffset.UTC), store);
        unchanged("MATCH_ABANDONED", expired, request("expired", "concede"));
        assertEquals("MATCH_ABANDONED", expired.handle("home", request("resume", "resumeRequest")).getString("code", null));
        assertEquals(0, store.summaries(List.of(id), new LobbyReadBudget()).get(id).summary().playableUntil());
    }

    @Test void committedDecisionReportsDatabaseWriteAndCommitTimes() throws Exception {
        var app = worker();
        var view = app.handle("home", request("initial", "load")).get("state").asObject();
        String role = view.getString("actor", null);
        var offered = app.handle(role, request("offer", "load")).get("state").asObject();
        var decision = fixture.recordedDecision(offered, "timed-decision", 0);
        var measured = new CaptureRequestProbe().measureReply(decision, () -> app.handle(role, decision));
        assertEquals("ACCEPTED", measured.response().getString("code", null));
        assertEquals(offered.getInt("revision", -1) + 1, store.load(id, null, null).revision());
        assertTrue(measured.timing().getDouble("dbWriteMs", 0) > 0, "Record and receipt writes must be measured");
        assertTrue(measured.timing().getDouble("dbCommitMs", 0) > 0, "The durable commit must be measured");
    }

    @Test void confirmationCommitsTheStagedSwapAfterRefusedCommands() throws Exception {
        var app = worker();
        JsonObject view = app.handle("home", request("load", "load")).get("state").asObject();
        for (int index = 0; index < 8 && !"SETUP".equals(view.getString("phase", null)); index++) {
            String role = view.getString("actor", null);
            view = app.handle(role, request("load", "load")).get("state").asObject();
            var reply = app.handle(role, fixture.recordedDecision(view, "pre-" + index, index));
            assertEquals("ACCEPTED", reply.getString("code", null));
            view = reply.get("state").asObject();
        }
        assertEquals("SETUP", view.getString("phase", null));
        String role = view.getString("actor", null);
        int revision = view.getInt("revision", -1);
        var players = view.get("players").asArray().values().stream().map(JsonValue::asObject)
            .filter(player -> role.equals(player.getString("role", null)) && player.get("x").isNumber()).toList();
        var playerId = players.get(0).get("id");
        var target = players.get(1);
        var place = request("swap", "place").set("expectedRevision", revision).add("playerId", playerId)
            .add("to", new JsonObject().add("x", target.get("x")).add("y", target.get("y")));
        assertEquals("ACCEPTED", app.handle(role, place).getString("code", null));
        var unrelated = request("unrelated", "action").set("expectedRevision", revision).add("actionId", revision + ":endTurn");
        assertEquals("INVALID_OPTION", app.handle(role, unrelated).getString("code", null));
        assertEquals("STALE_REVISION", app.handle(role, request("stale", "confirm")).getString("code", null));
        var confirm = request("confirm", "confirm").set("expectedRevision", revision);
        assertEquals("ACCEPTED", app.handle(role, confirm).getString("code", null));
        var restored = worker().handle(role, request("cold", "load")).get("state").asObject();
        var swapped = restored.get("players").asArray().values().stream().map(JsonValue::asObject)
            .filter(player -> playerId.equals(player.get("id"))).findFirst().orElseThrow();
        assertEquals(target.get("x"), swapped.get("x"));
        assertEquals(target.get("y"), swapped.get("y"));
    }

    @Test void twoDevicesAndColdRetryUseOnePrivateReceipt() throws Exception {
        var app = worker();
        var req = request("decision", "concede");
        String role = "home";
        admit.set(false);
        assertEquals("STORAGE_UNAVAILABLE", app.handle(role, req).getString("code", null));
        admit.set(true);
        String account = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
        assertTrue(app.handlePlayerWithOutcome(role, req, account).publish());
        assertTrue(worker().handlePlayerWithOutcome(role, req, account).response().getBoolean("duplicate", false));
        assertEquals("REQUEST_ID_REUSED", worker().handlePlayerWithOutcome(role, request("decision", "confirm"), account)
            .response().getString("code", null));
        var otherAccount = worker().handlePlayerWithOutcome(role, req, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        assertEquals("MATCH_COMPLETED", otherAccount.response().getString("code", null));
        assertFalse(otherAccount.response().getBoolean("duplicate", false));
        assertNotNull(store.receipt(id, account, "decision"));
        assertNull(store.receipt(id, role, "decision"));
        assertNull(store.receipt(id, "away", "decision"));
        assertEquals(2, store.load(id, role, "decision").generation());
    }

    @Test void repairsAfterCommit() throws Exception { reconciliationWaitsForTheOriginalWriterWithoutAnotherCoachRequest(true); }
    @Test void repairsAfterRollback() throws Exception { reconciliationWaitsForTheOriginalWriterWithoutAnotherCoachRequest(false); }

    void reconciliationWaitsForTheOriginalWriterWithoutAnotherCoachRequest(boolean commit) throws Exception {
        var service = new MatchService(new JdbcMatchRepository(CompactMatchStoreTest::direct), null, null);
        var app = SetupApplication.compactForTests(fixture.server, service, Clock.systemUTC(), store);
        app.handle("home", request("load", "load"));
        var opponent = new ArrayList<String>();
        var revoked = new ArrayList<String>();
        var publish = new CaptureRequestProbe().repairAudience(app, id, opponent::add, revoked::add);
        app.sendChat(id, SPECTATOR, "spectator", "missed-chat", "Good luck");
        fault.set("hold");
        var outcome = app.handleWithOutcome("home", request("pending", "concede"));
        assertFalse(outcome.publish());
        assertEquals("MATCH_OUTCOME_UNKNOWN", outcome.response().getString("code", null));
        assertNotNull(held.get());
        var first = CompletableFuture.supplyAsync(app::expireDecisions);
        assertTrue(first.get(4, TimeUnit.SECONDS).isEmpty(), "Lock timeout keeps the outcome unknown");
        Connection original = held.getAndSet(null);
        try (original) { if (commit) original.commit(); else original.rollback(); }
        Thread.sleep(250);
        assertTrue(opponent.isEmpty());
        publish.accept(app.expireDecisions().get(id).state());
        assertEquals(1, opponent.size());
        var notice = JsonObject.readFrom(opponent.getFirst());
        assertEquals("coachOffer", notice.getString("type", ""));
        assertEquals(commit ? 1 : 0, notice.getInt("revision", -1));
        var repaired = app.handle("away", request("repair", "load")).get("state").asObject();
        assertEquals(commit ? 1 : 0, repaired.getInt("revision", -1));
        assertEquals(1, repaired.getInt("chatWatermark", -1));
        assertEquals("away", repaired.getString("callerRole", null));
        assertEquals(1, revoked.size());
        assertEquals("VIEW_UNAVAILABLE", JsonObject.readFrom(revoked.getFirst()).getString("code", null));
        assertNull(JsonObject.readFrom(revoked.getFirst()).get("state"));
        var state = store.load(id, "home", "pending");
        assertEquals(commit ? 2 : 1, state.generation());
        assertEquals(commit, state.receipt() != null);
        assertEquals(commit ? 1 : 0, state.revision());
    }

    @Test void chatCommitsBeforeGameplay() throws Exception { chatBeforeDecision(false); }
    @Test void chatCommitsBeforeFullTime() throws Exception { chatBeforeDecision(true); }
    @Test void gameplayCommitsBeforeChat() throws Exception { decisionBeforeChat(false); }
    @Test void fullTimeCommitsBeforeChat() throws Exception { decisionBeforeChat(true); }

    private void chatBeforeDecision(boolean terminal) throws Exception {
        var app = worker();
        Decision decision = nextDecision(app, terminal);
        fault.set("hold");
        assertEquals("MATCH_OUTCOME_UNKNOWN", assertThrows(MatchService.Failure.class,
            () -> app.sendChat(id, COACH, "home", "opening", "Good luck")).code);
        assertEquals(0, app.chatPage(id, 0, 1).getInt("total", -1), "Uncommitted chat is invisible to readers");
        JsonObject reply = commitWhileWaiting("UPDATE compact_state", () -> app.handle(decision.role(), decision.request()));
        assertEquals("ACCEPTED", reply.getString("code", null), reply::toString);
        assertEquals(1, reply.getInt("acceptedRevision", -1));

        var retry = worker().sendChat(id, COACH, "home", "opening", "Good luck");
        assertTrue(retry.duplicate);
        assertEquals(0, retry.message.getInt("revision", -1));
        assertEquals(0, retry.message.getInt("index", -1));
        assertEquals(1, retry.replyPage().getInt("total", -1));
        assertEquals(2, store.load(id, null, null).generation());
        if (terminal) {
            assertEquals("REQUEST_ID_REUSED", assertThrows(MatchService.Failure.class,
                () -> app.sendChat(id, COACH, "home", "opening", "Changed")).code);
            assertEquals("MATCH_COMPLETED", assertThrows(MatchService.Failure.class,
                () -> app.sendChat(id, SPECTATOR, "spectator", "opening", "Good luck")).code);
        }
    }

    private void decisionBeforeChat(boolean terminal) throws Exception {
        var app = worker();
        Decision decision = nextDecision(app, terminal);
        fault.set("hold");
        assertEquals("MATCH_OUTCOME_UNKNOWN", app.handle(decision.role(), decision.request()).getString("code", null));
        var writer = worker();
        JsonObject page = commitWhileWaiting("SELECT revision,terminal FROM compact_state", () -> {
            if (terminal) {
                assertEquals("MATCH_COMPLETED", assertThrows(MatchService.Failure.class,
                    () -> writer.sendChat(id, SPECTATOR, "spectator", "late", "Good game")).code);
                return writer.chatPage(id, 0, 1);
            }
            return writer.sendChat(id, SPECTATOR, "spectator", "late", "Hello").replyPage();
        });
        assertEquals(terminal ? 0 : 1, page.getInt("total", -1));
        if (!terminal) assertEquals(1, page.get("messages").asArray().get(0).asObject().getInt("revision", -1));
        assertEquals(0, writer.lifecycleMetrics().getInt("residentSessions", -1));
        assertEquals(2, store.load(id, null, null).generation());
    }

    private record Decision(String role, JsonObject request) { }

    private Decision nextDecision(SetupApplication app, boolean terminal) {
        JsonObject view = app.handle("home", request("join", "load")).get("state").asObject();
        assertEquals(0, view.getInt("chatWatermark", -1));
        if (terminal) return new Decision("home", request("ending", "concede"));
        String role = view.getString("actor", null);
        JsonObject activeView = app.handle(role, request("join", "load")).get("state").asObject();
        return new Decision(role, fixture.recordedDecision(activeView, "play", 0));
    }

    private <T> T commitWhileWaiting(String sql, Callable<T> action) throws Exception {
        var probe = new LockProbe(sql, new CountDownLatch(1));
        nextLock.set(probe);
        var follower = CompletableFuture.supplyAsync(() -> {
            try { return action.call(); }
            catch (Exception failure) { throw new CompletionException(failure); }
        });
        try (Connection original = held.getAndSet(null)) {
            assertNotNull(original);
            assertTrue(probe.ready().await(5, TimeUnit.SECONDS), "The second connection reached the match row");
            assertThrows(TimeoutException.class, () -> follower.get(100, TimeUnit.MILLISECONDS));
            original.commit();
        } finally {
            nextLock.set(null);
        }
        return follower.get(10, TimeUnit.SECONDS);
    }

    @Test void theLastChatRowOwnsTheLimitThroughEvictionAndReload() throws Exception {
        var now = new AtomicLong(System.currentTimeMillis());
        Clock clock = mock(Clock.class);
        when(clock.millis()).thenAnswer(call -> now.get());
        var app = worker(clock);
        var before = store.load(id, null, null);
        for (int index = 0; index < MatchChat.MAX_MESSAGES; index++) {
            var outcome = app.sendChat(id, COACH, "home", "chat-" + index, "Message " + index);
            assertEquals(index, outcome.message.getInt("index", -1));
            now.addAndGet(1000);
        }
        assertEquals(0, app.lifecycleMetrics().getInt("residentSessions", -1));
        assertEquals(before, store.load(id, null, null), "Chat leaves the generation, revision and snapshot untouched");
        JsonObject joined = app.handle("home", request("load", "load")).get("state").asObject();
        assertEquals(512, joined.getInt("chatWatermark", -1));
        fault.set("hold");
        assertEquals("MATCH_OUTCOME_UNKNOWN", app.handle("home", request("evict", "concede")).getString("code", null));
        try (Connection original = held.getAndSet(null)) { original.rollback(); }
        assertEquals(0, app.lifecycleMetrics().getInt("residentSessions", -1));

        var tail = app.chatPage(id, 511, 32);
        assertEquals(512, tail.getInt("total", -1));
        assertEquals("Message 511", tail.get("messages").asArray().get(0).asObject().getString("text", null));
        assertTrue(app.chatPage(id, 512, 32).get("messages").asArray().isEmpty());
        assertEquals("CHAT_LIMIT", assertThrows(MatchService.Failure.class,
            () -> app.sendChat(id, SPECTATOR, "spectator", "overflow", "Too late")).code);
        assertTrue(app.sendChat(id, COACH, "home", "chat-0", "Message 0").duplicate);
        assertEquals(0, app.lifecycleMetrics().getInt("residentSessions", -1), "Paging and retry never reload the engine");
        assertEquals(joined, app.handle("home", request("reload", "load")).get("state").asObject());
    }

    @Test void twoCoachesApplyCommittedChangesAndRepairFromAStoredKeyframe(@TempDir Path scratch) throws Exception {
        Clock clock = Clock.fixed(Instant.now(), ZoneOffset.UTC);
        String pooledUrl = URL + "?connectTimeout=500&socketTimeout=1500&sessionVariables=innodb_lock_wait_timeout=1";
        try (var pool = new JdbcRequestConnections(pooledUrl, ContractDatabase.user(), PASSWORD, true)) {
            var pooled = new CompactMatchStore(pool::open, () -> CompactMatchStore.RESERVATION_BYTES);
            playCoachChanges(clock, SetupApplication.compactForTests(fixture.server, matches, clock, pooled), scratch);
        }
    }

    private void playCoachChanges(Clock clock, SetupApplication app, Path scratch) throws Exception {
        var adapter = coachAdapter(clock, app, new AtomicReference<>("away"));
        var seats = new HashMap<>(Map.of("home", new ChatSocket(adapter, COACH, true), "away", new ChatSocket(adapter, SPECTATOR, true)));
        var moves = Map.of("home", new JsonArray(), "away", new JsonArray());
        JsonArray journeys = new JsonArray();
        for (var seat : seats.entrySet()) {
            var load = seat.getValue().exchange(request("join", "load"));
            assertTrue(load.getBoolean("coachChanges", false), load::toString);
            var start = seat.getValue().exchange(transcriptRequest(0)).get("page").asObject().get("records").asArray().get(0);
            journeys.add(new JsonObject().add("baseline", start).add("sampledLater", true).add("moves", moves.get(seat.getKey())));
        }

        boolean staged = false;
        long[] warmedMoves = new long[41];
        for (int revision = 1; revision <= 51; revision++) {
            var home = app.handle("home", request("inspect", "load")).get("state").asObject();
            var role = home.get("actor").asString();
            var view = "home".equals(role) ? home : app.handle(role, request("inspect", "load")).get("state").asObject();
            String key = "move-" + revision;
            var input = revision == 51 ? request(key, "concede").set("expectedRevision", 50) : fixture.recordedDecision(view, key, revision - 1);
            var actor = seats.get(role);
            if (!staged && "SETUP".equals(view.getString("phase", null))) {
                var players = view.get("players").asArray().values().stream().map(JsonValue::asObject)
                    .filter(player -> role.equals(player.getString("role", null)) && player.get("x").isNumber()).toList();
                var peer = seats.get("home".equals(role) ? "away" : "home");
                for (int sequence = 1; sequence <= 2; sequence++) {
                    var square = players.get(2 - sequence);
                    var placement = request("stage-" + sequence, "place").set("expectedRevision", revision - 1)
                        .add("playerId", players.getFirst().get("id")).add("to", new JsonObject().add("x", square.get("x")).add("y", square.get("y")));
                    assertEquals("ACCEPTED", actor.exchange(placement).getString("code", ""));
                    assertEquals("stagedPlacement", peer.reply.getString("type", ""));
                    assertEquals(sequence, peer.reply.getInt("stageSeq", -1));
                    assertEquals(revision - 1, peer.reply.getInt("baseRevision", -1));
                }
                staged = true;
            }
            var waiting = seats.get("home".equals(role) ? "away" : "home");
            waiting.dropRecord = revision == 4;
            long start = System.nanoTime();
            actor.exchange(input);
            if (revision > 10) warmedMoves[revision - 11] = System.nanoTime() - start;
            long bytes = 0;
            for (var seat : seats.entrySet()) {
                var socket = seat.getValue();
                var record = socket.predecessor;
                var offer = socket.reply;
                assertEquals("coachOffer", offer.getString("type", null), offer::toString);
                assertEquals(actor == socket ? JsonValue.valueOf(key) : JsonValue.NULL, offer.get("requestId"));
                if (socket.dropRecord) assertNull(record);
                else {
                    assertEquals(revision, record.get("record").asObject().getInt("revision", -1));
                    if (CoachChange.keyframeRevision(revision)) {
                        assertEquals(revision, record.get("keyframe").asObject().getInt("revision", -1));
                    } else assertNull(record.get("keyframe"));
                }
                var expected = app.handle(seat.getKey(), request("inspect", "load")).get("state").asObject();
                var recorded = socket.exchange(transcriptRequest(revision)).get("page").asObject().get("records").asArray().get(0);
                moves.get(seat.getKey()).add(new JsonObject().add("record", record == null ? JsonValue.NULL : record).add("offer", offer)
                    .add("expected", expected).add("recorded", recorded));
                bytes += (record == null ? 0 : new Utf8Size().bytes(record.toString())) + new Utf8Size().bytes(offer.toString());
            }
            if (revision == 4) {
                var repair = waiting.exchange(request("repair", "load").add("repairBase", 2));
                assertEquals("matchRepair", repair.getString("type", ""), repair::toString);
                var page = repair.get("page").asObject();
                assertEquals(2, page.get("records").asArray().size());
                assertEquals(4, page.get("offer").asObject().getInt("baseRevision", -1));
                assertEquals(4, repair.get("status").asObject().getInt("revision", -1));
            }
            waiting.dropRecord = false;
            if (revision == 2) {
                var replacement = new ChatSocket(adapter, "home".equals(role) ? COACH : SPECTATOR, true);
                seats.put(role, replacement);
                assertEquals("CONNECTION_REPLACED", actor.reply.getString("code", ""));
                assertNull(actor.exchange(input));
                assertTrue(replacement.exchange(request("rejoin", "load")).getBoolean("coachChanges", false));
                var retry = replacement.exchange(input);
                assertTrue(retry.getBoolean("duplicate", false), retry::toString);
                assertEquals(revision, retry.getInt("acceptedRevision", -1));
            }
            if (revision == 50 || revision == 51) System.out.println("Compact coach bytes at revision " + revision + " = " + bytes);
        }
        Arrays.sort(warmedMoves);
        System.out.printf("Compact two-coach move p99 after ten warm-ups = %.2f ms%n", warmedMoves[warmedMoves.length - 1] / 1e6);
        assertTrue(staged);
        // The new worker has no live delivery frames. The terminal repair still reads only public rows.
        execute("UPDATE compact_state SET snapshot='unreadable'");
        var cold = worker();
        var checks = new AtomicLong();
        assertThrows(SQLException.class, () -> cold.authorizedTranscriptPage(id, 51, 1, () -> {
            if (checks.incrementAndGet() == 5) throw new SQLException("Grant unavailable");
        }));
        assertEquals(51, cold.authorizedTranscriptPage(id, 51, 1, () -> {}).get("records").asArray().get(0).asObject().getInt("revision", -1));
        var canonical = new CanonicalJson();
        for (int from : new int[]{28, 32}) {
            var page = cold.authorizedTranscriptPage(id, from, 8, () -> {});
            var records = page.get("records").asArray();
            assertEquals(from, page.getInt("from", -1));
            assertEquals(from + 8, page.getInt("next", -1));
            assertEquals(52, page.getInt("total", -1));
            assertEquals(8, records.size());
            for (int index = 0; index < records.size(); index++) {
                int revision = from + index;
                var single = cold.authorizedTranscriptPage(id, revision, 1, () -> {}).get("records").asArray().get(0);
                var live = moves.get("home").get(revision - 1).asObject().get("recorded");
                assertEquals(canonical.encode(live, 512 * 1024), canonical.encode(single, 512 * 1024),
                    "Resident and stored record at revision " + revision);
                // A keyframe and a patched view can have different JSON object field order.
                assertEquals(canonical.encode(single, 512 * 1024), canonical.encode(records.get(index), 512 * 1024),
                    "Coach transcript revision " + revision);
            }
        }

        var service = new MatchService(new JdbcMatchRepository(CompactMatchStoreTest::direct), null, null);
        var reader = SetupApplication.compactForTests(fixture.server, service, Clock.systemUTC(), store);
        var result = reader.result("home", id);
        var history = result.get("history");
        int total = result.get("result").asObject().getInt("eventCount", -1);
        var records = new JsonArray();
        for (int from = 0; from < total;) {
            var page = cold.matchRecordPage(id, from, 8);
            assertEquals(total, page.getInt("total", -1));
            for (var record : page.get("records").asArray()) records.add(record);
            int next = page.getInt("next", -1);
            assertTrue(next > from);
            from = next;
        }
        var keyframes = new JsonArray();
        for (int revision = 0; revision < records.size(); revision += Format4Json.KEYFRAME_INTERVAL)
            keyframes.add(cold.seekMatchRecords(id, revision, 1).get("keyframe"));
        var replay = new JsonObject().add("label", "Recorded two-coach match")
            .add("history", history).add("records", records).add("keyframes", keyframes);
        new CoachParityVerifier().verify(new JsonObject().add("journeys", journeys).add("replay", replay), scratch);
    }

    private BrowserV2Adapter coachAdapter(Clock clock, SetupApplication app, AtomicReference<String> awayGrant) throws Exception {
        var memberships = mock(MatchMembershipRepository.class);
        when(memberships.find(id, COACH)).thenReturn(new MatchMembership(id, COACH, "home"));
        when(memberships.find(id, SPECTATOR)).thenReturn(new MatchMembership(id, SPECTATOR, "away"));
        var directory = mock(V2PrincipalDirectory.class);
        when(directory.reauthorize(any())).thenAnswer(call -> call.getArgument(0));
        when(directory.authorizePublication(anyString(), any(), any())).thenAnswer(call -> {
            List<V2PublicationAuthorization.Target> targets = call.getArgument(2);
            var roles = new HashMap<Integer, String>();
            for (int i = 0; i < targets.size(); i++)
                if (COACH.equals(targets.get(i).principal().accountId())) roles.put(i, "home");
                else if (awayGrant.get().equals("unavailable")) throw new SQLException("Grant unavailable");
                else if (awayGrant.get().equals("away")) roles.put(i, "away");
            return new V2PublicationAuthorization.Snapshot(roles);
        });
        return new BrowserV2Adapter(bearer -> new AuthenticatedPrincipal(bearer, Set.of(ApplicationScope.PLAYER),
            Long.MAX_VALUE), new V2MatchAccess(memberships, directory, clock), app, matches, null, null);
    }

    @Test void terminalCoachRepairRechecksADeferredGrantWithoutAnotherMove() throws Exception {
        terminalCoachRepair(false);
    }

    @Test void aCoachRevokedDuringTerminalDeferralReceivesNoBoard() throws Exception {
        terminalCoachRepair(true);
    }

    private void terminalCoachRepair(boolean revoked) throws Exception {
        var clock = Clock.systemUTC();
        var app = worker(clock);
        var grant = new AtomicReference<>("away");
        var adapter = coachAdapter(clock, app, grant);
        var home = new ChatSocket(adapter, COACH, true);
        var away = new ChatSocket(adapter, SPECTATOR, true);
        home.exchange(request("join", "load"));
        var before = away.exchange(request("join", "load"));
        grant.set("unavailable");
        assertEquals("coachOffer", home.exchange(request("last", "concede")).getString("type", ""));
        for (int retry = 0; retry < 3; retry++) adapter.retryPublications();
        assertTrue(adapter.hasPendingPublications());
        assertEquals(before, away.reply);
        grant.set(revoked ? "denied" : "away");
        adapter.retryPublications();
        assertFalse(adapter.hasPendingPublications());
        assertEquals(revoked ? "VIEW_UNAVAILABLE" : "PUBLICATION_DELAYED", away.reply.getString("code", ""));
        if (!revoked) {
            assertEquals(1, away.exchange(request("repair", "load")).get("state").asObject().getInt("revision", -1));
            var page = away.exchange(transcriptRequest(1)).get("page").asObject();
            assertEquals("FULL_TIME", page.get("records").asArray().get(0).asObject().getString("kind", ""));
        }
    }

    private JsonObject transcriptRequest(int from) {
        return new JsonObject().add("type", "matchTranscript").add("requestId", "page-" + from)
            .add("matchId", id).add("from", from).add("limit", 1);
    }

    @Test void coachAndSpectatorChatShareThePageAndReconnectKeepsTheSpeakerNumber() throws Exception {
        var now = new AtomicLong(System.currentTimeMillis());
        Clock clock = mock(Clock.class);
        when(clock.millis()).thenAnswer(call -> now.get());
        var app = worker(clock);
        String secondSpectator = "cccccccc-cccc-cccc-cccc-cccccccccccc";
        var memberships = mock(MatchMembershipRepository.class);
        when(memberships.find(id, COACH)).thenReturn(new MatchMembership(id, COACH, "home"));
        when(memberships.hasMatch(id)).thenReturn(true);
        when(memberships.isActive(id)).thenReturn(true);
        var directory = mock(V2PrincipalDirectory.class);
        when(directory.reauthorize(any())).thenAnswer(call -> call.getArgument(0));
        when(directory.authorizePublication(any(), any(), any())).thenReturn(new V2PublicationAuthorization.Snapshot(Map.of(0, "spectator")));
        var access = new V2MatchAccess(memberships, directory, clock);
        var adapter = new BrowserV2Adapter(bearer -> new AuthenticatedPrincipal(bearer,
            Set.of(COACH.equals(bearer) ? ApplicationScope.PLAYER : ApplicationScope.SPECTATOR), Long.MAX_VALUE),
            access, app, matches, null, null);
        var coach = new ChatSocket(adapter, COACH, true);
        var spectator = new ChatSocket(adapter, SPECTATOR);
        var second = new ChatSocket(adapter, secondSpectator);
        var home = chatMessage(coach.send("shared", "Hello café 🦔"));
        assertEquals("home", home.getString("role", null));
        assertEquals("Hello café 🦔", home.getString("text", null));
        assertTrue(home.get("spectatorNumber").isNull());
        var first = chatMessage(spectator.send("shared", "Good luck"));
        assertEquals("spectator", first.getString("role", null));
        assertEquals(COACH, home.getString("authorId", null));
        assertEquals(SPECTATOR, first.getString("authorId", null));
        assertEquals(1, first.getInt("spectatorNumber", -1));
        assertEquals(2, chatMessage(second.send("first", "Enjoy the match")).getInt("spectatorNumber", -1));

        now.addAndGet(999);
        assertEquals("CHAT_RATE_LIMIT", spectator.send("later", "Another message").getString("code", null));
        assertThrows(IllegalArgumentException.class, () -> app.sendChat(id, SPECTATOR, "spectator", "long", "x".repeat(301)));
        now.incrementAndGet();
        var reconnected = new ChatSocket(adapter, SPECTATOR, true);
        assertEquals(1, chatMessage(reconnected.send("later", "Another message")).getInt("spectatorNumber", -1));
        var joined = coach.exchange(request("join", "load"));
        assertEquals("ACCEPTED", joined.getString("code", null), joined::toString);
        assertEquals(4, joined.get("state").asObject().getInt("chatWatermark", -1));
        var watched = reconnected.exchange(new JsonObject().add("type", "watch").add("spectatorChanges", true).add("requestId", "join").add("matchId", id));
        assertEquals(4, watched.get("state").asObject().getInt("chatWatermark", -1));
        var transcript = reconnected.exchange(transcriptRequest(0));
        assertEquals("ACCEPTED", transcript.getString("code", null), transcript::toString);
        var recorded = transcript.get("page").asObject().get("records").asArray().get(0).asObject();
        assertEquals(0, recorded.getInt("revision", -1));
        assertTrue(recorded.get("state").asObject().get("actions").asArray().isEmpty());
        when(memberships.hasMatch(id)).thenReturn(false);
        assertEquals("NOT_FOUND", reconnected.exchange(transcriptRequest(0)).getString("code", null));
        var page = coach.exchange(chatRequest("load", "page").add("from", 2).add("limit", 2)).get("page").asObject();
        assertEquals(4, page.getInt("total", -1));
        assertEquals(2, page.get("messages").asArray().get(0).asObject().getInt("spectatorNumber", -1));
        assertEquals(1, page.get("messages").asArray().get(1).asObject().getInt("spectatorNumber", -1));
    }

    private JsonObject chatRequest(String operation, String key) {
        return new JsonObject().add("type", "matchChat").add("matchId", id).add("operation", operation).add("requestId", key);
    }

    private JsonObject chatMessage(JsonObject frame) {
        assertEquals("ACCEPTED", frame.getString("code", null), frame::toString);
        return frame.get("page").asObject().get("messages").asArray().get(0).asObject();
    }

    private final class ChatSocket implements BrowserConnection {
        private final BrowserV2Adapter adapter;
        private JsonObject reply;

        private JsonObject predecessor;
        private boolean dropRecord;

        ChatSocket(BrowserV2Adapter adapter, String account) {
            this(adapter, account, false);
        }

        ChatSocket(BrowserV2Adapter adapter, String account, boolean changes) {
            this.adapter = adapter;
            var authenticate = new JsonObject().add("type", "authenticate").add("requestId", "auth").add("bearer", account);
            if (changes) authenticate.add("liveTranscript", true).add("coachChanges", true).add("liveKeyframes", true);
            var authentication = exchange(authenticate);
            assertEquals("ACCEPTED", authentication.getString("code", null), authentication::toString);
        }

        @Override public void send(String frame) { reply = JsonObject.readFrom(frame); }

        @Override public void sendWithOptionalPredecessor(String optional, String mandatory) {
            predecessor = optional == null || dropRecord ? null : JsonObject.readFrom(optional);
            send(mandatory);
        }

        JsonObject send(String key, String content) {
            return exchange(chatRequest("send", key).add("text", content));
        }

        JsonObject exchange(JsonObject request) {
            reply = null;
            adapter.receive(this, request.set("version", 2).toString());
            return reply;
        }
    }

    @Test void chatReadsOnlyRowsAndRefusesAnUnpublishedSeed() throws Exception {
        execute("UPDATE ffb_prepared_matches SET document_version=2,document_json='unreadable preparation'");
        var service = new MatchService(new JdbcMatchRepository(CompactMatchStoreTest::direct), null, null);
        var app = SetupApplication.compactForTests(fixture.server, service, Clock.systemUTC(), store);
        assertEquals("NOT_FOUND", assertThrows(MatchService.Failure.class, () -> app.chatPage(id, 0, 1)).code);
        assertEquals("NOT_FOUND", assertThrows(MatchService.Failure.class,
            () -> app.sendChat(id, COACH, "home", "early", "Hello")).code);
        execute("UPDATE ffb_prepared_matches SET document_version=3");
        execute("UPDATE compact_state SET snapshot='unreadable snapshot'");
        assertFalse(app.sendChat(id, COACH, "home", "published", "Hello").duplicate);
        assertEquals(1, app.chatPage(id, 0, 1).getInt("total", -1));
        assertEquals(0, app.lifecycleMetrics().getInt("residentSessions", -1));
    }

    @Test void processDeathBeforeCommit() throws Exception { processDeathAtCommitBoundary("die-before"); }
    @Test void processDeathAfterCommit() throws Exception { processDeathAtCommitBoundary("die-after"); }

    void processDeathAtCommitBoundary(String mode) throws Exception {
        Process child = new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-cp",
            System.getProperty("java.class.path"), getClass().getName(), mode).inheritIO().start();
        assertTrue(child.waitFor(60, TimeUnit.SECONDS));
        boolean committed = "die-after".equals(mode);
        assertEquals(committed ? 42 : 41, child.exitValue());
        var state = store.load(id, "home", "death");
        assertEquals(committed ? 2 : 1, state.generation());
        assertEquals(committed, state.receipt() != null);
        assertEquals(committed ? 1 : 0, state.revision());
        assertEquals(committed ? 4 : 3, new JdbcMatchRepository(this::connection).find(id).documentVersion);
        if (committed) try (var db = direct()) { new CompactHistoryAudit().verify(db, id); }
    }

    public static void main(String[] args) throws Exception {
        var test = new CompactMatchStoreTest();
        test.initEngine();
        var app = test.worker();
        app.handle("home", test.request("load", "load"));
        test.fault.set(args[0]);
        app.handle("home", test.request("death", "concede"));
        throw new AssertionError("Commit was never reached");
    }

    @Test void corruptProbeDoesNotBlockAnotherMatchsDueReaction() throws Exception {
        exerciseDueReaction(TimedCase.BESIDE_PROBE);
    }

    @Test void commandAtReactionExpiryReturnsTheGenerationOfTheTimeout() throws Exception {
        exerciseDueReaction(TimedCase.LATE_REQUEST);
    }

    @Test void timerCommitsFinalPendingReactionAndSealTogether() throws Exception {
        exerciseDueReaction(TimedCase.FULL_TIME);
    }

    private enum TimedCase { BESIDE_PROBE, LATE_REQUEST, FULL_TIME }

    private void exerciseDueReaction(TimedCase scenario) throws Exception {
        var session = fixture.session.engine();
        var choices = new Random(43);
        for (int n = 0; n < 500 && !session.isComplete(); n++) {
            var view = session.reply("load", "ACCEPTED", false, "home").get("state").asObject();
            String role = view.getString("actor", null);
            if ("away".equals(role)) view = session.reply("load", "ACCEPTED", false, role).get("state").asObject();
            if (session.hasPendingReactiveDecision()) {
                var reaction = session.decorateSaveResumeState(view).get("reaction").asObject();
                if (scenario == TimedCase.FULL_TIME) {
                    // Place the native end-game sequence directly behind the outstanding decision.
                    var engine = fixture.nativeState();
                    engine.getStepStack().clear();
                    SequenceGeneratorFactory generators = engine.getGame().getFactory(FactoryType.Factory.SEQUENCE_GENERATOR);
                    ((EndGame) generators.forName(SequenceGenerator.Type.EndGame.name()))
                        .pushSequence(new EndGame.SequenceParams(engine, true));
                    engine.getStepStack().peek().setLabel(IStepLabel.STEADY_FOOTING);
                    assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, n + 1, session, null, () -> {}));
                    var now = new AtomicLong(reaction.getLong("expiresAt", 0) - 1);
                    Clock clock = mock(Clock.class);
                    when(clock.millis()).thenAnswer(call -> now.get());
                    var app = worker(clock);
                    assertEquals("ACCEPTED", app.handle("home", request("warm", "load")).getString("code", null));
                    now.incrementAndGet();
                    assertEquals("FULL_TIME", app.expireDecisions().get(id).state().getString("phase", null));
                    assertTrue(app.expireDecisions().isEmpty());
                    try (var db = direct()) { new CompactHistoryAudit().verify(db, id); }
                    return;
                }
                String key = "timeout-" + reaction.getString("id", null) + "-" + session.revision();
                var request = request(key, "saveRequest").set("expectedRevision", session.revision());
                assertTrue(worker().handleWithOutcome(role, request).publish());
                var clock = Clock.fixed(Instant.ofEpochMilli(reaction.getLong("expiresAt", 0)), ZoneOffset.UTC);
                var app = SetupApplication.compactForTests(fixture.server, matches, clock, store);
                app.handle(role, request("view", "load"));
                if (scenario == TimedCase.BESIDE_PROBE) expireBesideCorruptProbe(app);
                else {
                    var late = app.handleWithOutcome(role, request("late", "confirm").set("expectedRevision", session.revision()));
                    assertTrue(late.publish());
                    assertEquals("STALE_REVISION", late.response().getString("code", null));
                    assertEquals(store.load(id, null, null).generation(),
                        late.response().get("status").asObject().getLong("generation", -1));
                }
                var state = store.load(id, role, key);
                assertEquals(session.revision() + 1, state.revision());
                assertEquals(session.revision(), state.receipt().revision());
                assertTrue(app.handle(role, request).getBoolean("duplicate", false));
                return;
            }
            var decision = fixture.choose(view, n, n % 40, choices, false);
            assertEquals("ACCEPTED", session.apply(role, decision).getString("code", null));
            assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, n + 1, session, null, () -> {}));
        }
        throw new AssertionError("Seeded workload must exercise a timed reaction");
    }

    private void expireBesideCorruptProbe(SetupApplication app) throws Exception {
        String other = "00000000-0000-0000-0000-000000000022";
        var document = new MatchDocument(other, 3, "away", MatchDocument.Lifecycle.ACTIVATED,
            fixture.document.home, fixture.document.away);
        when(matches.load("home", other)).thenReturn(new MatchService.Result(document, false));
        var seed = new SetupSession(fixture.server, document, -3, true, true);
        assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(other, 0, seed, null, () -> {}));
        app.handle("home", request("other-load", "load").set("matchId", other));
        fault.set("hold");
        assertEquals("MATCH_OUTCOME_UNKNOWN", app.handle("home", request("other", "saveRequest")
            .set("matchId", other)).getString("code", null));
        try (var writer = held.getAndSet(null)) { writer.rollback(); }
        execute("UPDATE compact_state SET generation=generation+1 WHERE match_id='" + other + "'");
        var deadlines = app.expireDecisions();
        assertNull(deadlines.get(other));
        assertNotNull(deadlines.get(id));
        // Make the row readable again. A retired corrupt probe must not publish a repair.
        execute("UPDATE compact_state SET generation=generation-1 WHERE match_id='" + other + "'");
        assertNull(app.expireDecisions().get(other));
    }

    @Test void coldComputerRetryReturnsStoredDecisionAndPolicy() throws Exception {
        var app = worker();
        var state = app.handleComputerWithOutcome("away", request("load", "load")).response().get("state").asObject();
        var req = fixture.recordedDecision(state, "computer", 0);
        var policy = new JsonObject().add("version", 1)
            .add("turnKey", state.get("computer").asObject().get("progress").asObject().get("turnKey"))
            .add("actions", 1).add("mistakeUsed", true).add("plan", JsonValue.NULL);
        req.add("computerDecision", new JsonObject().add("policyVersion", "bogruk-v1")
            .add("reason", "Pursue the ball").add("nextPolicyState", policy));
        var accepted = app.handleComputerWithOutcome("away", req);
        assertTrue(accepted.publish(), accepted.response()::toString);
        assertEquals(2, accepted.response().getLong("storageGeneration", -1));
        assertEquals(2, app.publishedState(id, "away", true).getLong("storageGeneration", -1));
        var duplicate = worker().handleComputerWithOutcome("away", req);
        assertFalse(duplicate.publish());
        assertTrue(duplicate.response().getBoolean("duplicate", false));
        var saved = duplicate.response().get("state").asObject().get("computer").asObject().get("policyState").asObject();
        for (String field : policy.names()) assertEquals(policy.get(field), saved.get(field));
        var durable = store.load(id, "computer:" + fixture.document.computer.opponentId, "computer");
        assertNotNull(durable.receipt());
        assertEquals(2, durable.generation());
    }

    @Test void losingDeviceDiscardsCandidateAndFindsWinnerBeforeStaleRefusal() throws Exception {
        var first = worker();
        var second = worker();
        second.handle("home", request("load", "load"));
        var winner = request("wins", "concede");
        assertTrue(first.handleWithOutcome("home", winner).publish());
        var loser = second.handleWithOutcome("home", request("loses", "saveRequest"));
        assertFalse(loser.publish());
        assertEquals("STALE_REVISION", loser.response().getString("code", null));
        assertTrue(second.handle("home", winner).getBoolean("duplicate", false));
        assertNull(store.receipt(id, "home", "loses"));
        assertEquals(2, store.load(id, null, null).generation());
    }

    @Test void retainedMoveRollsBackThenAdvancesExactlyOnceWithinColdRequestBudget() throws Exception {
        var app = worker();
        for (int n = 0; n < 100; n++) {
            JsonObject view = app.handle("home", request("load", "load")).get("state").asObject();
            String role = view.getString("actor", null);
            if ("away".equals(role)) view = app.handle(role, request("load", "load")).get("state").asObject();
            int revision = view.getInt("revision", -1);
            for (var value : view.get("actions").asArray()) {
                JsonObject action = value.asObject();
                if (!"move".equals(action.getString("kind", null))) continue;
                JsonObject move = request("retained", "movement").set("expectedRevision", revision)
                    .add("kind", "move").add("playerId", view.get("activePlayerId"))
                    .add("targetPlayerId", JsonValue.NULL)
                    .add("waypoints", new JsonArray().add(action.get("target")));
                execute("CREATE TRIGGER reject_move BEFORE INSERT ON compact_record FOR EACH ROW "
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='injected failure'");
                var failed = app.handleWithOutcome(role, move);
                assertFalse(failed.publish());
                assertEquals("PERSISTENCE_FAILED", failed.response().getString("code", null), failed.response()::toString);
                assertEquals(revision, store.load(id, role, "retained").revision());
                assertNull(store.receipt(id, role, "retained"));
                execute("DROP TRIGGER reject_move");
                long start = System.nanoTime();
                var accepted = worker().handleWithOutcome(role, move);
                long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                assertTrue(accepted.publish(), accepted.response()::toString);
                assertTrue(millis < 2000, "cold retry took " + millis + " ms");
                assertEquals(revision + 1, store.load(id, role, "retained").receipt().revision());
                assertTrue(worker().handle(role, move).getBoolean("duplicate", false));
                assertEquals(revision + 1, store.load(id, null, null).revision());
                System.out.println("Retained move cold retry " + millis + " ms at revision " + revision);
                return;
            }
            var next = fixture.recordedDecision(view, "play-" + n, n);
            JsonObject reply = app.handle(role, next);
            assertEquals("ACCEPTED", reply.getString("code", null), reply::toString);
        }
        throw new AssertionError("No ordinary move reached");
    }

    @Test void boundedTailIgnoresOlderHistoryAndRejectsMissingLastOrGap() throws Exception {
        var session = fixture.session.engine();
        for (int n = 0; n < 40; n++) {
            var view = session.reply("load", "ACCEPTED", false, "home").get("state").asObject();
            String role = view.getString("actor", null);
            if ("away".equals(role)) view = session.reply("load", "ACCEPTED", false, role).get("state").asObject();
            var req = fixture.recordedDecision(view, "turn-" + n, n);
            assertEquals("ACCEPTED", session.apply(role, req).getString("code", null));
            assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, n + 1, session, null, () -> {}));
        }
        execute("DELETE FROM compact_record WHERE revision=0");
        assertEquals(40, store.load(id, null, null).revision());
        unchanged("RECOVERY_CORRUPT", worker(), request("close", "concede").set("expectedRevision", 40));
        execute("DELETE FROM compact_record WHERE revision=30");
        assertEquals("RECOVERY_CORRUPT", assertThrows(MatchService.Failure.class, () -> store.load(id, null, null)).code);
    }

    @Test void measuresDecisionWriteAndNativeRestoreEarlyAndLate() throws Exception {
        SetupSession session = fixture.session.engine();
        long[][] writes = new long[2][100], restores = new long[2][10], tasks = new long[2][100];
        var choices = new Random(43);
        long maxSnapshot = 0;
        String period = "";
        int decisions = 0;
        for (int index = 0; index < 320; index++) {
            var view = session.reply("load", "ACCEPTED", false, "home").get("state").asObject();
            String role = view.getString("actor", null);
            if ("away".equals(role)) view = session.reply("load", "ACCEPTED", false, role).get("state").asObject();
            String turn = view.get("half") + ":" + view.get("homeTurn") + ":" + view.get("awayTurn");
            if (!turn.equals(period)) { decisions = 0; period = turn; }
            assertFalse(session.isComplete(), "Workload reached full time at " + index);
            var req = fixture.choose(view, index, decisions++, choices, false);
            long start = System.nanoTime();
            String key = req.getString("requestId", null);
            assertNull(store.receipt(id, role, key));
            var reply = session.apply(role, req);
            assertEquals("ACCEPTED", reply.getString("code", null));
            var receipt = new CompactMatchStore.Receipt(role, key,
                new JsonDigest().sha256(new CanonicalJson().encode(req, 1024 * 1024)), session.revision(), "ACCEPTED", null);
            long beforeCommit = System.nanoTime();
            assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, index + 1, session, receipt, () -> {}));
            long afterCommit = System.nanoTime();
            // Two local coach projections and a public projection shared by three spectators.
            session.reply("broadcast", "ACCEPTED", false, "home").toString();
            session.reply("broadcast", "ACCEPTED", false, "away").toString();
            session.spectatorView().toString();
            long finished = System.nanoTime();
            int stage = index >= 220 ? 1 : 0;
            int sample = index - (stage == 1 ? 220 : 50);
            if (sample < 0 || sample >= 100) continue;
            writes[stage][sample] = afterCommit - beforeCommit;
            tasks[stage][sample] = finished - start;
            if (sample % 10 == 0) {
                long beforeRestore = System.nanoTime();
                var row = store.load(id, null, null);
                var restored = SetupSession.restoreCompactSnapshot(fixture.server, row.snapshot());
                restores[stage][sample / 10] = System.nanoTime() - beforeRestore;
                assertEquals(session.revision(), restored.revision());
                maxSnapshot = Math.max(maxSnapshot, new Utf8Size().bytes(row.snapshot()));
            }
        }
        try (Connection db = direct(); var sql = db.createStatement(); var rows = sql.executeQuery(
            "SELECT MAX(OCTET_LENGTH(record_json)), MAX(OCTET_LENGTH(keyframe)) FROM compact_record")) {
            assertTrue(rows.next());
            System.out.printf("Compact workload maxima in bytes: record=%d keyframe=%d sampled snapshot=%d%n",
                rows.getInt(1), rows.getInt(2), maxSnapshot);
        }
        for (int stage = 0; stage < 2; stage++) {
            Arrays.sort(writes[stage]);
            Arrays.sort(tasks[stage]);
            Arrays.sort(restores[stage]);
            System.out.printf("COMPACT_DB %s write-p99=%.2f ms restore-p90=%.2f ms worker-p99=%.2f ms%n",
                stage == 0 ? "early" : "late", writes[stage][98] / 1e6, restores[stage][8] / 1e6, tasks[stage][98] / 1e6);
        }
    }

    private SetupApplication historyReader(int documentVersion) throws Exception {
        execute("UPDATE ffb_prepared_matches SET document_version=" + documentVersion
            + ", document_json='private prepared document is never decoded'");
        var service = new MatchService(new JdbcMatchRepository(this::connection), null, null);
        return SetupApplication.compactForTests(fixture.server, service, Clock.systemUTC(), store);
    }

    @Test void aStagedSeedCannotBeReadUntilThePreparationPublishesIt() throws Exception {
        var app = historyReader(2);
        assertEquals("NOT_FOUND", assertThrows(MatchService.Failure.class,
            () -> app.seekMatchRecords(id, 0, 1)).code);
        for (int published : new int[]{3, 4}) {
            execute("UPDATE ffb_prepared_matches SET document_version=" + published);
            assertEquals(1, app.matchRecordPage(id, 0, 1).getInt("next", -1));
        }
    }

    @Test void terminalFixtureSeeksAndPagesOnlyTheRecordedProjection() throws Exception {
        assertEquals("ACCEPTED", worker().handle("home", request("finish", "concede")).getString("code", null));
        var app = historyReader(4);
        execute("UPDATE compact_state SET snapshot='unreadable private snapshot'");
        JsonObject page = app.seekMatchRecords(id, 1, 8);
        assertEquals(2, page.getInt("total", -1));
        assertEquals(1, page.getInt("from", -1));
        assertEquals(2, page.getInt("next", -1));
        assertEquals(6, page.size());
        JsonObject frame = new Format4Json().readKeyframe(page.get("keyframe").toString());
        assertEquals(0, frame.get("view").asObject().getInt("revision", -1));
        JsonObject record = new Format4Json().readRecord(page.get("records").asArray().get(0).toString());
        assertEquals(1, record.getInt("revision", -1));
        assertEquals("FULL_TIME", record.getString("kind", null));
        assertTrue(app.matchRecordPage(id, 2, 8).get("records").asArray().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> app.seekMatchRecords(id, 2, 1));
        assertThrows(IllegalArgumentException.class, () -> app.matchRecordPage(id, 3, 1));
        execute("UPDATE compact_record SET keyframe=JSON_SET(keyframe,'$.formatVersion',99) WHERE revision=0");
        assertEquals("RECOVERY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
            () -> app.seekMatchRecords(id, 1, 1)).code);
        execute("UPDATE compact_record SET keyframe=NULL WHERE revision=0");
        assertEquals("RECOVERY_CORRUPT", assertThrows(MatchService.Failure.class,
            () -> app.seekMatchRecords(id, 1, 1)).code);
        execute("UPDATE compact_record SET record_json=JSON_SET(record_json,'$.formatVersion',99) WHERE revision=1");
        assertEquals("RECOVERY_UNSUPPORTED", assertThrows(MatchService.Failure.class,
            () -> app.matchRecordPage(id, 1, 1)).code);
        execute("UPDATE compact_record SET record_json=JSON_SET(record_json,'$.formatVersion',4,'$.offer','private') WHERE revision=1");
        assertEquals("RECOVERY_CORRUPT", assertThrows(MatchService.Failure.class,
            () -> app.matchRecordPage(id, 1, 1)).code);
    }

    @Test void completedPreparationAgreesWithTheFinalRecordAndRejectsAChangedSeal() throws Exception {
        var service = new MatchService(new JdbcMatchRepository(CompactMatchStoreTest::direct), null, null);
        var app = SetupApplication.compactForTests(fixture.server, service, Clock.systemUTC(), store);
        assertEquals("ACCEPTED", app.handle("home", request("finish", "concede")).getString("code", null));
        MatchDocument completed = service.load("away", id).document;
        assertEquals(MatchDocument.Lifecycle.COMPLETED, completed.lifecycle);
        var request = new MatchResultJson.Query("result", id, MatchResultJson.Kind.METADATA);
        var endpoint = new MatchResultJson();
        var reply = endpoint.read(app, "away", request);
        assertEquals("ACCEPTED", reply.code());
        assertEquals(1, reply.metadata().asObject().getInt("finalRevision", -1));
        var record = app.matchRecordPage(id, 1, 1).get("records").asArray().get(0).asObject();
        assertEquals("FULL_TIME", record.getString("kind", null));
        assertEquals(record.get("at").asLong(), app.completedAt(completed));

        JsonObject tampered = new MatchJson().encode(completed);
        tampered.get("completion").asObject().set("digest", "0".repeat(64));
        try (var db = direct(); var update = db.prepareStatement(
            "UPDATE ffb_prepared_matches SET document_json=? WHERE match_id=?")) {
            update.setString(1, tampered.toString());
            update.setString(2, id);
            assertEquals(1, update.executeUpdate());
        }
        assertEquals("RECOVERY_CORRUPT", endpoint.read(app, "away", request).code());
    }

    @Test void participantResultReadsTheBoundedTurnIndexWithoutOpeningTheSnapshot() throws Exception {
        var request = new MatchResultJson.Query("result", id, MatchResultJson.Kind.WITH_HISTORY);
        var app = worker();
        var endpoint = new MatchResultJson();
        assertEquals("NOT_COMPLETED", endpoint.read(app, "home", request).code());
        JsonArray expected = new JsonArray();
        for (int index = 0; index < 24; index++) {
            if (index == 12) app = worker();
            JsonObject view = app.handle("home", request("inspect-" + index, "load")).get("state").asObject();
            String role = view.getString("actor", null);
            if ("away".equals(role)) view = app.handle(role, request("inspect-away-" + index, "load")).get("state").asObject();
            JsonObject input = fixture.recordedDecision(view, "turn-index-" + index, index);
            JsonObject decision = app.handle(role, input);
            assertEquals("ACCEPTED", decision.getString("code", null));
            int revision = decision.get("state").asObject().get("revision").asInt();
            var record = app.matchRecordPage(id, revision, 1).get("records").asArray().get(0).asObject();
            for (var value : record.get("presentation").asArray()) {
                var marker = value.asObject();
                if (!"turnStart".equals(marker.getString("kind", null))) continue;
                var cursor = marker.get("cursor").asObject();
                assertEquals("turnPlay", cursor.getString("phase", null));
                expected.add(new JsonObject().add("revision", revision).add("half", cursor.get("half"))
                    .add("actor", cursor.get("team")).add("number", cursor.get("turn")));
                var committed = store.load(id, null, null);
                assertEquals(cursor, committed.payload().get("recordedView").asObject().get("phaseCursor"));
                app = worker();
                assertTrue(app.handle(role, input).getBoolean("duplicate", false));
                assertEquals(committed, store.load(id, null, null), "Cold retry must preserve cursor, index and digest");
            }
        }
        assertFalse(expected.isEmpty());
        app = worker();
        assertEquals("ACCEPTED", app.handle("home", request("finish", "concede").set("expectedRevision", 24)).getString("code", null));
        try (var db = direct(); var query = db.createStatement();
             var row = query.executeQuery("SELECT JSON_EXTRACT(summary, '$.turns'), playable_until FROM compact_state")) {
            assertTrue(row.next());
            assertEquals(expected, JsonArray.readFrom(row.getString(1)));
            assertEquals(0, row.getLong(2));
        }
        execute("UPDATE compact_state SET snapshot='unreadable private snapshot'");
        var service = new MatchService(new JdbcMatchRepository(CompactMatchStoreTest::direct), null, null);
        var reader = SetupApplication.compactForTests(fixture.server, service, Clock.systemUTC(), store);
        var result = endpoint.read(reader, "away", request);
        assertEquals("ACCEPTED", result.code());
        assertEquals(4, result.metadata().asObject().getInt("formatVersion", -1));
        assertEquals(26, result.metadata().asObject().getInt("eventCount", -1));
        assertEquals(expected, result.history().asObject().get("turns"));
        for (var value : expected) {
            var stop = value.asObject();
            int target = stop.get("revision").asInt();
            var page = reader.seekMatchRecords(id, target, 8);
            var view = page.get("keyframe").asObject().get("view").asObject();
            while (view.get("revision").asInt() < target) {
                for (var row : page.get("records").asArray()) {
                    view = new RecordedViewReducer().apply(view, row.asObject());
                    if (view.get("revision").asInt() == target) break;
                }
                if (view.get("revision").asInt() < target)
                    page = reader.matchRecordPage(id, page.get("next").asInt(), 8);
            }
            var cursor = view.get("phaseCursor").asObject();
            assertEquals("turnPlay", cursor.getString("phase", null));
            assertEquals(stop.get("actor"), cursor.get("team"));
            assertEquals(stop.get("half"), cursor.get("half"));
            assertEquals(stop.get("number"), cursor.get("turn"));
        }
        execute("UPDATE compact_state SET summary=JSON_REMOVE(summary, '$.turns')");
        assertEquals("RECOVERY_CORRUPT", endpoint.read(reader, "away", request).code());
        assertEquals("ACCEPTED", endpoint.read(reader, "away",
            new MatchResultJson.Query("metadata", id, MatchResultJson.Kind.METADATA)).code());
        assertEquals("AUTHENTICATION_REQUIRED", endpoint.read(worker(), null, request).code());
    }

    @Test void aLargeStoredRecordTravelsAloneAndTheCursorStillAdvances() throws Exception {
        worker().handle("home", request("finish", "concede"));
        var app = historyReader(4);
        JsonObject record = app.matchRecordPage(id, 1, 1).get("records").asArray().get(0).asObject();
        execute("INSERT INTO compact_record SELECT match_id,2,3,JSON_SET(record_json,'$.revision',2,"
            + "'$.patch.baseRevision',1),NULL FROM compact_record WHERE revision=1");
        execute("UPDATE compact_state SET revision=2,generation=3");
        JsonArray changes = new JsonArray();
        JsonObject change = new JsonObject().add("modelChangeId", "fieldModelSetPlayerState")
            .add("modelChangeKey", "p".repeat(200)).add("modelChangeValue", 0);
        for (int index = 0; index < 2048; index++) changes.add(change);
        record.get("outcomes").asArray().get(0).asObject()
            .set("modelChangeList", new JsonObject().add("modelChangeArray", changes));
        String encoded = new Format4Json().encode(record);
        assertTrue(encoded.length() > 512 * 1024);
        try (var db = direct(); var update = db.prepareStatement("UPDATE compact_record SET record_json=? WHERE revision=1")) {
            update.setBytes(1, encoded.getBytes(StandardCharsets.UTF_8));
            assertEquals(1, update.executeUpdate());
        }
        for (int from = 0; from < 3; from++) {
            JsonObject page = app.matchRecordPage(id, from, 8);
            assertEquals(from + 1, page.getInt("next", -1));
            assertEquals(from, page.get("records").asArray().get(0).asObject().getInt("revision", -1));
        }
        execute("DELETE FROM compact_record WHERE revision=2");
        assertEquals("RECOVERY_CORRUPT", assertThrows(MatchService.Failure.class,
            () -> app.matchRecordPage(id, 0, 8)).code);
    }

    @Test void reconstructedCoachPageStopsAtTheByteLimitAndResumesAtTheOmittedRecord() throws Exception {
        worker().handle("home", request("finish", "concede"));
        var app = worker();
        var raw = app.matchRecordPage(id, 0, 8).get("records").asArray();
        var second = raw.get(1).asObject();
        var changes = new JsonArray();
        second.get("outcomes").asArray().get(0).asObject()
            .set("modelChangeList", new JsonObject().add("modelChangeArray", changes));
        var codec = new Format4Json();
        var size = new Utf8Size();
        int limit = 512 * 1024;
        // Fill the stored page just below its cap so reconstructing the full boards pushes it over.
        var change = new JsonObject().add("modelChangeId", "fieldModelSetPlayerState")
            .add("modelChangeKey", "é".repeat(100)).add("modelChangeValue", 0);
        long room = limit - size.bytes(codec.encode(raw.get(0).asObject())) - size.bytes(codec.encode(second));
        long changeBytes = size.bytes(codec.encode(change)) + 1;
        for (int index = 0; index < room / changeBytes; index++) changes.add(change);
        try (var db = direct(); var update = db.prepareStatement("UPDATE compact_record SET record_json=? WHERE revision=1")) {
            update.setBytes(1, codec.encode(second).getBytes(StandardCharsets.UTF_8));
            assertEquals(1, update.executeUpdate());
        }
        assertEquals(2, app.matchRecordPage(id, 0, 8).getInt("next", -1), "Both stored records fit in one page");

        var first = app.authorizedTranscriptPage(id, 0, 1, () -> {}).get("records").asArray();
        var last = app.authorizedTranscriptPage(id, 1, 1, () -> {}).get("records").asArray();
        assertTrue(size.bytes(first.get(0).toString()) + size.bytes(last.get(0).toString()) > limit,
            "The reconstructed coach records exceed the page cap together");
        var page = app.authorizedTranscriptPage(id, 0, 8, () -> {});
        assertEquals(first, page.get("records"));
        assertEquals(2, page.getInt("total", -1));
        assertEquals(1, page.getInt("next", -1));
        var continuation = app.authorizedTranscriptPage(id, page.getInt("next", -1), 8, () -> {});
        assertEquals(last, continuation.get("records"));
        assertEquals(2, continuation.getInt("next", -1));
    }

    private long handlerReads(JdbcRequestConnections pool) throws SQLException {
        long reads = 0;
        try (var db = pool.open(); var sql = db.createStatement();
             var rows = sql.executeQuery("SHOW SESSION STATUS LIKE 'Handler_read%'")) {
            while (rows.next()) reads += rows.getLong(2);
        }
        return reads;
    }

    @Test void longMatchReadsHaveBoundedIndexedWindowsAndRefuseMissingRevisions() throws Exception {
        int last = 16392;
        // Fixed-size public patches and the seed roster at every 32nd revision isolate seek cost.
        // The projection is intentionally constant across this synthetic match.
        JsonObject patch = new JsonObject().add("baseRevision", 0).add("sections", new JsonObject())
            .add("removeSections", new JsonArray()).add("players", new JsonArray()).add("removePlayers", new JsonArray());
        JsonObject record = new JsonObject().add("formatVersion", 4).add("revision", 1).add("matchId", id)
            .add("kind", "ACTION").add("actor", new JsonObject().add("side", "home").add("teamId", id + ":home"))
            .add("at", 1).add("decision", new JsonObject().add("operation", "action")).add("outcomes", new JsonArray())
            .add("presentation", new JsonArray()).add("patch", patch);
        try (var db = direct(); var insert = db.prepareStatement(
            "INSERT INTO compact_record SELECT seed.match_id,seq,seq+1,"
                + "JSON_SET(?, '$.revision', seq, '$.patch.baseRevision', seq-1),"
                + "IF(MOD(seq,32)=0,JSON_SET(seed.keyframe,'$.view.revision',seq),NULL) "
                + "FROM seq_1_to_16392 CROSS JOIN compact_record seed WHERE seed.revision=0")) {
            insert.setString(1, record.toString());
            assertEquals(last, insert.executeUpdate());
        }
        execute("UPDATE compact_state SET revision=16392, generation=16393, terminal=TRUE");
        int[] anchors = {0, 8192, 16384};
        long[][] timings = new long[anchors.length][101];
        var reader = historyReader(4);
        String pooledUrl = URL + "?connectTimeout=500&socketTimeout=1500&sessionVariables=innodb_lock_wait_timeout=1";
        try (var pool = new JdbcRequestConnections(pooledUrl, ContractDatabase.user(), PASSWORD, true)) {
            var history = new CompactMatchHistory(pool::open, id, last + 1);
            for (int anchor : anchors) {
                long before = handlerReads(pool);
                var frame = history.keyframeAtOrBefore(anchor + 8);
                history.recordPage(frame.revision() + 1, 8);
                long reads = handlerReads(pool) - before;
                // One keyframe lookup and two eight-row index ranges, each with an end probe.
                assertTrue(reads > 0 && reads <= 19, "Handler reads at revision " + anchor + ": " + reads);
                assertEquals(1, pool.connectionAttempts(), "History queries must reuse the pooled session");
            }
        }
        for (int sample = -3; sample < timings[0].length; sample++) {
            for (int index = 0; index < anchors.length; index++) {
                int anchor = anchors[index];
                long start = System.nanoTime();
                JsonObject page = reader.seekMatchRecords(id, anchor + 8, 8);
                if (sample >= 0) timings[index][sample] = System.nanoTime() - start;
                assertEquals(anchor, page.get("keyframe").asObject().get("view").asObject().getInt("revision", -1));
                assertEquals(anchor + 1, page.getInt("from", -1));
                assertEquals(anchor + 9, page.getInt("next", -1));
                assertEquals(8, page.get("records").asArray().size());
            }
        }
        for (int index = 0; index < anchors.length; index++) {
            Arrays.sort(timings[index]);
            System.out.printf("RANGE_DB anchor=%d median=%.2f ms p99=%.2f ms%n",
                anchors[index], timings[index][50] / 1e6, timings[index][99] / 1e6);
        }
        execute("DELETE FROM compact_record WHERE revision IN (8196,16392)");
        assertThrows(MatchService.Failure.class, () -> reader.seekMatchRecords(id, 8200, 8));
        assertThrows(MatchService.Failure.class, () -> reader.matchRecordPage(id, 16385, 8));
    }

    @Test void digestCommitsCanonicalRecordBytesInOrderAndSkipsSameRevisionWrites() throws Exception {
        var app = worker();
        app.handle("home", request("save", "saveRequest"));
        app.handle("home", request("terminal", "concede"));
        byte[] running = new byte[32];
        int count = 0;
        try (var db = direct(); var sql = db.createStatement(); var rows = sql.executeQuery(
            "SELECT revision,record_json FROM compact_record ORDER BY revision")) {
            while (rows.next()) {
                assertEquals(count++, rows.getInt(1));
                var hash = MessageDigest.getInstance("SHA-256");
                hash.update(running);
                running = hash.digest(rows.getBytes(2));
            }
        }
        assertEquals(2, count);
        var snapshot = JsonObject.readFrom(store.load(id, null, null).snapshot());
        assertEquals(HexFormat.of().formatHex(running), snapshot.get("historyBoundary").asObject().getString("digest", null));
    }

    @Test void auditRebuildsEveryFrameAndRejectsAlteredMissingAndReorderedRecords() throws Exception {
        var app = worker();
        for (int revision = 0; revision < Format4Json.KEYFRAME_INTERVAL + 1; revision++) {
            var view = app.handle("home", request("inspect", "load")).get("state").asObject();
            String role = view.getString("actor", null);
            view = app.handle(role, request("inspect", "load")).get("state").asObject();
            assertEquals("ACCEPTED", app.handle(role, fixture.recordedDecision(view, "move-" + revision, revision)).getString("code", null));
        }
        assertEquals("ACCEPTED", app.handle("home", request("finish", "concede").set("expectedRevision", Format4Json.KEYFRAME_INTERVAL + 1)).getString("code", null));
        try (var db = direct(); var sql = db.createStatement()) {
            db.setAutoCommit(false);
            var audit = new CompactHistoryAudit();
            audit.verify(db, id);
            for (String mutation : List.of("DELETE FROM compact_record WHERE revision=3",
                "UPDATE compact_record SET record_json=CONCAT(record_json,' ') WHERE revision=5",
                "UPDATE compact_record a JOIN compact_record b ON a.match_id=b.match_id AND b.revision=2 "
                    + "SET a.record_json=b.record_json,b.record_json=a.record_json WHERE a.revision=1",
                "UPDATE compact_record SET keyframe=NULL WHERE revision=0",
                "UPDATE compact_record SET keyframe='{}' WHERE revision=" + Format4Json.KEYFRAME_INTERVAL)) {
                assertTrue(sql.executeUpdate(mutation) > 0);
                assertThrows(IllegalArgumentException.class, () -> audit.verify(db, id));
                db.rollback();
            }
        }
    }

    @Test void fullTimeWorkerEarlyAndLate() throws Exception {
        try (var transport = new StateSyncWorker(fixture.server)) {
            measureTerminal(transport, "early", "home", request("early", "concede"));
            playToFinalDecision(transport);
        }
    }

    private void playToFinalDecision(StateSyncWorker transport) throws Exception {
        var session = fixture.session.engine();
        for (int revision = 0; revision < 2000; revision++) {
            var view = session.reply("inspect", "ACCEPTED", false, "home").get("state").asObject();
            String role = view.getString("actor", null);
            view = session.reply("inspect", "ACCEPTED", false, role).get("state").asObject();
            var req = fixture.recordedDecision(view, "late-" + revision, revision);
            assertEquals("ACCEPTED", session.apply(role, req).getString("code", null));
            if (session.isComplete()) {
                measureTerminal(transport, "late", role, req);
                measureRetainedClosure(req.get("expectedRevision").asInt());
                return;
            }
            assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, revision + 1L, session, null, () -> {}));
        }
        throw new AssertionError("Regular match did not reach full time");
    }

    // The terminal measurements leave the database at the last playable revision.
    private void measureRetainedClosure(int revision) throws Exception {
        execute("UPDATE compact_state SET snapshot=JSON_SET(snapshot,'$.engineVersion','other')");
        refreshSnapshotChecksum();
        var service = new MatchService(new JdbcMatchRepository(this::connection), null, null);
        var app = SetupApplication.compactForTests(fixture.server, service, Clock.systemUTC(), store);
        for (String operation : List.of("concessionStatus", "concede", "load")) {
            var command = request("retained-" + operation, operation);
            if ("concede".equals(operation)) command.set("expectedRevision", revision);
            long start = System.nanoTime();
            JsonObject reply;
            try (var ignored = WorkerTask.enter(System::nanoTime, start, WorkerTiming.NONE)) {
                reply = app.handle("home", command);
            }
            long elapsed = System.nanoTime() - start;
            assertEquals("ACCEPTED", reply.getString("code", null), reply::toString);
            var state = reply.get("state").asObject();
            boolean terminal = !"concessionStatus".equals(operation);
            assertEquals(terminal, "FULL_TIME".equals(state.getString("phase", null)));
            assertEquals(terminal ? revision + 1 : revision, state.getInt("revision", -1));
            System.out.printf("COMPACT_RETAINED late %s revision=%d elapsed=%.2f ms%n",
                operation, state.getInt("revision", -1), elapsed / 1e6);
        }
    }

    private void measureTerminal(StateSyncWorker transport, String stage, String role, JsonObject req) throws Exception {
        var service = new MatchService(new JdbcMatchRepository(this::connection), null, null);
        int revision = req.get("expectedRevision").asInt();
        long[] times = new long[100];
        try (var db = direct(); var sql = db.createStatement()) {
            sql.execute("CREATE TEMPORARY TABLE prior_state AS SELECT * FROM compact_state");
            sql.execute("CREATE TEMPORARY TABLE prior_document AS SELECT * FROM ffb_prepared_matches");
            for (int sample = -20; sample < times.length; sample++) {
                var app = SetupApplication.compactForTests(fixture.server, service, Clock.systemUTC(), store);
                var protocol = new FullTimeProtocolFixture(app, service, id);
                protocol.authenticate(transport);
                assertEquals("ACCEPTED", protocol.load(transport, "home", "warm-home").getString("code", null));
                assertEquals("ACCEPTED", protocol.load(transport, "away", "warm-away").getString("code", null));
                protocol.watch(transport);
                JsonObject message = new JsonObject(req).set("version", 2);
                long start = System.nanoTime();
                var result = protocol.send(transport, role, message);
                if (sample >= 0) times[sample] = System.nanoTime() - start;
                assertEquals("ACCEPTED", result.getString("code", null), result::toString);
                assertEquals(revision + 1, result.getInt("revision", -1));
                assertEquals("FULL_TIME", protocol.load(transport, role, "terminal").get("state").asObject().getString("phase", ""));
                if (sample == 0) new CompactHistoryAudit().verify(db, id);
                sql.executeUpdate("DELETE FROM compact_receipt");
                sql.executeUpdate("DELETE FROM compact_record WHERE revision>" + revision);
                sql.executeUpdate("UPDATE compact_state s JOIN prior_state p USING(match_id) SET s.revision=p.revision,"
                    + "s.generation=p.generation,s.snapshot=p.snapshot,s.digest=p.digest,s.checksum=p.checksum,s.summary=p.summary,"
                    + "s.terminal=p.terminal,s.playable_until=p.playable_until,s.computer_work_until=p.computer_work_until");
                sql.executeUpdate("UPDATE ffb_prepared_matches s JOIN prior_document p USING(match_id) SET "
                    + "s.document_version=p.document_version,s.document_json=p.document_json");
            }
            sql.execute("DROP TEMPORARY TABLE prior_state,prior_document");
        }
        Arrays.sort(times);
        System.out.printf("FULL_TIME %s revision=%d samples=100 worker-p99=%.2f ms%n", stage, revision, times[98] / 1e6);
    }

    @Test void sameRevisionReceiptRestoresPrivateSetupErrors() throws Exception {
        JsonObject req = request("refused", "confirm");
        String fingerprint = new JsonDigest().sha256(new CanonicalJson().encode(req, 1024 * 1024));
        var errors = new JsonArray().add("Place a player on the line of scrimmage");
        var receipt = new CompactMatchStore.Receipt("home", "refused", fingerprint, 0, "ILLEGAL_SETUP", errors.toString());
        assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, 1, fixture.session.engine(), receipt, () -> {}));
        var retry = worker().handleWithOutcome("home", req);
        assertFalse(retry.publish());
        assertTrue(retry.response().getBoolean("duplicate", false));
        assertEquals("ILLEGAL_SETUP", retry.response().getString("code", null));
        assertEquals(errors, retry.response().get("setupErrors"));
        assertNull(store.receipt(id, "away", "refused"));
        assertEquals(2, store.load(id, null, null).generation());
    }

    @Test void overlappingReservationsRefuseBeforeNativeWorkAndReleaseAfterward() {
        try (var first = store.reserve()) {
            assertEquals("STORAGE_UNAVAILABLE", assertThrows(MatchService.Failure.class, store::reserve).code);
        }
        try (var next = store.reserve()) {
            assertNotNull(next);
        }
    }

    @Test void independentlyChangedGenerationOrSnapshotFailsChecksumValidation() throws Exception {
        execute("UPDATE compact_state SET generation=generation+1");
        assertEquals("RECOVERY_CORRUPT", assertThrows(MatchService.Failure.class, () -> store.load(id, null, null)).code);
        execute("UPDATE compact_state SET generation=generation-1, snapshot=CONCAT(snapshot, ' ')");
        assertEquals("RECOVERY_CORRUPT", assertThrows(MatchService.Failure.class, () -> store.load(id, null, null)).code);
    }

    @Test void missingFinalRecordWithAnIntactPrefixRejectsRestore() throws Exception {
        assertTrue(worker().handleWithOutcome("home", request("last", "concede")).publish());
        execute("DELETE FROM compact_record WHERE revision=1");
        assertEquals("RECOVERY_CORRUPT", assertThrows(MatchService.Failure.class, () -> store.load(id, null, null)).code);
    }

    @Test void missingTailRejectsRestore() throws Exception {
        execute("DELETE FROM compact_record");
        assertEquals("RECOVERY_CORRUPT", assertThrows(MatchService.Failure.class, () -> store.load(id, null, null)).code);
    }
}
