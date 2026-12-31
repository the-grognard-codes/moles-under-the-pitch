package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.skilluse.SkillUsePreferences;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/** Drives an isolated native engine and keeps the public records and receipts outside its snapshot. */
public final class CompactSessionFixture {
    private final FantasyFootballServer server;
    private final MatchDocument document;
    private final SetupSession engine;
    private final boolean autoCommit;
    private final Map<Integer, String> records = new HashMap<>();
    private final Map<Integer, String> views = new HashMap<>();
    private CompactMatchWrite.Capture lastCapture;
    private final Map<Request, String> receipts = new HashMap<>();

    public CompactSessionFixture(FantasyFootballServer server, MatchDocument document, long engineId,
        boolean defaultSetup, boolean saveResume) {
        this(server, document, engineId, defaultSetup, saveResume, true);
    }

    CompactSessionFixture(FantasyFootballServer server, MatchDocument document, long engineId,
        boolean defaultSetup, boolean saveResume, boolean autoCommit) {
        this(server, document, new SetupSession(server, document, engineId, defaultSetup, saveResume), autoCommit);
        if (autoCommit) snapshot();
    }

    CompactSessionFixture(FantasyFootballServer server, MatchDocument document, SetupSession activated) {
        this(server, document, activated, true);
        snapshot();
    }

    public CompactSessionFixture(FantasyFootballServer server, MatchDocument document, String snapshot) {
        this(server, document, new SetupSession(server, document, checkedSnapshot(snapshot)), true);
    }

    private CompactSessionFixture(FantasyFootballServer server, MatchDocument document, SetupSession engine,
        boolean autoCommit) {
        this.server = server;
        this.document = document;
        this.engine = engine;
        this.autoCommit = autoCommit;
    }

    private static JsonObject checkedSnapshot(String snapshot) {
        JsonObject payload = JsonObject.readFrom(snapshot);
        if (!SetupSession.supportsCompactSnapshot(payload)) throw new IllegalArgumentException("Unsupported compact snapshot");
        return payload;
    }

    public SetupSession engine() {
        return engine;
    }

    public String snapshot() {
        var capture = engine.compactCapture();
        var prior = engine.compactHistory();
        String digest = prior == null ? CompactRecordDigest.SEED : prior.digest();
        if (capture != null) digest = new CompactRecordDigest().advance(digest, capture.record().getBytes(StandardCharsets.UTF_8));
        var boundary = new CompactMatchWrite.History(engine.revision() + 1, prior == null ? 0 : prior.chatCount(), digest);
        String[] snapshot = new String[1];
        var durable = engine.writeCompactSnapshot(boundary, candidate -> {
            snapshot[0] = candidate.snapshot();
            if (candidate.capture() != null) {
                lastCapture = candidate.capture();
                records.put(engine.revision(), candidate.capture().record());
                views.put(engine.revision(), JsonObject.readFrom(candidate.snapshot()).get("recordedView").toString());
            }
            return CompactMatchWrite.Result.DURABLE;
        }, () -> {});
        if (durable != CompactMatchWrite.Result.DURABLE) throw new IllegalStateException("Fixture checkpoint was not committed");
        return snapshot[0];
    }

    JsonArray nativeOutcomes(int revision) {
        var capture = engine.compactCapture() == null ? lastCapture : engine.compactCapture();
        if (capture == null || capture.revision() != revision)
            throw new IllegalArgumentException("No native outcomes in the fixture at revision " + revision);
        return JsonArray.readFrom(capture.nativeOutcomes());
    }

    public JsonObject transcriptPage(int from, int limit) {
        if (engine.compactCapture() != null) snapshot();
        try {
            var presenters = server.presentation().bind(server.rulesResolver().selection(document));
            return new CompactCoachTranscript(document, presenters.splash()).page(history(), from, limit, () -> {});
        } catch (java.sql.SQLException impossible) {
            throw new AssertionError(impossible);
        }
    }

    MatchRecordHistory history() {
        return new MatchRecordHistory() {
            @Override public MatchRecordHistory.Keyframe keyframeAtOrBefore(int revision) {
                // The fixture holds each view, so it can start directly at the requested revision.
                String view = views.get(revision);
                if (view == null) throw new IllegalArgumentException("No fixture view at revision " + revision);
                return new MatchRecordHistory.Keyframe(revision, JsonObject.readFrom(view));
            }

            @Override public JsonObject recordPage(int from, int limit) {
                int total = engine.revision() + 1;
                JsonArray page = new JsonArray();
                for (int revision = from; revision < total && page.size() < limit; revision++) {
                    String record = records.get(revision);
                    if (record == null) throw new IllegalArgumentException("No fixture record at revision " + revision);
                    page.add(JsonObject.readFrom(record));
                }
                return new JsonObject().add("total", total).add("records", page);
            }
        };
    }

    public CompactSessionFixture restart() {
        return restore(snapshot());
    }

    public CompactSessionFixture restore(String snapshot) {
        var restored = new CompactSessionFixture(server, document, snapshot);
        restored.lastCapture = lastCapture;
        restored.records.putAll(records);
        restored.views.putAll(views);
        restored.receipts.putAll(receipts);
        return restored;
    }

    public JsonObject apply(String role, JsonObject request) {
        return apply(role, request, System.currentTimeMillis());
    }

    public JsonObject apply(String role, JsonObject request, long time) {
        return decide(role, request, () -> engine.apply(role, request, time), engine.isStagedRequest(request));
    }

    public JsonObject saveResume(String role, JsonObject request, long time) {
        return decide(role, request, () -> engine.saveResume(role, request, time), false);
    }

    private record Request(String role, String id) { }

    private JsonObject decide(String role, JsonObject request, Supplier<JsonObject> apply, boolean staged) {
        if (!autoCommit) return apply.get();
        if (engine.compactCapture() != null) snapshot();
        var key = new Request(role, request.getString("requestId", null));
        String fingerprint = new CanonicalJson().encode(request, 1024 * 1024);
        String accepted = receipts.get(key);
        if (accepted != null) {
            if (!fingerprint.equals(accepted)) throw new MatchService.Failure("REQUEST_ID_REUSED");
            return engine.reply(key.id(), "ACCEPTED", true, role);
        }
        var response = apply.get();
        if (!staged && "ACCEPTED".equals(response.getString("code", null))) {
            if (engine.compactCapture() != null) snapshot();
            receipts.put(key, fingerprint);
        }
        return response;
    }

    public boolean expireReactiveDecision(long time) {
        if (autoCommit && engine.compactCapture() != null) snapshot();
        boolean expired = engine.expireReactiveDecision(time);
        if (autoCommit && expired) snapshot();
        return expired;
    }

    public void configureSkillUsePreferences(SkillUsePreferences home, SkillUsePreferences away) {
        engine.configureSkillUsePreferences(home, away);
    }

    public void validateComputerDecision(JsonObject request) {
        engine.validateComputerDecision(request);
    }

    public void acceptComputerDecision(JsonObject request) {
        engine.acceptComputerDecision(request);
    }

    public void startSaveResumeRetention(long now) {
        engine.startSaveResumeRetention(now);
    }

    public void recordPlayerActivity(String role, long now) {
        engine.recordPlayerActivity(role, now);
    }

    public JsonObject decorateSaveResume(JsonObject response) {
        return engine.decorateSaveResume(response);
    }

    public JsonObject decorateSaveResumeState(JsonObject state) {
        return engine.decorateSaveResumeState(state);
    }

    public boolean isStagedRequest(JsonObject request) {
        return engine.isStagedRequest(request);
    }

    public JsonObject forceConfirmStage(long now) {
        var response = engine.forceConfirmStage(now);
        if (autoCommit && engine.compactCapture() != null) snapshot();
        return response;
    }

    public JsonObject reply(String requestId, String code, boolean duplicate, String role) {
        return engine.reply(requestId, code, duplicate, role);
    }

    public JsonObject routePreview(String role, int expectedRevision, JsonArray points) {
        return engine.routePreview(role, expectedRevision, points);
    }

    public JsonObject movementRange(String role, int expectedRevision, String playerId) {
        return engine.movementRange(role, expectedRevision, playerId);
    }

    public JsonObject movementPreview(String role, int expectedRevision, String playerId, String kind, String targetPlayerId, JsonArray points) {
        return engine.movementPreview(role, expectedRevision, playerId, kind, targetPlayerId, points);
    }

    public JsonObject movementPreview(String role, int expectedRevision, String playerId, String kind, String targetPlayerId, JsonObject targetSquareValue, JsonArray points) {
        return engine.movementPreview(role, expectedRevision, playerId, kind, targetPlayerId, targetSquareValue, points);
    }
    public int revision() {
        return engine.revision();
    }

    public JsonObject spectatorView() {
        return engine.spectatorView();
    }

    public JsonObject browseSummary() {
        return engine.browseSummary();
    }

    public boolean isComplete() {
        return engine.isComplete();
    }

    public boolean isFailed() {
        return engine.isFailed();
    }

    public boolean usesSaveResume() {
        return engine.usesSaveResume();
    }

    public boolean usesStagedPlacements() {
        return engine.usesStagedPlacements();
    }

    public boolean abandonIfInactive(long now) {
        return engine.abandonIfInactive(now);
    }

    public boolean expireSaveResumeProposal(long now) {
        return engine.expireSaveResumeProposal(now);
    }

    boolean hasPendingReactiveDecision() {
        return engine.hasPendingReactiveDecision();
    }

    JsonObject computerProjection() {
        return engine.computerProjection();
    }

    CompactMatchWrite.Capture compactCapture() {
        return engine.compactCapture();
    }

    JsonObject stagedPlacement() {
        return engine.stagedPlacement();
    }
}
