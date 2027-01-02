package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.BrowserConnection;
import com.fumbbl.ffb.server.local.BrowserSavedTeamJson;
import com.fumbbl.ffb.server.local.BrowserTeamJson;
import com.fumbbl.ffb.server.local.BrowserV2Adapter;
import com.fumbbl.ffb.server.team.SavedTeamRepository;
import com.fumbbl.ffb.server.team.SavedTeamService;
import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Synthetic application probe. The two in-memory stores never open a database connection. */
public final class TeamPerformanceProbe {
    private static final int WARMUP = 800, SAMPLES = 240;
    private static final String AWAY = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static final String AWAY_TEAM = "00000000-0000-4000-8000-000000000005";
    private enum Operation { list, load, edit, validate, catalog, prepare, join }
    private final Map<Operation, JsonArray> nanos = new LinkedHashMap<>();
    private final Map<Integer, String> observations = new LinkedHashMap<>();
    private final MemoryTeams rows = new MemoryTeams();
    private final PreparationStore matches = new PreparationStore();
    private final RosterCatalog catalog = new RosterCatalog();
    private final SavedTeamService teams = new SavedTeamService(rows, catalog);
    private final BrowserSavedTeamJson saved = new BrowserSavedTeamJson(teams, true);
    private final BrowserTeamJson browser = new BrowserTeamJson(catalog);
    private final V2PreparationService preparation = new V2PreparationService(matches::open, teams, catalog,
        Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    private final PreparationClient creator;
    private final PreparationClient opponent;
    private final List<SavedTeamRepository.Record> fixtures;
    private final SavedTeamRepository.Record away;
    private final boolean slowdown;

    private TeamPerformanceProbe(Path directory, boolean slowdown) throws Exception {
        this.slowdown = slowdown;
        List<SavedTeamRepository.Record> docs = new ArrayList<>();
        for (int version : List.of(2, 3, 4)) {
            docs.add(record(Files.readString(directory.resolve("format-" + version + ".json"))));
        }
        fixtures = List.copyOf(docs);
        JsonObject copy = JsonObject.readFrom(fixtures.getLast().json).set("teamId", AWAY_TEAM);
        copy.get("owner").asObject().set("subject", AWAY);
        away = record(copy.toString());
        creator = new PreparationClient(fixtures.get(1).owner);
        opponent = new PreparationClient(away.owner);
        for (Operation operation : Operation.values()) nanos.put(operation, new JsonArray());
    }

    public static void main(String[] args) throws Exception {
        new TeamPerformanceProbe(Path.of(args[0]), Boolean.parseBoolean(args[1])).run();
    }

    private void run() {
        for (int iteration = 0; iteration < WARMUP + SAMPLES; iteration++) {
            boolean measured = iteration >= WARMUP;
            int scenario = iteration % 4;
            String observation = sample(scenario, measured).toString();
            String previous = observations.putIfAbsent(scenario, observation);
            require(previous == null || previous.equals(observation), "unmatched result in scenario " + scenario);
        }
        JsonObject raw = new JsonObject();
        nanos.forEach((operation, times) -> raw.add(operation.name(), times));
        JsonArray behavior = new JsonArray();
        observations.values().forEach(value -> behavior.add(JsonObject.readFrom(value)));
        System.out.println("TEAM_PROBE " + new JsonObject().add("warmup", WARMUP).add("slowdown", slowdown)
            .add("nanos", raw).add("observations", behavior));
    }

    private JsonObject sample(int scenario, boolean measured) {
        rows.reset(fixtures, away);
        matches.reset();
        SavedTeamRepository.Record fixture = fixtures.get(1 + scenario % 2);
        String owner = fixture.owner, id = fixture.teamId;
        String listRequest = request("savedTeam", "list").toString();
        String loadRequest = request("savedTeam", "load").add("teamId", id).toString();
        JsonObject listed = time(Operation.list, measured, () -> saved.handle(owner, listRequest));
        JsonObject loaded = time(Operation.load, measured, () -> saved.handle(owner, loadRequest));
        requireCode(listed, "OK");
        requireCode(loaded, "OK");
        JsonArray summaries = listed.get("teams").asArray();
        require(summaries.size() == 3 && "MIGRATION_REQUIRED".equals(
            summaries.get(0).asObject().getString("eligibility", null)), "expected the three historical rows");
        require(JsonObject.readFrom(fixture.json).equals(loaded.get("document")), "load changed the saved choices");
        require(rows.find(owner, id) == fixture, "load replaced a saved row");

        JsonObject editDraft = JsonObject.readFrom(loaded.get("document").asObject().get("draft").toString());
        editDraft.get("resources").asObject().set("rerolls", 3);
        JsonObject checkDraft = JsonObject.readFrom(editDraft.toString());
        boolean valid = scenario < 2;
        if (!valid) checkDraft.get("resources").asObject().set("rerolls", 99);
        JsonObject evaluated = time(Operation.validate, measured, () -> browser.evaluate("validation", checkDraft));
        require(evaluated.get("valid").asBoolean() == valid, "draft validity changed");
        String roster = scenario % 2 == 0 ? "human" : "orc";
        JsonObject projectedCatalog = time(Operation.catalog, measured, () -> browser.catalog("catalog", roster));
        require(roster.equals(projectedCatalog.getString("rosterId", null))
            && projectedCatalog.get("positions").asArray().size() > 0, "projected catalog absent");

        int nextVersion = fixture.documentVersion + 1;
        String updateRequest = request("savedTeam", "update").add("teamId", id)
            .add("expectedDocumentVersion", fixture.documentVersion).add("draft", editDraft).toString();
        JsonObject edited = time(Operation.edit, measured, () -> saved.handle(owner, updateRequest));
        requireCode(edited, "OK");
        SavedTeamRepository.Record updated = rows.find(owner, id);
        require(updated.documentVersion == nextVersion && JsonObject.readFrom(updated.json).equals(edited.get("document")),
            "edit did not store the new version and choices");
        require(edited.get("document").asObject().get("draft").asObject().get("resources").asObject()
            .getInt("rerolls", 0) == 3, "reroll edit was not applied");

        JsonObject create = request("preparedMatch", "create").add("teamId", id).add("expectedDocumentVersion", nextVersion);
        String createRequest = create.set("version", 2).toString();
        JsonObject prepared = JsonObject.readFrom(time(Operation.prepare, measured, () -> creator.exchange(createRequest)));
        requireCode(prepared, "ACCEPTED");
        String code = prepared.getString("invitationCode", "");
        require(code.length() == 22, "missing invitation");
        String privatePreparation = matches.document;
        JsonObject join = request("preparedMatch", "join").add("teamId", away.teamId)
            .add("invitationCode", code).add("expectedDocumentVersion", away.documentVersion);
        String joinRequest = join.set("version", 2).toString();
        JsonObject joined = JsonObject.readFrom(time(Operation.join, measured, () -> opponent.exchange(joinRequest)));
        requireCode(joined, "ACCEPTED");
        JsonObject preparedDocument = prepared.get("document").asObject(), joinedDocument = joined.get("document").asObject();
        require(preparedDocument.get("home").equals(joinedDocument.get("home")), "joining altered the frozen home team");
        require("WAITING_FOR_OPPONENT".equals(preparedDocument.getString("lifecycle", null))
            && "AWAITING_SETUP".equals(joinedDocument.getString("lifecycle", null)), "preparation did not advance");
        requireFrozen(joinedDocument, "home", id, nextVersion);
        requireFrozen(joinedDocument, "away", away.teamId, away.documentVersion);
        require(matches.version == 2 && matches.commits == 2 && matches.members.size() == 2
            && "ACCEPTED".equals(matches.inviteState), "incomplete preparation writes");
        prepared.remove("invitationCode");
        return new JsonObject().add("scenario", scenario).add("list", listed).add("load", loaded).add("edit", edited)
            .add("savedBytes", updated.json).add("validation", evaluated).add("catalog", projectedCatalog)
            .add("preparation", prepared).add("preparationBytes", privatePreparation).add("join", joined)
            .add("joinedBytes", matches.document);
    }

    private void requireFrozen(JsonObject document, String role, String team, int version) {
        JsonObject member = document.get(role).asObject();
        require(team.equals(member.getString("sourceTeamId", null))
            && version == member.getInt("sourceDocumentVersion", -1), "unexpected frozen " + role + " selection");
    }

    // Both service APIs sit behind the same browser contract. Separate clients keep
    // subscription pushes out of the measurement. Authenticate once before warmup.
    private final class PreparationClient implements BrowserConnection {
        private final BrowserV2Adapter adapter;
        private String reply;

        PreparationClient(String owner) {
            V2PrincipalDirectory directory = new V2PrincipalDirectory() {
                @Override public AuthenticatedPrincipal authenticate(VerifiedIdentity identity) {
                    throw new IllegalStateException("unexpected provider authentication");
                }
                @Override public AuthenticatedPrincipal reauthorize(AuthenticatedPrincipal principal) {
                    return principal;
                }
            };
            var access = new V2MatchAccess(null, directory, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
            adapter = new BrowserV2Adapter(bearer -> new AuthenticatedPrincipal(bearer, Set.of(ApplicationScope.PLAYER),
                Long.MAX_VALUE), access, null, null, preparation, saved);
            var auth = new JsonObject().add("version", 2).add("type", "authenticate").add("requestId", "auth")
                .add("purpose", "preparation").add("bearer", owner);
            requireCode(JsonObject.readFrom(exchange(auth.toString())), "ACCEPTED");
        }

        String exchange(String request) {
            reply = null;
            adapter.receive(this, request);
            require(reply != null, "missing preparation reply");
            return reply;
        }

        @Override public void send(String message) {
            require(reply == null, "unexpected extra preparation reply");
            reply = message;
        }
    }

    private <T> T time(Operation operation, boolean measured, Supplier<T> action) {
        long start = System.nanoTime();
        T result = action.get();
        if (measured && slowdown) {
            long delayStart = System.nanoTime();
            long delayNanos = delayStart - start;
            while (System.nanoTime() - delayStart < delayNanos) Thread.onSpinWait();
        }
        long elapsed = System.nanoTime() - start;
        if (measured) nanos.get(operation).add(elapsed);
        return result;
    }

    private JsonObject request(String type, String operation) {
        return new JsonObject().add("version", 1).add("type", type).add("operation", operation).add("requestId", operation);
    }

    private SavedTeamRepository.Record record(String text) {
        JsonObject doc = JsonObject.readFrom(text);
        return new SavedTeamRepository.Record(doc.get("teamId").asString(), doc.get("owner").asObject().get("subject").asString(),
            doc.get("documentVersion").asInt(), doc.get("catalogVersion").asString(), text);
    }

    private void requireCode(JsonObject reply, String expected) {
        require(expected.equals(reply.getString("code", null)), "expected " + expected + " from "
            + reply.getString("requestId", "") + ", got " + reply.getString("code", ""));
    }

    private void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class MemoryTeams implements SavedTeamRepository {
        private final Map<String, Record> teams = new LinkedHashMap<>();

        void reset(List<Record> fixtures, Record away) {
            teams.clear();
            fixtures.forEach(this::insert);
            insert(away);
        }

        @Override public Record find(String owner, String teamId) {
            Record record = teams.get(teamId);
            return record != null && owner.equals(record.owner) ? record : null;
        }

        @Override public List<Record> list(String owner) {
            return teams.values().stream().filter(row -> owner.equals(row.owner)).toList();
        }

        @Override public void insert(Record record) {
            if (teams.putIfAbsent(record.teamId, record) != null) throw new IllegalStateException("duplicate fixture team");
        }

        @Override public boolean replace(Record record, int expectedVersion) {
            Record before = find(record.owner, record.teamId);
            return before != null && before.documentVersion == expectedVersion && teams.replace(record.teamId, before, record);
        }
    }

    /** Models only the successful single-match SQL path. Unknown JDBC calls fail the probe. */
    private final class PreparationStore {
        private final Map<String, String> members = new LinkedHashMap<>();
        private String matchId, document, tokenHash, inviteState;
        private int version, commits;
        private long expiresAt;
        private final Map<List<Object>, Object> retries = new LinkedHashMap<>();

        void reset() {
            members.clear();
            retries.clear();
            matchId = document = tokenHash = inviteState = null;
            version = commits = 0;
        }

        Connection open() {
            return proxy(Connection.class, (ignored, method, args) -> switch (method.getName()) {
                case "prepareStatement" -> statement((String) args[0]);
                case "commit" -> { commits++; yield null; }
                case "setAutoCommit", "close", "rollback" -> null;
                default -> throw new IllegalStateException("unexpected Connection call " + method.getName());
            });
        }

        private PreparedStatement statement(String sql) {
            Object[] bindings = new Object[5];
            return proxy(PreparedStatement.class, (ignored, method, args) -> switch (method.getName()) {
                case "setString", "setInt", "setLong" -> { bindings[(int) args[0]] = args[1]; yield null; }
                case "executeQuery" -> result(query(sql, bindings));
                case "executeUpdate" -> update(sql, bindings);
                case "close" -> null;
                default -> throw new IllegalStateException("unexpected statement call " + method.getName());
            });
        }

        private Object[] query(String sql, Object[] values) {
            if (sql.startsWith("SELECT 1 FROM ffb_prepared_matches"))
                return values[1].equals(matchId) ? new Object[] {1} : null;
            if (sql.startsWith("SELECT document_version,document_json FROM ffb_prepared_matches"))
                return values[1].equals(matchId) ? new Object[] {version, document} : null;
            if (sql.startsWith("SELECT 1 FROM ffb_v2_match_members"))
                return values[1].equals(matchId) && members.containsKey(values[2])
                    && (values[3] == null || values[3].equals(members.get(values[2]))) ? new Object[] {1} : null;
            if (sql.startsWith("SELECT matchid,expires_at_epoch_ms,state,accepted_account_id FROM ffb_v2_preparation_invites"))
                return values[1].equals(tokenHash)
                    ? new Object[] {matchId, expiresAt, inviteState, "ACCEPTED".equals(inviteState) ? AWAY : null} : null;
            if (sql.startsWith("SELECT fingerprint FROM ffb_v2_preparation_requests")) {
                Object fingerprint = retries.get(List.of(values[1], values[2], values[3]));
                return fingerprint == null ? null : new Object[] {fingerprint};
            }
            throw new IllegalStateException("unexpected query " + sql);
        }

        private int update(String sql, Object[] values) {
            if (sql.startsWith("INSERT INTO ffb_prepared_matches")) {
                require(document == null, "duplicate preparation");
                matchId = (String) values[1];
                version = (int) values[2];
                document = (String) values[3];
            } else if (sql.startsWith("UPDATE ffb_prepared_matches")) {
                require(values[3].equals(matchId) && values[4].equals(version), "unmatched preparation update");
                version = (int) values[1];
                document = (String) values[2];
            } else if (sql.startsWith("INSERT INTO ffb_v2_match_members")) {
                require(values[1].equals(matchId) && members.putIfAbsent((String) values[2], (String) values[3]) == null,
                    "unmatched or duplicate match member");
            } else if (sql.startsWith("INSERT INTO ffb_v2_preparation_invites")) {
                require(values[1].equals(matchId) && inviteState == null, "unexpected invitation");
                tokenHash = (String) values[2];
                expiresAt = (long) values[4];
                inviteState = "ACTIVE";
            } else if (sql.startsWith("UPDATE ffb_v2_preparation_invites SET state='ACCEPTED'")) {
                require(AWAY.equals(values[1]) && values[2].equals(matchId) && "ACTIVE".equals(inviteState),
                    "unexpected invitation acceptance");
                inviteState = "ACCEPTED";
            } else if (sql.startsWith("INSERT INTO ffb_v2_preparation_requests")) {
                require(values[1].equals(matchId) && retries.putIfAbsent(List.of(values[1], values[2], values[3]), values[4]) == null,
                    "unexpected preparation request");
            } else {
                throw new IllegalStateException("unexpected update " + sql);
            }
            return 1;
        }

        private ResultSet result(Object[] row) {
            boolean[] visited = {false};
            return proxy(ResultSet.class, (ignored, method, args) -> switch (method.getName()) {
                case "next" -> {
                    boolean available = !visited[0] && row != null;
                    visited[0] = true;
                    yield available;
                }
                case "getString", "getInt", "getLong" -> row[(int) args[0] - 1];
                case "close" -> null;
                default -> throw new IllegalStateException("unexpected result set call " + method.getName());
            });
        }

        private <T> T proxy(Class<T> type, InvocationHandler handler) {
            return type.cast(Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {type}, handler));
        }
    }
}
