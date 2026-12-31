// Create a throwaway Maven reactor. A moved or ambiguous probe point must stop the build.
import { cpSync, mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { checkout } from './checkout.mjs';

const origin = checkout(process.argv[2]);
mkdirSync('.tools', { recursive: true });
const root = mkdtempSync('.tools/watch-');
for (const path of ['pom.xml', 'ffb-match-worker/pom.xml', 'ffb-match-worker/src',
  'ffb-teams/pom.xml', 'ffb-teams/src', 'ffb-teams-bb2025/pom.xml', 'ffb-teams-bb2025/src',
  'ffb-server/pom.xml', 'ffb-common/pom.xml', 'ffb-tools/pom.xml',
  'ffb-statetest/pom.xml', 'tools/validation/measurement-suites.txt', 'ffb-server/src', 'ffb-common/src']) {
  cpSync(path, join(root, path), { recursive: true });
}
const source = kind => join(root, 'ffb-server/src', kind, 'java/com/fumbbl/ffb/server');
cpSync(join(import.meta.dirname, 'StorageTrace.java'), join(source('main'), 'StorageTrace.java'));
cpSync(join(import.meta.dirname, 'StorageTraceTest.java'), join(source('test'), 'local/StorageTraceTest.java'));

function instrument(name, edits, kind = 'main') {
  const path = join(source(kind), name + '.java');
  let code = readFileSync(path, 'utf8').replaceAll('\r\n', '\n');
  function replace(anchor, replacement, count = 1) {
    if (code.split(anchor).length !== count + 1) throw Error(name + ' probe drift at ' + anchor);
    code = code.replaceAll(anchor, () => replacement);
  }
  function before(anchor, snippet, count) { replace(anchor, snippet + '\n' + anchor, count); }
  function after(anchor, snippet, count) { replace(anchor, anchor + '\n' + snippet, count); }
  after(code.split('\n')[0], '\nimport com.fumbbl.ffb.server.StorageTrace;');
  edits({ before, after, replace });
  writeFileSync(path, code);
}

instrument('local/BrowserV2Adapter', ({ before, after }) => {
  after('timing.selectRequest(request);', 'StorageTrace.begin(connection, requestId, type == BrowserV2RequestType.WATCH);');
  before('if (setupMatchId != null) new MatchPersistenceLog()', 'StorageTrace.failure("adapter-sql", unavailable);');
  after('catch (RuntimeException malformed) { fail(connection, requestId, "MALFORMED_MESSAGE"); }',
    'finally { StorageTrace.end(); }');
});

instrument('local/ActiveMatchPublisher', ({ before, after, replace }) => {
  before('try { access.spectatorTranscript(principal, matchId); }',
    'StorageTrace.revision(connection, requestId, previous.terminalRevision, "terminal-transcript");');
  before('JsonObject page = setup.authorizedTranscriptPage', 'StorageTrace.stage("terminal-page");');
  replace('() -> access.spectatorTranscript(principal, matchId)', '() -> {\n' +
    'StorageTrace.stage("page-reauthorize");\naccess.spectatorTranscript(principal, matchId);\nStorageTrace.stage("terminal-page");\n}');
  before('try { access.spectatorSnapshot', 'StorageTrace.stage("active-access");');
  before('JsonObject view = setup.spectatorView', 'StorageTrace.stage("active-view");');
  before('JsonObject response = state(requestId, view);', 'StorageTrace.stage("watch-watermark");');
  before('var grant = access.publication(matchId,', 'StorageTrace.stage(viewer.terminalRevision >= 0 ? "terminal-grant" : "active-grant");');
  before('boolean current = sendRepairOrState', 'StorageTrace.mark("grant-read");');
  before('if (current && viewer.terminalRevision', 'StorageTrace.mark("watch-enqueued");');
  before('var grant = access.publication(viewer.matchId,',
    'StorageTrace.revision(connection, response.getString("requestId", "-"), transcript.revision(), "commit-grant");');
  before('sendCoachChange(connection, response, transcript, admission);', 'StorageTrace.mark("granted");');
  after('catch (SQLException | V2MatchAccess.PublicationDeferred | MatchService.Failure unavailable) {',
    'StorageTrace.failure("commit-fallback", unavailable);');
  after('.add("code", "ACCEPTED"));', 'StorageTrace.mark("receipt-enqueued");');
  after('connection.sendWithOptionalPredecessor(record == null ? null : record.text(), mandatory);',
    'if (StorageTrace.current() != null) StorageTrace.current().forSlot(StorageTrace.slot(connection)).mark("offer-enqueued");');
  after('recipient.connection.send(change.text());', 'if (StorageTrace.current() != null) StorageTrace.current().forSlot(StorageTrace.slot(recipient.connection)).mark("change-enqueued");');
  after('DeliveryRecipient(Recipient recipient) { this.recipient = recipient; }',
    '@Override public String traceSlot() { return StorageTrace.slot(recipient.connection); }');
  after('String role = access.publicationRole(authorization, target(), slot);',
    'if (StorageTrace.current() != null) StorageTrace.current().forSlot(traceSlot()).mark("granted");\nStorageTrace.payloadControl(traceSlot());');
  after('() -> access.publicationRole(grant, recipient.target, slot));',
    'if (StorageTrace.current() != null) StorageTrace.current().forSlot(StorageTrace.slot(recipient.connection)).mark("notice-enqueued");');
  // A discarded payload can schedule an independent, freshly authorized notice on a later tick.
  before('repairs.schedule(new MatchRepairNotices.Notice', [
    'var origin = StorageTrace.current();',
    'var repair = origin == null ? null : origin.forSlot(StorageTrace.slot(recipient.connection)).at("repair-notice");',
    'if (repair != null) repair.mark("scheduled");'
  ].join('\n'));
  replace('(grant, slot) -> sendDelayed(recipient, grant, slot, family)', [
    '(grant, slot) -> {',
    '  try (var scope = StorageTrace.enter(repair)) {',
    '    StorageTrace.mark("notice-grant-read");',
    '    sendDelayed(recipient, grant, slot, family);',
    '  }',
    '}'
  ].join('\n'));
});

instrument('match/V2MatchAccess', ({ before }) => {
  before('if (snapshot == null) throw new SQLException', 'if (snapshot == null) StorageTrace.mark("missing-snapshot");');
});

instrument('local/PublicationDelivery', ({ before, after, replace }) => {
  after('interface Recipient {', 'default String traceSlot() { return "-"; }');
  after('private static final class Pending {', [
    'final StorageTrace.Point origin = StorageTrace.current();',
    'void trace(String event) {',
    '  if (origin != null) for (Recipient recipient : recipients)',
    '    origin.forSlot(recipient.traceSlot()).at(notifyDue ? "notice" : "payload").mark(event + " deferrals=" + deferrals);',
    '}'
  ].join('\n'));
  before('enqueue(publication);', 'publication.trace("queued");');
  after('private boolean attempt(Pending publication, boolean allowNotices) {',
    'try (var scope = StorageTrace.enter(publication.origin == null ? null : publication.origin.forSlot("batch").at(publication.notifyDue ? "notice" : "payload"))) {');
  replace('if (!hasBudget()) return false;', 'if (!hasBudget()) { publication.trace("no-budget"); return false; }');
  before('if (deliver(publication)) return true;', 'publication.trace(counted ? "eligible" : "short");');
  before('if (counted && ++publication.deferrals', 'publication.trace(counted ? "counted-failure" : "uncounted-failure");');
  after('return false; // Notice authorization belongs to a later control task, never this failed payload task.', '}');
  before('// Invalidation reveals match activity', 'publication.trace("attempt");');
  before('return handleAuthorizationFailure(publication, failure);', 'StorageTrace.failure("batch-grant", failure);', 2);
  after('try { recipient.send(authorization, slot); }\n\t\t\tcatch (SQLException | RuntimeException failure) {',
    'if (StorageTrace.current() != null) StorageTrace.current().forSlot(recipient.traceSlot()).mark("payload-send " + StorageTrace.describe(failure));');
  before('try { if (recipient.enrolled()) recipient.delayed(authorization, slot, publication.family); }',
    'if (StorageTrace.current() != null) StorageTrace.current().forSlot(recipient.traceSlot()).mark("notice-grant-read");');
});

instrument('db/JdbcAvailabilityBreaker', ({ before }) => {
  before('private static final int FAILURE_THRESHOLD', 'synchronized String status() { return (probe != null ? "probe" : open ? "open" : "closed") + "/" + failures; }');
});
instrument('db/JdbcRequestConnections', ({ before, after, replace }) => {
  after('@Override public Connection open() throws SQLException {',
    'if (StorageTrace.current() != null) StorageTrace.mark("checkout " + breaker.status());\ntry { return checkout(); } finally {\n' +
    'if (StorageTrace.current() != null) StorageTrace.mark("checkout-end " + breaker.status());\n}\n}\nprivate Connection checkout() throws SQLException {');
  before('if (raw.isClosed() || borrowed.socket()', 'StorageTrace.mark("validate");');
  before('try (Statement query = connection.proxy.createStatement()', 'StorageTrace.mark("validate-idle");');
  before('connection.validation = null;', 'StorageTrace.mark("validated");');
  after('catch (SQLException stale) {', 'StorageTrace.failure("stale", stale);');
  after('private Object call(Object self, Object target, Method method, Object[] arguments, Object statement) throws Throwable {',
    'if (StorageTrace.current() == null) return boundedCall(self, target, method, arguments, statement);\n' +
    'String label = (target instanceof ResultSet ? "row." : "jdbc.") + method.getName();\n' +
    'StorageTrace.mark(label);\ntry { return boundedCall(self, target, method, arguments, statement); }\n' +
    'catch (SQLException failure) { StorageTrace.failure(label, failure); throw failure; }\n' +
    'finally { StorageTrace.mark("end." + label); }\n}\n' +
    'private Object boundedCall(Object self, Object target, Method method, Object[] arguments, Object statement) throws Throwable {');
  after('private synchronized void close() throws SQLException {',
    'if (StorageTrace.current() != null) StorageTrace.mark("cleanup " + breaker.status());\n' +
    'try { cleanup(); } finally { if (StorageTrace.current() != null) StorageTrace.mark("cleanup-end " + breaker.status()); }\n}\n' +
    'private void cleanup() throws SQLException {');
  before('for (Statement statement : statements) statement.close();', 'StorageTrace.cleanupControl();');
});

instrument('db/JdbcDeadlineSocketFactory', ({ before, after, replace }) => {
  after('private long generation;', 'private StorageTrace.Arm trace;');
  replace('timeout = timer.schedule(() -> expire(expected), millis, TimeUnit.MILLISECONDS);',
    'var armed = trace = StorageTrace.arm(millis);\ntimeout = timer.schedule(() -> expire(expected, armed), millis, TimeUnit.MILLISECONDS);');
  replace('void expire(long expected)', 'void expire(long expected, StorageTrace.Arm armed)');
  before('if (generation != expected) return;', 'armed.mark(generation == expected ? "expiry" : "stale-expiry");');
  before('return expired;', 'if (trace != null) { trace.mark(expired ? "disarm-expired" : "disarm"); trace = null; }');
});

instrument('match/OperatingEnvelopeTest', ({ before, replace }) => {
  replace('capture(Workload.STORAGE);',
    'try (var trace = StorageTrace.record(Path.of(System.getenv("STORAGE_GATE_OUTPUT")))) { capture(Workload.STORAGE); }');
  before('client.authentication = accepted(client, auth);', 'StorageTrace.bind(client, auth.getString("requestId", ""), role);');
  before('return response; }\n\tprivate JsonObject call(Client client, JsonObject request)',
    'if (request.getString("requestId", "").contains("-delivery-repair-")) StorageTrace.observed(client, request.getString("requestId", ""), response.get("state").asObject().getInt("revision", -1), "reloaded");');
}, 'test');

instrument('match/StorageAcceptanceWorkload', ({ before, after }) => {
  after('if ("coachReceipt".equals(reply.getString("type", ""))) {', 'StorageTrace.observed(actor, moveId, revision, "receipt");');
  after('verifyCoachRecord(actor, id, revision);', 'StorageTrace.observed(actor, moveId, revision, "offer");');
  after('if (!spectator) verifyCoachRecord(client, id, revision);',
    'StorageTrace.observed(client, requestId, revision, spectator ? "change" : "offer");');
  before('var load = spectator ?', 'StorageTrace.observed(client, requestId, revision, "notice");');
  before('captureRepair(peer, id, revision,', 'StorageTrace.observed(peer, moveId, revision, "outside-tail");');
  after('assertEquals(prior + 1, state.getInt("revision", -1));',
    'StorageTrace.observed(spectator, terminal.getString("requestId", ""), prior + 1, "full-time");');
}, 'test');

writeFileSync(join(root, 'source.json'), JSON.stringify(origin) + '\n');
console.log(root);
