package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.db.JdbcConnections;
import com.fumbbl.ffb.server.engine.MovementWaypoint;
import com.fumbbl.ffb.server.match.command.PreparationCommand;
import com.fumbbl.ffb.server.match.worker.WorkerTask;
import com.fumbbl.ffb.server.match.worker.WorkerTiming;
import com.fumbbl.ffb.server.skilluse.SkillUsePreferenceService;
import com.fumbbl.ffb.server.skilluse.SkillUsePreferences;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** Invoked on the existing communication worker; optional private checkpoints preserve activated engines. */
public final class SetupApplication {
	private final MatchPersistenceLog persistenceLog = new MatchPersistenceLog();
	private final ComputerOpponentService computerOpponents = new ComputerOpponentService(null);
	private final SetupStateReply setupReplies = new SetupStateReply();
	private final PublicMatchView publicView = new PublicMatchView();
	private final MatchMemoryBudget memoryBudget;
	private final MatchSafetyJournal safety;
	private final Map<String, MatchMemoryBudget.ResidentSize> residentSizes = new LinkedHashMap<>();
	private long memoryEvictions;
	private final FantasyFootballServer server;
	private final MatchService matches;
	private final MatchClock clock;
	private SkillUsePreferenceService skillUsePreferences;
	public interface StorageAdmission { void requireAvailable() throws SQLException; }
	private StorageAdmission storageAdmission = () -> { };
	public void configureStorageAdmission(StorageAdmission admission) { storageAdmission = Objects.requireNonNull(admission); }

	public void configureSkillUsePreferences(SkillUsePreferenceService service) {
		this.skillUsePreferences = Objects.requireNonNull(service);
	}

	private void refreshSkillUsePreferences(String id, SetupSession session) throws SQLException {
		applySkillUsePreferences(session, readSkillUsePreferences(id));
	}

	private record MatchPreferences(SkillUsePreferences home, SkillUsePreferences away) { }

	private MatchPreferences readSkillUsePreferences(String id) throws SQLException {
		storageAdmission.requireAvailable();
		return skillUsePreferences == null ? null : new MatchPreferences(
			skillUsePreferences.loadForMatch(id, "home"), skillUsePreferences.loadForMatch(id, "away"));
	}

	private void applySkillUsePreferences(SetupSession session, MatchPreferences preferences) {
		if (preferences != null) session.configureSkillUsePreferences(preferences.home(), preferences.away());
	}
	private static final long IDLE_MILLIS = 30 * 60 * 1000L;
	private final Map<String, Long> lastAccess = new LinkedHashMap<>();
	private final Map<String, Long> generations = new LinkedHashMap<>();
	private final Map<String, SetupSession> sessions = new LinkedHashMap<>();
	private long engineId = -2;
	private long idleReleases;
	private long capacityRejections;
	private long restoredSessions;
	/** The request reply and its publication decision are produced by one match-handling call. */
	public static final class HandleOutcome {
		private final JsonObject response;
		private final boolean publish;
		private final boolean staged;
		private final JsonObject placement;
		private HandleOutcome(JsonObject response, boolean publish, boolean staged, JsonObject placement) {
			this.response = response;
			this.publish = publish;
			this.staged = staged;
			this.placement = placement;
		}
		public JsonObject response() { return response; }
		public boolean publish() { return publish; }
		public boolean staged() { return staged; }
		public JsonObject placement() { return placement; }
	}

	private HandleOutcome outcome(JsonObject response, boolean publish) { return new HandleOutcome(response, publish, false, null); }

	private JsonObject publishedState(SetupSession session, String requestId) {
		return publishedState(session, requestId, "home");
	}

	private JsonObject publishedState(SetupSession session, String requestId, String role) {
		return publishedState(session, requestId, role, session.compactHistory().chatCount());
	}

	private JsonObject publishedState(SetupSession session, String requestId, String role, int chatWatermark) {
		JsonObject state = session.decorateSaveResume(session.reply(requestId, "ACCEPTED", false, role)).get("state").asObject();
		return publicView.withChatWatermark(state, chatWatermark);
	}

	/** Worker-thread operational counters; contains no match IDs or private state. */
	public JsonObject lifecycleMetrics() {
		return new JsonObject().add("residentSessions", sessions.size()).add("residentLimit", memoryBudget.residentLimit())
			.add("snapshotLimitBytes", CompactMatchWrite.SNAPSHOT_LIMIT).add("tailLimitBytes", MatchCatchupTail.MAX_BYTES)
			.add("retainedBudgetBytes", memoryBudget.retainedBytes(residentSizes.values(), detachedSlots(null)))
			.add("workingReserveBytes", memoryBudget.sharedWorkingBytes(residentSizes.values()))
			.add("memoryEvictions", memoryEvictions)
			.add("idleReleases", idleReleases).add("idleMillis", IDLE_MILLIS)
			.add("capacityRejections", capacityRejections).add("restoredSessions", restoredSessions);
	}

	void release(String id) {
		sessions.remove(id);
		compactClockChecks.remove(id);
		residentSizes.remove(id);
		generations.remove(id);
		lastAccess.remove(id);
	}

	/** Called only on the communication worker after authorization. Durable checkpoints are never deleted. */
	private void releaseIdle() {
		long now = clock.millis();
		for (String id : new ArrayList<>(lastAccess.keySet())) {
			if (compactClockChecks.contains(id)) continue;
			SetupSession session = sessions.get(id);
			if (now - lastAccess.get(id) >= IDLE_MILLIS && !session.hasPendingReactiveDecision()) { release(id); idleReleases++; }
		}
	}

	SetupApplication(FantasyFootballServer server, MatchService matches, Clock clock,
		MatchMemoryBudget memoryBudget, MatchSafetyJournal safety, CompactMatchStore store) {
		this.server = server;
		this.matches = matches;
		this.clock = new MatchClock(clock);
		this.memoryBudget = memoryBudget;
		this.safety = safety;
		this.compactStore = Objects.requireNonNull(store);
		this.recovery = store;
		safety.configureResidentMatches(this::retainedIds);
	}

	/** Wire the single format-4 writer, its bounded in-flight reservation and runtime admission. */
	public static SetupApplication forLiveMatches(FantasyFootballServer server, MatchService matches, JdbcConnections connections,
		Clock clock, MatchMemoryBudget memoryBudget, MatchSafetyJournal safety) {
		var store = new CompactMatchStore(connections::open, () -> CompactMatchStore.RESERVATION_BYTES);
		var application = new SetupApplication(server, matches, clock, memoryBudget, safety, store);
		application.configureStorageAdmission(connections::requireAvailable);
		return application;
	}

	/** Package-only activation for the format-4 integration harness. */
	static SetupApplication compactForTests(FantasyFootballServer server, MatchService matches, Clock clock,
		CompactMatchStore store) {
		return compactForTests(server, matches, clock, store, new MatchMemoryBudget());
	}

	static SetupApplication compactForTests(FantasyFootballServer server, MatchService matches, Clock clock,
		CompactMatchStore store, MatchMemoryBudget budget) {
		return new SetupApplication(server, matches, clock, budget,
			new MatchSafetyJournal(MatchSafetyJournal.Tracking.DISABLED), store);
	}

	private final CompactMatchStore compactStore;
	private final MatchRecovery recovery;

	/** Rejects a published match whose format-4 state is missing. */
	private void requireStoredMatch(String id) throws SQLException {
		if (sessions.containsKey(id) || compactStore.contains(id)) return;
		matches.requirePublishedMatch(id);
		throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
	}

	private record Probe(long due, long delay) { }
	private final LinkedHashMap<String, Probe> compactProbes = new LinkedHashMap<>();
	private final Set<String> compactClockChecks = new HashSet<>();

	public PreparationResult activate(String owner, PreparationCommand.Activate command) {
		String id = command.matchId(), key = command.requestId();
		boolean activating = false;
		try {
			MatchDocument document = matches.load(owner, id).document;
			if (document.documentVersion >= 3 && !compactStore.contains(id))
				throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
			if (document.lifecycle == MatchDocument.Lifecycle.AWAITING_SETUP
				&& document.documentVersion == command.expectedRevision()
				&& key.matches("[A-Za-z0-9_-]{1,100}")
				&& document.request(owner, key) == null) {
				storageAdmission.requireAvailable();
				releaseIdle();
				var staged = loadCompact(id, null, null);
				if (staged != null) {
					var restored = installCompact(document, staged);
					try {
						restored.provenance().requireBinding(rulesResolver().resolve(document), document);
					} finally {
						release(id);
					}
				} else try (var reserved = compactStore.reserve()) {
					requireWorkerTime(true);
					SetupSession seed = new SetupSession(server, document, engineId--, true, true);
					seed.startSaveResumeRetention(clock.millis());
					commitCompact(id, seed, null);
					release(id);
				}
			}
			activating = true;
			return PreparationResult.accepted(key, owner, matches.activate(owner, key, id, command.expectedRevision()));
		} catch (MatchService.OutcomeUnknown failure) {
			return new PreparationResult(key, "MATCH_OUTCOME_UNKNOWN", false, null, null, null, failure.matchId);
		} catch (SQLException failure) {
			if (activating) logFailure("activate-match", id, key, failure);
			return PreparationResult.rejected(key, "PERSISTENCE_FAILED");
		} catch (MatchService.Failure failure) {
			return PreparationResult.rejected(key, failure.code);
		} catch (RuntimeException failure) {
			if (!activating) throw failure;
			return PreparationResult.rejected(key, "INVALID_REQUEST");
		}
	}

	private void requireWorkerTime(boolean needsWrite) throws SQLException {
		if (WorkerTask.expired()) throw new MatchService.Failure("PERSISTENCE_FAILED");
		// Earlier reads may have consumed the allowance for opening a write transaction.
		if (needsWrite) storageAdmission.requireAvailable();
	}

	private void admitDecisionWrite(String matchId, String requestId) {
		try {
			requireWorkerTime(true);
		} catch (SQLException failure) {
			logFailure("match-load", matchId, requestId, failure);
			throw new MatchService.Failure("PERSISTENCE_FAILED");
		}
	}

	private void commitCompact(String id, SetupSession session, CompactMatchStore.Receipt receipt) throws SQLException {
		// Native execution cannot be interrupted. Discard an uncommitted candidate on expiry.
		if (WorkerTask.expired()) {
			session.discardCompact(() -> release(id));
			throw new MatchService.Failure("PERSISTENCE_FAILED");
		}
		long expected = generations.getOrDefault(id, 0L);
		var result = compactStore.commit(id, expected, session, receipt, bytes -> {
			WorkerTask.timing().value(WorkerTiming.Value.SNAPSHOT_BYTES, bytes);
			WorkerTask.timing().soakSnapshot(bytes);
			var size = memoryBudget.snapshotResident(bytes);
			admitResident(id, size);
			residentSizes.put(id, size);
		}, () -> release(id), new CompactMatchAdmission(clock.millis(), compactProbes.keySet()));
		if (result == CompactMatchWrite.Result.DURABLE) {
			if (WorkerTask.timing().measuringSoak()) WorkerTask.timing().soakTail(session.catchupTail.retainedRecords(), session.catchupTail.retainedBytes());
			sessions.put(id, session);
			generations.put(id, expected + 1);
			lastAccess.put(id, clock.millis());
			return;
		}
		compactWriteFailure(id, result);
	}

	private void compactWriteFailure(String id, CompactMatchWrite.Result result) {
		if (result == CompactMatchWrite.Result.FAILED) throw new MatchService.Failure("PERSISTENCE_FAILED");
		compactProbes.put(id, new Probe(clock.millis(), 100));
		if (result == CompactMatchWrite.Result.CONFLICT) throw new MatchService.Failure("RECOVERY_CONFLICT");
		throw new MatchService.Failure("MATCH_OUTCOME_UNKNOWN");
	}

	private CompactMatchStore.State loadCompact(String id, String actor, String key) throws SQLException {
		safety.requireAutomaticAvailable(id);
		if (!sessions.containsKey(id)) requireResidentSlot(id);
		try {
			return compactStore.load(id, actor, key, bytes -> admitResident(id, memoryBudget.snapshotResident(bytes)));
		} catch (MatchService.Failure failure) {
			throw MatchRecovery.Contract.CHECKPOINT.rejected(failure);
		}
	}

	private SetupSession installCompact(MatchDocument document, MatchRecovery.Checkpoint state) {
		String id = document.matchId;
		if (state == null) throw new MatchService.Failure("SESSION_UNAVAILABLE");
		var size = memoryBudget.snapshotResident(state.snapshotBytes());
		SetupSession session;
		try {
			if (state.incompatible()) throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
			// The authorized preparation is authoritative for both membership and frozen inputs.
			session = new SetupSession(server, document, state.payload());
			if (session.isComplete() != state.terminal()) throw new MatchService.Failure("RECOVERY_CORRUPT");
			session.restoreCompactTurns(state.turns());
		} catch (MatchService.Failure failure) {
			throw MatchRecovery.Contract.CHECKPOINT.rejected(failure);
		} catch (RuntimeException invalid) {
			throw MatchRecovery.Contract.CHECKPOINT.rejected(new MatchService.Failure("RECOVERY_CORRUPT"));
		}
		sessions.put(id, session);
		generations.put(id, state.generation());
		lastAccess.put(id, clock.millis());
		residentSizes.put(id, size);
		restoredSessions++;
		// A preview can repopulate an evicted match before the explicit soak load.
		WorkerTask.timing().soakRestored(id);
		if (session.needsHumanDecisionClockUpdate()) compactClockChecks.add(id);
		return session;
	}

	private SetupSession compactSession(MatchDocument document) throws SQLException {
		String id = document.matchId;
		SetupSession resident = sessions.get(id);
		if (resident != null) return resident;
		return installCompact(document, loadCompactRequest(id, null, null));
	}

	private CompactMatchStore.State loadCompactRequest(String id, String actor, String key) throws SQLException {
		try {
			if (WorkerTask.expired()) throw new SQLTimeoutException("Worker deadline expired before recovery");
			return loadCompact(id, actor, key);
		} catch (SQLException unavailable) {
			if (compactProbes.containsKey(id)) throw new MatchService.Failure("MATCH_OUTCOME_UNKNOWN");
			throw unavailable;
		}
	}

	private HandleOutcome compactRequest(MatchDocument document, String role, String actor, JsonObject request) throws SQLException {
		String id = document.matchId, operation = request.getString("operation", null), key = request.getString("requestId", null);
		if (document.lifecycle != MatchDocument.Lifecycle.ACTIVATED && document.lifecycle != MatchDocument.Lifecycle.COMPLETED)
			throw new MatchService.Failure("NOT_ACTIVATED");
		boolean read = "load".equals(operation) || "concessionStatus".equals(operation);
		long now = clock.millis();
		releaseIdle();
		if (sessions.containsKey(id)) lastAccess.put(id, now);
		String fingerprint = read ? null : fingerprint(request);
		boolean concede = "concede".equals(operation);
		MatchRecovery.Receipt previous = read ? null : recovery.receipt(id, actor, key);
		if (previous != null) return compactRetry(document, role, request, fingerprint, previous);
		if (document.lifecycle == MatchDocument.Lifecycle.COMPLETED && !read)
			throw new MatchService.Failure("MATCH_COMPLETED");
		if (concede && sessions.containsKey(id)) {
			try {
				recovery.verifyResident(document, rulesResolver(), generations.get(id), request.get("expectedRevision").asInt(), now);
			} catch (MatchService.Failure failure) {
				if (!"RECOVERY_CONFLICT".equals(failure.code)) throw failure;
				release(id);
				throw new MatchService.Failure("STALE_REVISION");
			}
		} else if (!sessions.containsKey(id)) {
			try (var ignored = WorkerTask.timing().span(WorkerTiming.Phase.RECOVERY_RESTORE)) {
				var state = loadCompactRequest(id, read ? null : actor, key);
				if (state == null) throw new MatchService.Failure("SESSION_UNAVAILABLE");
				MatchRecovery.Checkpoint checkpoint = state;
				// A writer may have committed between the indexed lookup and acquiring the row lock.
				if (checkpoint.receipt() != null)
					return compactRetry(document, role, request, fingerprint, checkpoint.receipt());
				if (concede) {
					checkpoint.requireOpen(request.get("expectedRevision").asInt(), now);
					recovery.verifyBaseline(id, checkpoint);
				}
				try {
					installCompact(document, checkpoint);
				} catch (MatchService.Failure failure) {
					if (!failure.recoveryFailure() || !(concede || "concessionStatus".equals(operation)
						|| checkpoint.terminal() && read)) throw failure;
					return compactRetainedRequest(document, state, role, actor, request, fingerprint, now);
				}
			}
		}
		if (read) {
			SetupSession session = compactSession(document);
			boolean changed = false;
			if (session.computerMemberIs(role) && compactMaintenanceDue(id, session, now)) {
				try (var reserved = compactStore.reserve()) {
					changed = maintainCompact(id, session, now, false).changed();
				}
			}
			if (session.isAbandoned() || session.expired(now)) return outcome(failure(key, "MATCH_ABANDONED"), false);
			JsonObject reply = session.reply(key, "ACCEPTED", false, role);
			return outcome(compactReply(id, session, reply, now, true), changed);
		}
		var reservation = compactStore.reserve();
		try (reservation) {
			SetupSession session = compactSession(document);
			if (concede && session.expired(now)) throw new MatchService.Failure("MATCH_ABANDONED");
			var maintenance = maintainCompact(id, session, now, true);
			if (session.isAbandoned()) return outcome(failure(key, "MATCH_ABANDONED"), false);
			if (maintenance.reaction())
				return outcome(compactReply(id, session, session.reply(key, "STALE_REVISION", false, role), now, false), true);
			boolean save = isSaveResumeOperation(operation);
			if (request.get("computerDecision") != null) session.validateComputerDecision(request);
			JsonObject reply;
			try (var ignored = WorkerTask.timing().span(WorkerTiming.Phase.SESSION_APPLY)) {
				requireWorkerTime(save);
				if (save) reply = session.saveResume(role, request, now);
				else {
					var applied = session.apply(role, request, now, () -> admitDecisionWrite(id, key));
					reply = applied.reply();
					if (applied.staged()) return stagedOutcome(session, reply);
				}
			}
			String code = reply.getString("code", null);
			if (reply.getBoolean("duplicate", false) || "ILLEGAL_SETUP".equals(code) && session.usesStagedPlacements())
				return outcome(session.decorateSaveResume(reply), false);
			recordAcceptedDecision(session, role, request, reply, now);
			JsonValue errors = reply.get("setupErrors");
			var receipt = new CompactMatchStore.Receipt(actor, key, fingerprint, session.revision(), code,
				errors == null ? null : errors.toString());
			try (var ignored = WorkerTask.timing().span(WorkerTiming.Phase.CHECKPOINT)) {
				commitCompact(id, session, receipt);
			}
			reply.add("acceptedRevision", session.revision());
			return outcome(compactReply(id, session, reply, now, false), "ACCEPTED".equals(code));
		} catch (MatchService.Failure refused) {
			SetupSession resident = sessions.get(id);
			if (resident != null && (resident.isFailed() || resident.compactCapture() != null)) release(id);
			if ("RECOVERY_CONFLICT".equals(refused.code) || "MATCH_COMPLETED".equals(refused.code)
				|| "STALE_REVISION".equals(refused.code)) {
				var winner = recovery.receipt(id, actor, key);
				if (winner != null) return compactRetry(document, role, request, fingerprint, winner);
				if ("RECOVERY_CONFLICT".equals(refused.code)) throw new MatchService.Failure("STALE_REVISION");
			}
			throw refused;
		} catch (RuntimeException error) {
			release(id);
			throw error;
		}
	}

	private HandleOutcome compactRetainedRequest(MatchDocument document, CompactMatchStore.State state, String role,
		String actor, JsonObject request, String fingerprint, long now) throws SQLException {
		String id = document.matchId, key = request.getString("requestId", null), operation = request.getString("operation", null);
		CompactRetainedConcession retained;
		try {
			retained = new CompactRetainedConcession(state, document, rulesResolver());
			if (!state.terminal()) retained.requireUnexpired(now);
		} catch (MatchService.Failure failure) { throw failure; }
		catch (RuntimeException damaged) { throw new MatchService.Failure("RECOVERY_CORRUPT"); }
		int watermark = compactStore.chat().watermark(id);
		if ("concessionStatus".equals(operation) || state.terminal() && "load".equals(operation)) {
			recovery.verifyBaseline(id, state);
			return outcome(setupReplies.create(key, "ACCEPTED", false, retained.view(role, watermark)), false);
		}
		if (!"concede".equals(operation)) throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
		try (var reservation = compactStore.reserve()) {
			requireWorkerTime(true);
			var capture = retained.close(role, request, now);
			var receipt = new CompactMatchStore.Receipt(actor, key, fingerprint, capture.revision(), "ACCEPTED", null);
			try (var ignored = WorkerTask.timing().span(WorkerTiming.Phase.CHECKPOINT)) {
				requireWorkerTime(true);
				var result = compactStore.concedeRetained(id, state, retained, capture, receipt, watermark, bytes -> {
					WorkerTask.timing().soakSnapshot(bytes);
					admitResident(id, memoryBudget.snapshotResident(bytes));
				});
				if (result != CompactMatchWrite.Result.DURABLE) compactWriteFailure(id, result);
				WorkerTask.timing().soakCommitted(capture.revision(), capture.keyframe() != null);
			}
			return outcome(setupReplies.create(key, "ACCEPTED", false, retained.view(role, watermark))
				.add("acceptedRevision", capture.revision()), true);
		}
	}

	private HandleOutcome stagedOutcome(SetupSession session, JsonObject reply) {
		boolean accepted = "ACCEPTED".equals(reply.getString("code", null)) && !reply.getBoolean("duplicate", false);
		return new HandleOutcome(session.decorateSaveResume(reply), false, true, accepted ? session.stagedPlacement() : null);
	}

	private void recordAcceptedDecision(SetupSession session, String role, JsonObject request, JsonObject reply, long now) {
		if (!"ACCEPTED".equals(reply.getString("code", null)) || reply.getBoolean("duplicate", false)) return;
		if (request.get("computerDecision") != null) session.acceptComputerDecision(request);
		String operation = request.getString("operation", null);
		if (!"load".equals(operation) && !"concessionStatus".equals(operation) && !isSaveResumeOperation(operation))
			session.recordPlayerActivity(role, now);
	}

	private String fingerprint(JsonObject request) {
		return new JsonDigest().sha256(new CanonicalJson().encode(request, 1024 * 1024));
	}

	private HandleOutcome receiptOnly(MatchRecovery.Receipt receipt, String key) {
		return outcome(receipt.decorate(failure(key, receipt.code()).set("duplicate", true)), false);
	}

	private HandleOutcome compactRetry(MatchDocument document, String role, JsonObject request, String fingerprint,
		MatchRecovery.Receipt receipt) throws SQLException {
		receipt.check(request, fingerprint);
		String id = document.matchId, key = request.get("requestId").asString();
		try {
			MatchRecovery.Checkpoint state = loadCompactRequest(id, null, null);
			if (state == null) throw new MatchService.Failure("SESSION_UNAVAILABLE");
			SetupSession current = Objects.equals(generations.get(id), state.generation()) && !state.incompatible()
				? sessions.get(id) : installCompact(document, state);
			var reply = receipt.decorate(current.reply(key, receipt.code(), true, role));
			return outcome(compactReply(id, current, reply, clock.millis(), true), false);
		} catch (MatchService.Failure failure) {
			if (!failure.recoveryFailure() && !"ACTIVATION_LIMIT".equals(failure.code)
				&& !"MATCH_QUARANTINED".equals(failure.code)) throw failure;
			return receiptOnly(receipt, key);
		}
	}

	private JsonObject compactReply(String id, SetupSession session, JsonObject reply, long now, boolean currentChat) throws SQLException {
		try (var ignored = WorkerTask.timing().span(WorkerTiming.Phase.PUBLICATION); var measurement = WorkerTask.timing().soakProjection()) {
			reply.add("status", JsonObject.readFrom(session.format4Status(generations.get(id), now)));
			if (reply.get("state") instanceof JsonObject state)
				publicView.withChatWatermark(state, currentChat ? compactStore.chat().watermark(id) : session.compactHistory().chatCount());
			return session.decorateSaveResume(reply);
		}
	}

	private record CompactMaintenance(boolean changed, boolean saveResumeChanged, boolean reaction) { }

	private boolean compactMaintenanceDue(String id, SetupSession session, long now) {
		return !session.isComplete() && !session.isAbandoned() && (compactClockChecks.contains(id)
			|| session.reactiveDecisionDue(now) || session.saveResumeProposalDue(now) || session.abandonmentDue(now));
	}

	private CompactMaintenance maintainCompact(String id, SetupSession session, long now, boolean playerCommand) throws SQLException {
		if (playerCommand || session.reactiveDecisionDue(now)) refreshSkillUsePreferences(id, session);
		requireWorkerTime(compactMaintenanceDue(id, session, now));
		boolean proposal = session.expireSaveResumeProposal(now);
		boolean abandoned = session.abandonIfInactive(now);
		boolean reaction = !abandoned && session.reactiveDecisionDue(now) && session.expireReactiveDecision(now);
		if (reaction) abandoned = session.abandonIfInactive(now);
		boolean clockChanged = compactClockChecks.remove(id) && !abandoned && session.initializeHumanDecisionClock(now);
		boolean changed = proposal || abandoned || reaction || clockChanged;
		if (changed) commitCompact(id, session, null);
		return new CompactMaintenance(changed, proposal || abandoned, reaction);
	}

	private Map<String, DeadlinePublication> compactDeadlines() {
		Map<String, DeadlinePublication> changed = new LinkedHashMap<>();
		long now = clock.millis();
		for (var entry : new ArrayList<>(compactProbes.entrySet())) {
			if (WorkerTask.expired()) break;
			String id = entry.getKey();
			Probe probe = entry.getValue();
			if (probe.due() > now) continue;
			try {
				var state = loadCompact(id, null, null);
				MatchDocument document = state == null ? null : matches.load("home", id).document;
				if (document != null && document.documentVersion >= 3) {
					int chatWatermark = compactStore.chat().watermark(id);
					MatchRecovery.Checkpoint checkpoint = state;
					if (checkpoint.incompatible()) recovery.verifyBaseline(id, checkpoint);
					JsonObject view = state.incompatible() ? new CompactRetainedConcession(state, document, rulesResolver()).view("home", chatWatermark)
						: publishedState(installCompact(document, state), "repair", "home", chatWatermark);
					changed.put(id, new DeadlinePublication(view, true, Optional.empty()));
				}
				compactProbes.remove(id);
			} catch (SQLException unavailable) {
				deferCompactProbe(id, probe, now);
				break;
			} catch (MatchService.Failure failure) {
				if ("MATCH_QUARANTINED".equals(failure.code) || "ACTIVATION_LIMIT".equals(failure.code)
					|| "STORAGE_UNAVAILABLE".equals(failure.code) || "PERSISTENCE_FAILED".equals(failure.code)) {
					deferCompactProbe(id, probe, now);
					continue;
				}
				release(id);
				compactProbes.remove(id);
			} catch (RuntimeException invalid) {
				release(id);
				compactProbes.remove(id);
			}
		}
		for (var entry : new ArrayList<>(sessions.entrySet())) {
			if (WorkerTask.expired()) break;
			String id = entry.getKey();
			SetupSession session = entry.getValue();
			if (changed.containsKey(id) || compactProbes.containsKey(id)) continue;
			try {
				if (!compactMaintenanceDue(id, session, now)) continue;
				try (var reserved = compactStore.reserve()) {
					var maintenance = maintainCompact(id, session, now, false);
					if (maintenance.changed())
						changed.put(id, new DeadlinePublication(publishedState(session, "deadline"), maintenance.saveResumeChanged(),
							session.isAbandoned() ? Optional.of(publishedState(session, "deadline", "away")) : Optional.empty()));
				}
			} catch (SQLException | RuntimeException failed) {
				release(id);
				compactProbes.putIfAbsent(id, new Probe(now + 100, 100));
			}
		}
		return changed;
	}

	private void deferCompactProbe(String id, Probe probe, long now) {
		long delay = Math.min(5000, probe.delay() * 2);
		compactProbes.putLast(id, new Probe(now + delay, delay));
	}

	private void admitResident(String id, MatchMemoryBudget.ResidentSize size) {
		if (fitsResidentBudget(id, size)) return;
		List<String> candidates = lastAccess.entrySet().stream().filter(entry -> !entry.getKey().equals(id))
			.sorted(java.util.Comparator.<Map.Entry<String, Long>, Boolean>comparing(entry -> {
				SetupSession session = sessions.get(entry.getKey());
				return !session.isComplete() && clock.millis() - entry.getValue() < IDLE_MILLIS;
			}).thenComparing(Map.Entry.comparingByValue())).map(Map.Entry::getKey).toList();
		for (String candidate : candidates) {
			if (fitsResidentBudget(id, size)) break;
			// These engines own server-driven expiry; evicting them would stall connected peers.
			if (sessions.get(candidate).hasPendingReactiveDecision() || compactClockChecks.contains(candidate)) continue;
			release(candidate); memoryEvictions++;
		}
		if (!fitsResidentBudget(id, size)) throw new MatchService.Failure("ACTIVATION_LIMIT");
	}

	private boolean fitsResidentBudget(String id, MatchMemoryBudget.ResidentSize size) {
		List<MatchMemoryBudget.ResidentSize> sizes = new ArrayList<>(residentSizes.size() + 1);
		residentSizes.forEach((matchId, current) -> {
			if (!matchId.equals(id)) sizes.add(current);
		});
		sizes.add(size);
		return memoryBudget.admitsResidents(sizes, detachedSlots(id));
	}

	private long detachedSlots(String id) {
		return retainedIds().stream().filter(key -> !key.equals(id) && !sessions.containsKey(key)).count();
	}

	private Set<String> retainedIds() {
		Set<String> ids = new HashSet<>(sessions.keySet());
		ids.addAll(compactProbes.keySet());
		return ids;
	}

	private int retainedSlots() { return retainedIds().size(); }

	private void requireResidentSlot(String id) {
		if (retainedSlots() < memoryBudget.residentLimit() || compactProbes.containsKey(id)) return;
		capacityRejections++;
		throw new MatchService.Failure("ACTIVATION_LIMIT");
	}

	public JsonObject handle(String owner, JsonObject request) { return handleWithOutcome(owner, request).response(); }

	public record DeadlinePublication(JsonObject state, boolean saveResumeChanged, Optional<JsonObject> abandonedAwayState) { }

	public Map<String, JsonObject> expireReactiveDecisions() {
		Map<String, JsonObject> states = new LinkedHashMap<>();
		expireDecisions().forEach((id, publication) -> states.put(id, publication.state()));
		return states;
	}

	/** Timer callbacks enqueue this on the same communication worker as coach commands. */
	public Map<String, DeadlinePublication> expireDecisions() {
		var changed = compactDeadlines();
		releaseIdle();
		return changed;
	}

	public HandleOutcome handleWithOutcome(String owner, JsonObject request) {
		return handleWithOutcome(owner, request, false, owner);
	}

	/** The application supplies the private receipt owner separately from the engine role. */
	public HandleOutcome handlePlayerWithOutcome(String role, JsonObject request, String accountId) {
		return handleWithOutcome(role, request, false, Objects.requireNonNull(accountId));
	}

	/** The caller must already have authenticated and authorized the separate computer service. */
	public HandleOutcome handleComputerWithOutcome(String authorizedRole, JsonObject request) {
		HandleOutcome result = handleWithOutcome(authorizedRole, request, true, null);
		SetupSession session = sessions.get(request.getString("matchId", null));
		JsonValue view = result.response().get("state");
		if (session != null && view != null && view.isObject()) {
			Long generation = generations.get(request.getString("matchId", null));
			if (generation != null) result.response().set("storageGeneration", generation);
			JsonObject computer = session.computerProjection();
			if (computer != null) view.asObject().add("computer", computer);
		}
		// The computer protocol consumes its complete private state on every full reply.
		result.response().remove("status").remove("acceptedRevision");
		return result;
	}

	private void logFailure(String phase, String matchId, String requestId, SQLException failure) {
		persistenceLog.rejected(phase, matchId, requestId, failure);
	}

	private HandleOutcome handleWithOutcome(String owner, JsonObject request, boolean computerChannel, String accountId) {
		String requestId = request.getString("requestId", null);
		String phase = "match-load";
		try {
			validate(request, computerChannel);
			String id = request.getString("matchId", null);
			MatchDocument document;
			try {
				document = matches.load(owner, id).document;
			} catch (MatchService.Failure failure) {
				// The V2 caller already checked account membership. A computer still needs its frozen identity.
				if (failure.recoveryFailure() && !computerChannel && request.get("expectedRevision") != null) {
					matches.requirePublishedMatch(id);
					var receipt = recovery.receipt(id, accountId, requestId);
					if (receipt != null) {
						receipt.check(request, fingerprint(request));
						return receiptOnly(receipt, requestId);
					}
				}
				throw failure;
			}
			if (computerChannel) {
				MatchDocument.Member member = computerOpponents.member(document);
				if (member == null || !member.role.equals(owner)) throw new MatchService.Failure("NOT_FOUND");
				owner = member.owner;
			}
			String role = owner.equals(document.home.owner) ? "home"
				: document.away != null && owner.equals(document.away.owner) ? "away" : null;
			if (role == null) throw new MatchService.Failure("NOT_FOUND");

			String operation = request.getString("operation", null);
			boolean computerLoad = computerChannel && "load".equals(operation);
			if (computerLoad && request.getLong("seenGeneration", 0) > 0
				&& document.lifecycle == MatchDocument.Lifecycle.ACTIVATED && !compactProbes.containsKey(id)
				&& !compactClockChecks.contains(id)) {
				safety.requireAutomaticAvailable(id);
				var row = compactStore.summaries(List.of(id), new LobbyReadBudget()).get(id);
				if (row != null && sessions.containsKey(id) && !Objects.equals(row.generation(), generations.get(id))) release(id);
				if (row != null && document.matchId.equals(row.summary().matchId())
					&& row.generation() == request.getLong("seenGeneration", 0)
					&& row.summary().revision() == request.getInt("seenRevision", -1) && row.summary().waitingForHuman(role, clock.millis()))
					return outcome(setupReplies.create(requestId, "UNCHANGED", false, JsonValue.NULL)
						.add("revision", row.summary().revision()).add("storageGeneration", row.generation()), false);
			}
			if (document.documentVersion < 3) throw new MatchService.Failure("NOT_ACTIVATED");
			requireStoredMatch(id);
			String actor = accountId;
			if (computerChannel) {
				ComputerCoach coach = computerOpponents.coach(document);
				if (isComputerGameOperation(operation) && ComputerOpponentService.BOGRUK_ID.equals(coach.opponentId)
					!= (request.get("computerDecision") != null)) {
					throw new IllegalArgumentException("Computer decision does not match coach policy");
				}
				actor = "computer:" + coach.opponentId;
			}
			return compactRequest(document, role, actor, request);
		}
		catch (MatchService.OutcomeUnknown failure) { return outcome(failure(requestId, "MATCH_OUTCOME_UNKNOWN"), false); }
        catch (MatchService.Failure failure) { return outcome(failure(requestId, failure.code), false); }
		catch (SQLException failure) {
			logFailure(phase, request.getString("matchId", null), requestId, failure);
			return outcome(failure(requestId, "PERSISTENCE_FAILED"), false);
		}
		catch (RuntimeException failure) { return outcome(failure(requestId, "INVALID_REQUEST"), false); }
	}

	public JsonObject failure(String id, String code) {
		return setupReplies.create(id, code, false, JsonValue.NULL);
	}

	/** Recipient-specific publication immediately after commit on the engine worker; caller authorizes first. */
	public JsonObject publishedState(String matchId, String role, boolean computer) throws SQLException {
		if (!("home".equals(role) || "away".equals(role)))
			throw new MatchService.Failure("NOT_FOUND");
		SetupSession session = sessions.get(matchId);
		if (session != null) {
			// ActiveMatchPublisher already obtained the batch authorization for this recipient.
			if (!generations.containsKey(matchId)) throw new MatchService.Failure("SESSION_UNAVAILABLE");
			if (computer && !session.computerMemberIs(role)) throw new MatchService.Failure("NOT_FOUND");
		} else {
			MatchDocument document = matches.load(role, matchId).document;
			if (document.lifecycle != MatchDocument.Lifecycle.ACTIVATED) return null;
			if (computer) {
				MatchDocument.Member member = computerOpponents.member(document);
				if (member == null || !role.equals(member.role)) throw new MatchService.Failure("NOT_FOUND");
			}
		}
		return residentPublication(matchId, role, computer);
	}

	/** Worker-local read for a recipient holding a current publication grant. */
	public JsonObject residentPublication(String matchId, String role, boolean computer) {
		SetupSession session = sessions.get(matchId);
		if (session == null) return null;
		if (session.isFailed())
			throw new MatchService.Failure("SESSION_UNAVAILABLE");
		// Called on the engine worker immediately after a successful checkpoint. Publication
		// must not expire decisions, refresh preferences or checkpoint the same state again.
		JsonObject response = session.decorateSaveResume(session.reply("broadcast", "ACCEPTED", false, role));
		if (!computer) {
			publicView.withChatWatermark(response.get("state").asObject(), session.compactHistory().chatCount());
			response.add("status", JsonObject.readFrom(session.format4Status(generations.get(matchId), clock.millis())));
		}
		if (computer) {
			Long generation = generations.get(matchId);
			if (generation != null) response.add("storageGeneration", generation);
			JsonObject projection = session.computerProjection();
			if (projection != null) response.get("state").asObject().add("computer", projection);
		}
		return response;
	}

	/** Internal v2 read-only source; authorization and visibility are enforced before this is invoked. */
	public JsonObject spectatorView(String matchId) throws SQLException {
		MatchDocument document = matches.load("home", matchId).document;
		if (document.lifecycle != MatchDocument.Lifecycle.ACTIVATED) throw new MatchService.Failure("NOT_FOUND");
		SetupSession session = readSession(document);
		JsonObject view = session.decorateSaveResumeState(session.spectatorView());
		return publicView.withChatWatermark(view, compactStore.chat().watermark(matchId));
	}

	private SetupSession readSession(MatchDocument document) throws SQLException {
		String matchId = document.matchId;
		releaseIdle();
		if (!sessions.containsKey(matchId)) {
			requireStoredMatch(matchId);
			compactSession(document);
		}
		SetupSession session = sessions.get(matchId);
		if (session == null || session.isFailed()) throw new MatchService.Failure("SESSION_UNAVAILABLE");
		lastAccess.put(matchId, clock.millis());
		return session;
	}

	public Map<String, MatchDocument> browseDocuments(List<String> ids, LobbyReadBudget budget) throws SQLException {
		return matches.browseDocuments(ids, budget);
	}

	/** Durable frozen facts for an already authorized browse entry. */
	public MatchDocument browseDocument(String matchId) throws SQLException {
		return matches.load("home", matchId).document;
	}

	/** Scalar public states for an authorized page; never restores or touches a native engine. */
	public Map<String, JsonObject> browseStates(List<String> ids, LobbyReadBudget budget) throws SQLException {
		return browseStates(ids, Map.of(), 0L, budget);
	}

	/** Add resume details to the owner's lobby using the same clock sample sent in the response. */
	public Map<String, JsonObject> currentMatchStates(List<String> ids, Map<String, MatchDocument> documents, long now,
		LobbyReadBudget budget) throws SQLException {
		return browseStates(ids, documents, retentionTime(now), budget);
	}

	/** Use the same time for lobby expiry, the client countdown and serialized admission. */
	public long retentionTime(long sample) {
		return clock.observe(sample);
	}

	private Map<String, JsonObject> browseStates(List<String> ids, Map<String, MatchDocument> resumeDocuments, long now,
		LobbyReadBudget budget) throws SQLException {
		budget.entries(ids.size());
		Map<String, JsonObject> result = new LinkedHashMap<>();
		List<String> missing = new ArrayList<>();
		for (String id : ids) {
			budget.check();
			SetupSession resident = sessions.get(id);
			if (resident != null && !resident.isFailed())
				result.put(id, resumeDocuments.containsKey(id) ? resident.resumeSummary(now) : resident.browseSummary());
			else missing.add(id);
		}
		var rows = compactStore.summaries(missing, budget);
		for (var entry : rows.entrySet()) {
			MatchRowSummary summary = entry.getValue().summary();
			if (!summary.failed()) result.put(entry.getKey(), summary.lobby(resumeDocuments.containsKey(entry.getKey()), now));
		}
		return result;
	}

	/** Bounded public history; the caller must authorize the viewer for this active match first. */
	public JsonObject transcriptPage(String matchId, int from, int limit) throws SQLException {
		return authorizedTranscriptPage(matchId, from, limit, () -> { });
	}

	private MatchRulesResolver rulesResolver() {
		return server.rulesResolver();
	}

	private MatchPresentation.Splash splash(MatchDocument document) {
		return server.presentation().bind(rulesResolver().recordedDefinition(document).selection()).splash();
	}

	/** Timestamp from the terminal record for an already authorized preparation liveness check.
	 * @throws MatchService.Failure with RECOVERY_UNSUPPORTED if the recorded match is missing or its storage version is unsupported
	 */
	public long completedAt(MatchDocument document) throws SQLException {
		if (!compactStore.contains(document.matchId)) {
			throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
		}
		return document.completion.completedAt();
	}

	/** Reads a participant's compact result and bounded navigation facts from the committed boundary. */
	JsonObject result(String owner, String matchId) throws SQLException {
		MatchDocument document = matches.load(owner, matchId).document;
		if (document.documentVersion < 3) return null;
		var summary = compactStore.resultSummary(matchId);
		if (summary == null) {
			throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
		}
		var seal = document.completion;
		if (seal == null) throw new MatchService.Failure("NOT_COMPLETED");
		seal.provenance().requireBinding(rulesResolver().recordedDefinition(document), document);
		if (!seal.digest().equals(summary.digest()) || summary.revision() != seal.finalRevision()
			|| summary.home() != seal.homeScore() || summary.away() != seal.awayScore())
			throw new MatchService.Failure("RECOVERY_CORRUPT");
		FrozenTeam home = document.home.team, away = document.away.team;
		JsonObject metadata = new JsonObject().add("formatVersion", 4).add(MatchProvenance.ENGINE, seal.provenance().engineVersion())
			.add("ruleset", home.ruleset).add("catalogVersion", home.catalogVersion).add("presetId", home.presetId)
			.add("presetVersion", home.presetVersion).add("matchId", matchId).add("homeScore", summary.home())
			.add("awayScore", summary.away()).add("finalRevision", summary.revision()).add("eventCount", summary.revision() + 1);
		var turns = summary.turns();
		if (turns == null) return new JsonObject().add("result", metadata);
		JsonObject players = new JsonObject();
		for (FrozenTeam team : List.of(home, away)) for (FrozenTeam.Player player : team.players)
			players.add(team.sourceTeamId + ":" + player.id, player.playerName.isEmpty() ? player.id : player.playerName);
		var result = new JsonObject().add("result", metadata);
		try {
			return result.add("history", new JsonObject().add("turns", turns)
				.add("homeName", home.teamName).add("awayName", away.teamName).add("players", players)
				.add("announcements", splash(document).replayCatalogue()));
		} catch (IllegalArgumentException unsupported) {
			return result.add("historyFailure", "REPLAY_UNSUPPORTED");
		}
	}

	/** Reads the keyframe at or before the target and the first page after that keyframe.
	 * @throws MatchService.Failure with NOT_FOUND for an unpublished match, RECOVERY_UNSUPPORTED for
	 * missing history or an unsupported storage, keyframe or record version, or RECOVERY_CORRUPT
	 * for a missing or invalid keyframe or record in that history
	 */
	public JsonObject seekMatchRecords(String matchId, int target, int limit) throws SQLException {
		MatchRecordHistory history = openRecordHistory(matchId);
		var frame = history.keyframeAtOrBefore(target);
		return history.recordPage(frame.revision() + 1, limit).add("keyframe",
			new JsonObject().add("formatVersion", 4).add("view", frame.state()));
	}

	/** Reads the next page starting at the supplied revision.
	 * @throws MatchService.Failure with NOT_FOUND for an unpublished match, RECOVERY_UNSUPPORTED for
	 * missing history or an unsupported storage or record version, or RECOVERY_CORRUPT
	 * for a missing or invalid record in that history
	 */
	public JsonObject matchRecordPage(String matchId, int from, int limit) throws SQLException {
		return openRecordHistory(matchId).recordPage(from, limit);
	}

	private MatchRecordHistory openRecordHistory(String matchId) throws SQLException {
		matches.requirePublishedMatch(matchId);
		MatchRecordHistory history = compactStore.openHistory(matchId);
		if (history == null) throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
		return history;
	}

	@FunctionalInterface
	public interface HistoryReadAccess {
		void check() throws SQLException;
	}

	/** Renew the viewer's grant at every bounded history read. */
	public JsonObject authorizedTranscriptPage(String matchId, int from, int limit, HistoryReadAccess access) throws SQLException {
		access.check();
		SetupSession session = sessions.get(matchId);
		if (session != null && !session.isFailed()) {
			var cached = session.catchupTail.transcript(from, limit, session.revision());
			if (cached != null) {
				access.check();
				return cached;
			}
		}
		access.check();
		var history = openRecordHistory(matchId);
		access.check();
		var document = matches.load("home", matchId).document;
		return new CompactCoachTranscript(document, splash(document)).page(history, from, limit, access);
	}

	/** Read a bounded publication range once for all recipients, without restoring the engine. */
	public CoachChange coachChange(String matchId, int revision) throws SQLException {
		SetupSession session = sessions.get(matchId);
		if (session != null) {
			if (!session.canPublishCompactRecord(revision)) return null;
			var change = session.cachedCompactChange(revision);
			if (change != null) return change;
			// A record can fit the live transport but exceed the tail budget. Read it once for the publication.
			var page = matchRecordPage(matchId, revision, 1);
			return session.projectCompactChange(page.get("records").asArray().get(0).asObject());
		}
		return null;
	}

	JsonObject residentCatchupTailMetrics(String matchId) {
		var tail = sessions.get(matchId).catchupTail;
		return new JsonObject().add("records", tail.retainedRecords()).add("bytes", tail.retainedBytes())
			.add("residents", sessions.size());
	}

	/** Bounded public changes followed by the freshly authorized recipient's current offer. */
	public JsonObject repairPage(int base, JsonObject state) {
		String id = state.get("matchId").asString();
		SetupSession session = sessions.get(id);
		if (session == null || session.isFailed()) return null;
		return session.catchupTail.page(base, state);
	}

	/** Chat cursor accompanying an authorized snapshot. No read can restore a session. */
	public int chatWatermark(String matchId) throws SQLException {
		SetupSession session = sessions.get(matchId);
		if (session != null) return session.chatWatermark();
		requireStoredMatch(matchId);
		return compactStore.chat().watermark(matchId);
	}

	public JsonObject chatPage(String matchId, int from, int limit) throws SQLException {
		matches.requirePublishedMatch(matchId);
		requireStoredMatch(matchId);
		return compactStore.chat().page(matchId, from, limit);
	}

	public MatchChat.Outcome sendChat(String matchId, String accountId, String role, String requestId, String content) throws SQLException {
		matches.requirePublishedMatch(matchId);
		requireStoredMatch(matchId);
		return compactStore.chat().append(matchId, accountId, role, requestId, content, clock);
	}

	public JsonObject routePreview(String role, String matchId, int revision, com.eclipsesource.json.JsonArray waypoints) throws SQLException {
		return movementSession(role, matchId).routePreview(role, revision, waypoints);
	}

	public JsonObject movementRange(String role, String matchId, int revision, String playerId) throws SQLException {
		return movementSession(role, matchId).movementRange(role, revision, playerId);
	}

	public JsonObject movementPreview(String role, String matchId, int revision, String playerId,
		String kind, String targetPlayerId, com.eclipsesource.json.JsonArray waypoints) throws SQLException {
		return movementSession(role, matchId).movementPreview(role, revision, playerId, kind, targetPlayerId, waypoints);
	}

	public JsonObject movementPreview(String role, String matchId, int revision, String playerId,
		String kind, String targetPlayerId, JsonObject targetSquare, com.eclipsesource.json.JsonArray waypoints) throws SQLException {
		return movementSession(role, matchId).movementPreview(role, revision, playerId, kind, targetPlayerId, targetSquare, waypoints);
	}

	private SetupSession movementSession(String role, String matchId) throws SQLException {
		MatchDocument document = matches.load(role, matchId).document;
		if (!role.equals(document.home.owner) && (document.away == null || !role.equals(document.away.owner))
			|| document.lifecycle != MatchDocument.Lifecycle.ACTIVATED)
			throw new MatchService.Failure("NOT_FOUND");
		return readSession(document);
	}

	private void validate(JsonObject request, boolean computerChannel) {
		String operation = request.get("operation").asString();
		String[] base = { "version", "type", "operation", "requestId", "matchId" };
		List<String> fields = new ArrayList<>(Arrays.asList(base));
		if (computerChannel && "load".equals(operation) && request.get("seenGeneration") != null) {
			fields.add("seenGeneration");
			fields.add("seenRevision");
			if (request.get("seenRevision") == null || request.get("seenGeneration").asLong() < 0
				|| request.get("seenRevision").asInt() < -1) throw new IllegalArgumentException("Invalid computer probe");
		}
		if (computerChannel && request.get("computerDecision") != null) {
			if (!isComputerGameOperation(operation)) throw new IllegalArgumentException();
			fields.add("computerDecision");
		}
		if (!"load".equals(operation) && !"concessionStatus".equals(operation)) {
			fields.add("expectedRevision");
			if (request.get("expectedRevision").asInt() < 0) throw new IllegalArgumentException();
		}
		switch (operation) {
			case "load": case "concessionStatus": case "confirm": case "concede": case "saveRequest": case "resumeRequest": break;
			case "saveAccept": case "saveReject": case "saveCancel": case "resumeAccept": case "resumeReject": case "resumeCancel":
				fields.add("proposalId"); if (!request.get("proposalId").asString().matches("[0-9a-f-]{36}")) throw new IllegalArgumentException(); break;
			case "action":
                fields.add("actionId");
                if (request.get("actionId").asString().length() > 200) throw new IllegalArgumentException();
                if (request.get("playerIds") != null) {
                    fields.add("playerIds");
                    if (request.get("playerIds").asArray().size() > 16) throw new IllegalArgumentException();
                    for (JsonValue player : request.get("playerIds").asArray())
                        if (player.asString().isEmpty() || player.asString().length() > 200) throw new IllegalArgumentException();
                }
                break;
			case "route":
				fields.add("playerId"); fields.add("waypoints");
				if (request.get("playerId").asString().length() > 200) throw new IllegalArgumentException();
				com.eclipsesource.json.JsonArray waypoints = request.get("waypoints").asArray();
				if (waypoints.size() < 1 || waypoints.size() > 20) throw new IllegalArgumentException();
				for (JsonValue item : waypoints) {
					JsonObject point = item.asObject();
					if (point.size() != 2 || !point.names().contains("x") || !point.names().contains("y")) throw new IllegalArgumentException();
					point.get("x").asInt(); point.get("y").asInt();
				}
				break;
			case "movement":
				fields.add("playerId"); fields.add("kind"); fields.add("targetPlayerId"); fields.add("waypoints");
				if (request.get("targetSquare") != null) {
					fields.add("targetSquare");
					JsonObject square = request.get("targetSquare").asObject();
					if (!"pass".equals(request.getString("kind", null)) || !request.get("targetPlayerId").isNull()
						|| square.size() != 2 || !square.names().containsAll(java.util.Arrays.asList("x", "y"))
						|| square.get("x").asInt() < 0 || square.get("x").asInt() > 25
						|| square.get("y").asInt() < 0 || square.get("y").asInt() > 14) throw new IllegalArgumentException();
				}
				if (request.get("playerId").asString().length() > 200) throw new IllegalArgumentException();
				String kind = request.get("kind").asString();
				if (!("move".equals(kind) || "blitz".equals(kind) || "foul".equals(kind)
					|| "pass".equals(kind) || "handOff".equals(kind))) throw new IllegalArgumentException();
				if (request.get("targetPlayerId") != null && !request.get("targetPlayerId").isNull()
					&& request.get("targetPlayerId").asString().length() > 200) throw new IllegalArgumentException();
				com.eclipsesource.json.JsonArray movementPoints = request.get("waypoints").asArray();
				if (movementPoints.size() > 20 || "move".equals(kind) && movementPoints.isEmpty()) throw new IllegalArgumentException();
				for (JsonValue item : movementPoints) {
					JsonObject point = item.asObject();
					new MovementWaypoint(point);
				}
				break;
			case "choice": fields.add("promptId"); fields.add("optionId"); request.get("promptId").asString(); request.get("optionId").asString(); break;
            case "formation":
                fields.add("formationIndex");
                if (request.get("formationIndex").asInt() < 0 || request.get("formationIndex").asInt() > 2) throw new IllegalArgumentException();
                break;
			case "place":
				fields.add("playerId"); fields.add("to"); request.get("playerId").asString();
				if (!request.get("to").isNull()) {
					JsonObject to = request.get("to").asObject();
					if (to.size() != 2 || !new HashSet<>(to.names()).equals(new HashSet<>(Arrays.asList("x", "y")))) throw new IllegalArgumentException();
					to.get("x").asInt(); to.get("y").asInt();
				}
				break;
			default: throw new IllegalArgumentException();
		}
		if (request.size() != fields.size() || !new HashSet<>(request.names()).equals(new HashSet<>(fields))
			|| request.get("version").asInt() != 1 || !"setup".equals(request.get("type").asString())
			|| !request.get("requestId").asString().matches("[A-Za-z0-9_-]{1,100}")) throw new IllegalArgumentException();
	}

	public static final Set<String> SAVE_RESUME_OPERATIONS = Set.of(
		"saveRequest", "saveAccept", "saveReject", "saveCancel", "resumeRequest", "resumeAccept", "resumeReject", "resumeCancel");

	private boolean isSaveResumeOperation(String operation) { return SAVE_RESUME_OPERATIONS.contains(operation); }

	private boolean isComputerGameOperation(String operation) {
		return Arrays.asList("action", "choice", "place", "confirm", "route", "movement").contains(operation);
	}
}
