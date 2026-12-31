package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.startup.StartupFixture;

import com.eclipsesource.json.JsonObject;

import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs application and native logic with committed checkpoints and receipts held by the test. */
public final class CompactApplicationFixture {
    private final CompactMatchStore store = mock(CompactMatchStore.class);
    private final Map<String, CompactMatchStore.State> rows = new HashMap<>();
    private final Map<ReceiptKey, CompactMatchStore.Receipt> receipts = new HashMap<>();
    private final Map<String, Long> reportedBytes = new HashMap<>();
    private final Set<String> unknownWrites = new HashSet<>();

    public CompactApplicationFixture() throws Exception {
        when(store.reserve()).thenReturn(mock(CompactMatchStore.Reservation.class));
        when(store.chat()).thenReturn(mock(CompactMatchChat.class));
        when(store.contains(anyString())).thenAnswer(call -> rows.containsKey(call.getArgument(0)));
        when(store.receipt(anyString(), anyString(), anyString())).thenAnswer(call -> receipts.get(
            new ReceiptKey(call.getArgument(0), call.getArgument(1), call.getArgument(2))));
        when(store.load(anyString(), nullable(String.class), nullable(String.class), any())).thenAnswer(call -> {
            String id = call.getArgument(0);
            var row = rows.get(id);
            if (row == null) return null;
            LongConsumer admit = call.getArgument(3);
            long bytes = reportedBytes.getOrDefault(id, row.snapshotBytes());
            admit.accept(bytes);
            var receipt = receipts.get(new ReceiptKey(id, call.getArgument(1), call.getArgument(2)));
            return new CompactMatchStore.State(row.generation(), row.revision(), row.snapshot(), bytes,
                receipt, row.turns(), row.incompatible(), row.terminal(), row.playableUntil(), row.digest());
        });
        when(store.commit(anyString(), anyLong(), any(), nullable(CompactMatchStore.Receipt.class),
            any(), any(), any())).thenAnswer(call -> write(call.getArgument(0), call.getArgument(1),
                call.getArgument(2), call.getArgument(3), call.getArgument(4), call.getArgument(5)));
    }

    public SetupApplication application(FantasyFootballServer server, MatchService matches) {
        return application(server, matches, Clock.systemUTC());
    }

    public SetupApplication application(FantasyFootballServer server, MatchService matches, Clock clock) {
        return SetupApplication.compactForTests(server, matches, clock, store);
    }

    SetupApplication application(FantasyFootballServer server, MatchService matches, Clock clock, MatchMemoryBudget budget) {
        return SetupApplication.compactForTests(server, matches, clock, store, budget);
    }

    void reportSnapshotBytes(String id, long bytes) {
        reportedBytes.put(id, bytes);
    }

    void unknownNextWrite(String id) {
        unknownWrites.add(id);
    }

    void stubReads(CompactSessionFixture fixture) throws Exception {
        var summary = fixture.engine().rowSummary();
        String id = summary.matchId();
        when(store.summaries(eq(List.of(id)), any()))
            .thenReturn(Map.of(id, new MatchRowSummary.Stored(row(id).generation(), summary)));
        when(store.openHistory(id)).thenReturn(fixture.history());
        when(store.chat().page(id, 0, 1)).thenReturn(new JsonObject().add("total", 0));
    }

    void seed(CompactSessionFixture fixture) {
        var session = fixture.engine();
        var summary = session.rowSummary();
        String snapshot = fixture.snapshot();
        rows.put(summary.matchId(), new CompactMatchStore.State(1, session.revision(), snapshot,
            new Utf8Size().bytes(snapshot), null, List.of(), false, session.isComplete(), summary.playableUntil(),
            session.compactHistory().digest()));
    }

    CompactMatchStore.State row(String id) {
        return rows.get(id);
    }

    static JsonObject sealHeader(MatchDocument active) {
        var server = mock(FantasyFootballServer.class);
        new StartupFixture().install(server);
        var definition = server.rulesResolver().resolve(active);
        return new MatchProvenance(definition.selection(), definition.settings(), active.home.team)
            .write(new JsonObject().add("formatVersion", CompletedMatch.SEAL_VERSION));
    }

    public static MatchDocument completed(MatchDocument active, long completedAt) {
        var seal = sealHeader(active).add("matchId", active.matchId)
            .add("finalRevision", 1).add("recordCount", 2).add("digest", CompactRecordDigest.SEED)
            .add("completedAt", completedAt).add("homeScore", 1).add("awayScore", 0);
        return active.completed(new CompletedMatch(seal, active));
    }

    private CompactMatchWrite.Result write(String id, long expected, SetupSession session,
        CompactMatchStore.Receipt receipt, LongConsumer admit, Runnable release) {
        var row = rows.get(id);
        long generation = row == null ? 0 : row.generation();
        if (generation != expected) {
            session.discardCompact(release);
            return CompactMatchWrite.Result.CONFLICT;
        }
        var capture = session.compactCapture();
        String digest = row == null ? CompactRecordDigest.SEED : row.digest();
        if (capture != null) digest = new CompactRecordDigest().advance(digest, capture.record().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var committed = new CompactMatchWrite.History(session.revision() + 1, 0, digest);
        var summary = session.rowSummary();
        return session.writeCompactSnapshot(committed, candidate -> {
            long bytes = reportedBytes.getOrDefault(id, new Utf8Size().bytes(candidate.snapshot()));
            boolean unknown = unknownWrites.remove(id);
            admit.accept(bytes);
            if (unknown) return CompactMatchWrite.Result.UNKNOWN;
            rows.put(id, new CompactMatchStore.State(generation + 1, session.revision(), candidate.snapshot(),
                bytes, receipt, List.of(), false, session.isComplete(), summary.playableUntil(), committed.digest()));
            if (receipt != null) receipts.put(new ReceiptKey(id, receipt.actor(), receipt.requestId()), receipt);
            return CompactMatchWrite.Result.DURABLE;
        }, release);
    }

    private record ReceiptKey(String matchId, String actor, String requestId) { }
}
