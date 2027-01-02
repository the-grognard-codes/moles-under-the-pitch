package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.FieldCoordinateBounds;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.dialog.DialogKickSkillParameter;
import com.fumbbl.ffb.inducement.Inducement;
import com.fumbbl.ffb.inducement.Usage;
import com.fumbbl.ffb.kickoff.KickoffResult;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.Team;
import com.fumbbl.ffb.model.TurnData;
import com.fumbbl.ffb.model.property.NamedProperties;
import com.fumbbl.ffb.model.skill.Skill;
import com.fumbbl.ffb.net.commands.ClientCommand;
import com.fumbbl.ffb.net.commands.ServerCommandModelSync;
import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.engine.Action;
import com.fumbbl.ffb.server.engine.DecisionRejected;
import com.fumbbl.ffb.server.engine.DecisionRules;
import com.fumbbl.ffb.server.engine.DeclaredAction;
import com.fumbbl.ffb.server.engine.KickoffBudgetLookup;
import com.fumbbl.ffb.server.engine.RulesSession;
import com.fumbbl.ffb.server.engine.StagingRules;
import com.fumbbl.ffb.server.match.worker.WorkerTask;
import com.fumbbl.ffb.server.match.worker.WorkerTiming;
import com.fumbbl.ffb.server.skilluse.SkillUsePreferences;
import com.fumbbl.ffb.server.step.KickoffAdjustmentBudget;
import com.fumbbl.ffb.server.step.StepId;
import com.fumbbl.ffb.server.team.bb2025.TeamFormations;
import com.fumbbl.ffb.util.UtilBox;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

/** One authoritative engine lifetime, initialized once or restored from a versioned private checkpoint. */
public final class SetupSession {
	private static final int COMPACT_SNAPSHOT_VERSION = 4;
	private static final int COMPACT_SNAPSHOT_DEPTH = 96;
	private final SetupStaging staging;

	private int lastCapturedCommand;
	private int capturedCommandCount;
	private CompactMatchWrite.Capture compactCapture;
	private final Format4Records format4 = new Format4Records();
	private final MatchPhases phases = new MatchPhases();
	private Format4Records.Baseline pendingFormat4;
	private Format4Records.Baseline committedFormat4;
	private boolean compactRecordFitsLive;
	private CompactCoachTranscript compactTranscript;
	final MatchCatchupTail catchupTail = new MatchCatchupTail();
	private CompactMatchWrite.History compactHistory;
	private final MatchTurnIndex compactTurns = new MatchTurnIndex();
	private JsonObject unfinishedMovement;
	private boolean compactWriting;
	private boolean released;
	private boolean defaultSetup;
	private boolean saveResume;

	private final DecisionRules decisions;
	private final DecisionRules.Movement movementRules;
	private final GameState state;

	void configureSkillUsePreferences(SkillUsePreferences home, SkillUsePreferences away) {
		requireAvailable();
		state.getOptionalSkillUse().configure(home, away);
	}
	private final String matchId;
	private final Set<String> kickoffSelection = new LinkedHashSet<>();
	private JsonObject confirmedKickoff;
	private int revision;
	private int drive = 1;
	private final DecisionLimit decisionLimit = new DecisionLimit();
	private final MatchDocument document;
	private final MatchDocument.Member computerMember;
	private boolean failed;
	private RecoveryDice recoveryDice;
	private SaveResumeState saveResumeState;
	private ComputerPolicyState computerPolicy;
	private long homeReserveUsedMs;
	private long awayReserveUsedMs;
	private final DecisionRules.Reaction reactiveDecision;
	private final CommittedBlockPresentation blockPresentation = new CommittedBlockPresentation();
	private final MatchAnnouncementPresentation announcements;
	private final MatchPresentation.Providers presenters;
	private final RulesSession rules;
	private final MatchProvenance provenance;
	private final DriveTrackerPresentation driveTracker = new DriveTrackerPresentation();
	private boolean expiringReaction;
	private static final long TURN_ALLOWANCE_MS = 120_000L;
	private static final long RESERVE_ALLOWANCE_MS = 600_000L;

	SetupSession(FantasyFootballServer server, MatchDocument document, long engineId,
		boolean defaultSetup, boolean saveResume) {
		this(server, document, engineId, defaultSetup, saveResume, new RecoveryDice());
	}

	SetupSession(FantasyFootballServer server, MatchDocument document, long engineId,
		boolean defaultSetup, boolean saveResume, RecoveryDice initialDice) {
		this.defaultSetup = defaultSetup;
		this.saveResume = saveResume;
		if (saveResume) saveResumeState = new SaveResumeState(0L);
		this.document = document;
		computerMember = new ComputerOpponentService(null).member(document);
		matchId = document.matchId;
		if (document.computer != null) {
			if (computerMember == null) throw new IllegalArgumentException("Missing computer member");
			computerPolicy = new ComputerPolicyState(computerMember.role);
		}
		rules = server.rulesResolver().open(document);
		provenance = new MatchProvenance(rules.selection(), rules.settings(), document);
		presenters = server.presentation().bind(rules.selection());
		announcements = new MatchAnnouncementPresentation(presenters.splash());
		state = newGameState(server);
		decisions = rules.decisions().bind(state);
		movementRules = decisions.movement();
		reactiveDecision = decisions.reaction();
		staging = new SetupStaging(state, document, decisions);
		recoveryDice = initialDice;
		state.getDiceRoller().setRecoveryRoll(recoveryDice::roll);
		Game game = state.getGame();
		game.setId(engineId);
		rules.initialize(state, server.getDebugLog());
		FrozenTeamEngineConverter converter = new FrozenTeamEngineConverter();
		game.setTeamHome(converter.convert(document.home.team, game.getRules()));
		game.setTeamAway(converter.convert(document.away.team, game.getRules()));
		initializeTeam(game.getTeamHome(), document.home.owner, document.home.team.teamName.isEmpty() ? "Home" : document.home.team.teamName);
		initializeTeam(game.getTeamAway(), document.away.owner, document.away.team.teamName.isEmpty() ? "Away" : document.away.team.teamName);
		UtilBox.refreshBoxes(game);
		game.setHomePlaying(false);
		game.setTurnMode(TurnMode.START_GAME);
		// Persisted preparation and explicit activation replace the legacy lobby's start acknowledgement.
		game.setStarted(new Date());
		rules.pushOpening(state);
		state.startNextStep();
		refreshReaction(System.currentTimeMillis());
		assertSupported();
		captureMatchRecord("START", "system", JsonValue.NULL);
	}

	private GameState newGameState(FantasyFootballServer server) {
		return new GameState(server, rules.factories()) {
			@Override public boolean consumesDeclaredActions() { return true; }
			@Override public boolean usesCompactSnapshot() { return true; }
			@Override public void observeModelSync(ServerCommandModelSync sync) {
				blockPresentation.observe(this, sync);
				announcements.observe(sync);
				phases.sync(sync.getCommandNr());
			}
			@Override public void observeEndTurnParameter(StepId source, boolean endTurn) { announcements.cause(getGame(), source, endTurn); }
			@Override public void observeTurnoverReason(String reason) { announcements.reason(getGame(), reason); }
			@Override public void observeTurnEnd(Player<?> scorer, boolean lastTurnOfHalf) {
				String boundary = announcements.end(getGame(), scorer, lastTurnOfHalf);
				if ((scorer != null || getGame().getTurnMode() == TurnMode.REGULAR)) {
					phases.enter("turnCleanup", getGame());
					if (boundary != null) phases.marker(boundary);
				}
				announcements.flush(this);
			}
			@Override public void observeStepStart(StepId step) {
				switch (step) {
					case INIT_START_GAME -> phases.enter("prelude", getGame());
					case COIN_CHOICE, INIT_KICKOFF -> phases.enter("driveStart", getGame());
					case KICKOFF -> phases.enter("kickoff", getGame());
					case INIT_END_GAME -> phases.enter("matchEnd", getGame());
					default -> { } // Nested steps and decisions inherit their caller's phase.
				}
			}
			@Override public void observeDriveEnd() { phases.enter("driveEnd", getGame()); }
			@Override public void observeTurnStarting() { phases.enter("turnStart", getGame()); }
			@Override public void observeHalfEnd() {
				phases.halfEnd();
				announcements.halfEnd();
			}
			@Override public void observePlayableTurn() {
				announcements.playable(getGame());
				if (getGame().getTurnMode() == TurnMode.REGULAR && getGame().getFinished() == null
					&& phases.enter("turnPlay", getGame())) phases.marker("turnStart");
				announcements.flush(this);
			}
			@Override public void observeKickoffResult(KickoffResult result) { announcements.kickoff(getGame(), result); }
			@Override protected void observeWeather() {
				announcements.weather(getGame(), getCurrentStep() != null && getCurrentStep().getId() == StepId.APPLY_KICKOFF_RESULT);
			}
			@Override public void observeMatchFinished() {
				phases.enter("matchEnd", getGame());
				announcements.finished(getGame());
				announcements.flush(this);
			}
		};
	}

	static boolean supportsCompactSnapshot(JsonObject snapshot) {
		try {
			if (snapshot.get("retainedConcession") != null || snapshot.get("snapshotVersion").asInt() != COMPACT_SNAPSHOT_VERSION)
				return false;
			var engine = snapshot.get(MatchProvenance.ENGINE).asString();
			if (engine.isBlank() || engine.length() > 100) throw new MatchService.Failure("RECOVERY_CORRUPT");
			return CompletedMatch.ENGINE_VERSION.equals(engine)
				&& snapshot.get("recordVersion").asInt() == MatchRecordHistory.VERSION
				&& snapshot.get("reactionVersion").asInt() == 1 && snapshot.get("activationVersion").asInt() == 1
				&& snapshot.get("dice").asObject().get("version").asInt() == RecoveryDice.VERSION;
		} catch (NullPointerException | UnsupportedOperationException | NumberFormatException malformed) {
			throw new MatchService.Failure("RECOVERY_CORRUPT");
		}
	}

	/** @throws IllegalArgumentException if the snapshot cannot be decoded or restored. */
	static SetupSession restoreCompactSnapshot(FantasyFootballServer server, String snapshot) {
		try {
			JsonObject payload = new MatchJson().parse(snapshot, CompactMatchWrite.SNAPSHOT_LIMIT, COMPACT_SNAPSHOT_DEPTH);
			if (!supportsCompactSnapshot(payload))
				throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
			MatchDocument document = new MatchJson().readFrozenMatch(payload.get("matchId").asString(), payload.get("frozen").asObject());
			return new SetupSession(server, document, payload);
		} catch (MatchService.Failure failure) {
			throw failure;
		} catch (RuntimeException invalid) {
			throw new IllegalArgumentException("Invalid compact match snapshot", invalid);
		}
	}

	private static JsonValue takeSnapshotField(JsonObject snapshot, String field) {
		JsonValue value = snapshot.get(field);
		if (value == null) throw new IllegalArgumentException("Missing compact snapshot field " + field);
		snapshot.remove(field);
		return value;
	}

	SetupSession(FantasyFootballServer server, MatchDocument document, JsonObject payload) {
		this.document = document;
		computerMember = new ComputerOpponentService(null).member(document);
		matchId = document.matchId;
		if (!supportsCompactSnapshot(payload)) throw new MatchService.Failure("RECOVERY_UNSUPPORTED");
		var resolver = server.rulesResolver();
		var definition = resolver.resolve(document);
		if (!matchId.equals(payload.getString("matchId", null)) || !ordered(frozen()).equals(ordered(payload.get("frozen"))))
			throw new IllegalArgumentException("Recovery frozen inputs differ");
		var saved = new MatchProvenance(payload);
		saved.requireBinding(definition, document);
		provenance = saved.writtenHere();
		rules = resolver.open(definition);
		presenters = server.presentation().bind(rules.selection());
		announcements = new MatchAnnouncementPresentation(presenters.splash());
		state = newGameState(server);
		decisions = rules.decisions().bind(state);
		movementRules = decisions.movement();
		reactiveDecision = decisions.reaction();
		JsonValue savedAnnouncements = payload.get("matchAnnouncements");
		if (savedAnnouncements != null) payload.remove("matchAnnouncements");
		JsonValue savedBlockPresentation = payload.get("blockPresentation");
		if (savedBlockPresentation != null) payload.remove("blockPresentation");
		JsonValue savedComputer = payload.get("computerMemory");
		if (savedComputer != null) {
			if (document.computer == null || computerMember == null) throw new IllegalArgumentException("Unexpected computer memory");
			computerPolicy = new ComputerPolicyState(computerMember.role, savedComputer.asObject());
			payload.remove("computerMemory");
		} else if (document.computer != null) throw new IllegalArgumentException("Missing computer memory");
		JsonValue savedReaction = payload.get("reactiveDecision");
		if (savedReaction != null) payload.remove("reactiveDecision");
		payload.remove("reactionVersion");
		staging = new SetupStaging(state, document, decisions);
		defaultSetup = payload.get("defaultSetupEnabled").asBoolean();
		payload.remove("defaultSetupEnabled");
		saveResume = payload.get("saveResumeEnabled").asBoolean();
		payload.remove("activationVersion");
		JsonValue savedActivation = payload.get("pendingActivation");
		if (savedActivation != null) payload.remove("pendingActivation");
            JsonValue savedKickoff = payload.get("confirmedKickoff");
            if (savedKickoff != null) {
                confirmedKickoff = savedKickoff.asObject();
                exactRecovery(confirmedKickoff, "event", "actor", "playerIds");
                if (!java.util.Arrays.asList("QUICK_SNAP", "CHARGE", "SOLID_DEFENCE").contains(confirmedKickoff.getString("event", null))
                    || !java.util.Arrays.asList("home", "away").contains(confirmedKickoff.getString("actor", null))
                    || confirmedKickoff.get("playerIds").asArray().size() > 16) throw new IllegalArgumentException("Invalid confirmed kickoff");
                Set<String> ids = new LinkedHashSet<>();
                for (JsonValue id : confirmedKickoff.get("playerIds").asArray())
                    if (!ids.add(id.asString())) throw new IllegalArgumentException("Duplicate kickoff participant");
                payload.remove("confirmedKickoff");
            }
		payload.remove("snapshotVersion").remove("recordVersion").remove(MatchProvenance.ENGINE).remove("writerBuild")
			.remove("rulesetId").remove("rulesetVersion").remove("mode").remove("modeVersion").remove("configurationId");
		lastCapturedCommand = takeSnapshotField(payload, "lastCapturedCommand").asInt();
		compactHistory = new CompactMatchWrite.History(takeSnapshotField(payload, "historyBoundary").asObject());
		committedFormat4 = format4.restoreBaseline(takeSnapshotField(payload, "recordedView").asObject(),
			matchId, payload.getInt("revision", -2), takeSnapshotField(payload, "lastRecordTime"));
		phases.restore(committedFormat4.view().get("phaseCursor").asObject());
		JsonValue savedMovement = takeSnapshotField(payload, "unfinishedMovement");
		JsonValue savedSkillPolicy = takeSnapshotField(payload, "skillPolicy");
		JsonValue savedDrive = takeSnapshotField(payload, "driveTracker");
		JsonValue savedDecisionLimit = takeSnapshotField(payload, "decisionLimit");
		if (payload.get("native").asObject().get("gameLog") != null || savedAnnouncements == null
			|| savedBlockPresentation == null)
			throw new IllegalArgumentException("Invalid compact continuation");
		exactRecovery(payload, "matchId", "frozen", "revision", "drive", "failed", "native", "dice", "testRolls",
			"turnTimeStarted", "lastCommandNr", "kickoffSelection", "saveResumeEnabled", "saveResume", "pendingRoute", "clock");
		if (!saveResume && !payload.get("saveResume").isNull())
			throw new IllegalArgumentException("Unexpected save/resume state");
		revision = payload.get("revision").asInt();
		drive = payload.get("drive").asInt();
		failed = payload.get("failed").asBoolean();
		if (revision < 0 || drive < 1 || failed)
			throw new IllegalArgumentException("Invalid recovery counters or status");
		recoveryDice = new RecoveryDice(payload.get("dice").asObject());
		state.getDiceRoller().setRecoveryRoll(recoveryDice::roll);
		// Existing checkpoints may retain either iteration order for native sets.
		JsonObject nativeSnapshot = new RecoveryNativeJson().normalize(payload.get("native").asObject());
		state.initFrom(server.getFactorySource(), nativeSnapshot);
		state.restoreContinuation(nativeSnapshot.get("continuation").asObject());
		blockPresentation.restore(savedBlockPresentation.asObject(), state.getGame());
		announcements.restore(savedAnnouncements.asObject());
		if (savedReaction != null && !savedReaction.isNull()) {
			reactiveDecision.restoreSnapshot(savedReaction.asObject(), state);
		}
		rules.bind(state, server.getDebugLog());
		state.setTurnTimeStarted(payload.get("turnTimeStarted").asLong());
		if (payload.get("clock") != null) {
			JsonObject clock = payload.get("clock").asObject();
			exactRecovery(clock, "homeUsedMs", "awayUsedMs");
			homeReserveUsedMs = clock.get("homeUsedMs").asLong();
			awayReserveUsedMs = clock.get("awayUsedMs").asLong();
			if (homeReserveUsedMs < 0 || awayReserveUsedMs < 0 || homeReserveUsedMs > RESERVE_ALLOWANCE_MS
				|| awayReserveUsedMs > RESERVE_ALLOWANCE_MS) throw new IllegalArgumentException("Invalid clock bank");
		}
		long lastCommand = payload.get("lastCommandNr").asLong();
		if (lastCommand < lastCapturedCommand || lastCommand > Integer.MAX_VALUE
			|| lastCapturedCommand < 0 || compactHistory.recordCount() != revision + 1)
			throw new IllegalArgumentException("Invalid compact command or record boundary");
		state.initCommandNrGenerator(lastCommand);
		for (JsonObject.Member queue : payload.get("testRolls").asObject()) {
			java.util.ArrayList<com.fumbbl.ffb.DiceCategory> rolls = new java.util.ArrayList<>();
			for (JsonValue roll : queue.getValue().asArray()) {
				com.fumbbl.ffb.DiceCategory category = new com.fumbbl.ffb.DiceCategory();
				category.parseCommand(Integer.toString(roll.asInt()), state.getGame(), state.getGame().getTeamHome());
				rolls.add(category);
			}
			state.getDiceRoller().getTestRolls().put(queue.getName(), rolls);
		}
		for (JsonValue selection : payload.get("kickoffSelection").asArray()) kickoffSelection.add(selection.asString());
		if (saveResume) saveResumeState = new SaveResumeState(payload.get("saveResume").asObject());
		decisionLimit.restoreSnapshot(savedDecisionLimit.asObject());
		DriveTrackerPresentation.Summary summary = new DriveTrackerPresentation.Summary(savedDrive.asObject());
		if (summary.drive() != drive) throw new IllegalArgumentException("Invalid compact drive");
		driveTracker.restoreSummary(summary);
		state.getOptionalSkillUse().restore(savedSkillPolicy);
		if (!savedMovement.isNull()) {
			unfinishedMovement = savedMovement.asObject();
			if (unfinishedMovement.get("complete").asBoolean()
				|| state.getGame().getPlayerById(unfinishedMovement.get("playerId").asString()) == null)
				throw new IllegalArgumentException("Invalid unfinished movement");
		}
		movementRules.restore(payload.get("pendingRoute"), savedActivation, revision);
		assertSupported();
		if (!ordered(compactNative()).equals(payload.get("native")))
			throw new IllegalArgumentException("Compact native state did not round-trip");
	}

	int revision() {
		requireAvailable();
		return revision;
	}

	CompactMatchWrite.Capture compactCapture() {
		requireAvailable();
		return compactCapture;
	}

	CompactMatchWrite.History compactHistory() {
		requireAvailable();
		return compactHistory;
	}

	void restoreCompactTurns(List<MatchRecordHistory.TurnIndexEntry> turns) {
		requireAvailable();
		turns.forEach(compactTurns::add);
	}

	JsonArray compactTurnSummary() {
		requireAvailable();
		return compactTurns.jsonWith(compactCapture == null ? null : compactCapture.turn());
	}

	/**
	 * Attempts a compact write and releases the session unless the write is confirmed durable.
	 * @throws IllegalStateException if the session or write boundary is invalid, or a write is reentrant
	 * @throws RuntimeException if the writer or release callback fails
	 */
	CompactMatchWrite.Result writeCompactSnapshot(CompactMatchWrite.History boundary,
		Function<CompactMatchWrite, CompactMatchWrite.Result> write, Runnable release) {
		requireAvailable();
		Objects.requireNonNull(release);
		if (compactWriting) throw new IllegalStateException("Compact snapshot write already in progress");
		compactWriting = true;
		boolean durable = false;
		try {
			Objects.requireNonNull(write);
			if (failed || boundary == null || boundary.recordCount() != revision + 1
				|| compactHistory != null && (boundary.chatCount() < compactHistory.chatCount()
					|| compactCapture == null && !compactHistory.digest().equals(boundary.digest()))
				|| state.getGameLog().size() != capturedCommandCount)
				throw new IllegalStateException("Invalid compact snapshot write boundary");
			CompactMatchWrite candidate = new CompactMatchWrite(compactSnapshot(boundary), compactCapture);
			CompactMatchWrite.Result result = Objects.requireNonNull(write.apply(candidate));
			if (result == CompactMatchWrite.Result.DURABLE) {
				state.getGameLog().discardCapturedCommands(capturedCommandCount);
				capturedCommandCount = 0;
				compactHistory = boundary;
				if (compactCapture != null) compactTurns.add(compactCapture.turn());
				if (pendingFormat4 != null) {
					committedFormat4 = pendingFormat4;
					pendingFormat4 = null;
					rememberCompactRecord(compactCapture.record());
				}
				compactCapture = null;
				durable = true;
			}
			return result;
		} finally {
			compactWriting = false;
			if (!durable) discardCompact(release);
		}
	}

	void discardCompact(Runnable release) {
		released = true;
		release.run();
	}


	private void requireAvailable() {
		if (released) throw new IllegalStateException("Compact session unavailable");
	}

	private void requireCommittedCompactState() {
		if (released || compactWriting || compactCapture != null)
			throw new IllegalStateException("Compact session must commit before accepting another decision");
	}

	private String compactSnapshot(CompactMatchWrite.History boundary) {
		Format4Records.Baseline baseline = pendingFormat4 == null ? committedFormat4 : pendingFormat4;
		JsonArray selections = new JsonArray();
		kickoffSelection.forEach(selections::add);
		JsonObject payload = provenance.write(new JsonObject().add("snapshotVersion", COMPACT_SNAPSHOT_VERSION))
			.add("recordVersion", MatchRecordHistory.VERSION)
			.add("matchId", matchId).add("frozen", frozen()).add("revision", revision).add("drive", drive).add("failed", failed)
			.add("native", compactNative()).add("dice", recoveryDice.snapshot()).add("testRolls", testRolls())
			.add("turnTimeStarted", state.getTurnTimeStarted()).add("lastCommandNr", state.getLastCommandNr())
			.add("lastCapturedCommand", lastCapturedCommand).add("kickoffSelection", selections)
			.add("decisionLimit", decisionLimit.snapshot()).add("driveTracker", driveTracker.exportSummary().json())
			.add("unfinishedMovement", unfinishedMovement == null ? JsonValue.NULL : unfinishedMovement)
			.add("skillPolicy", state.getOptionalSkillUse().snapshot()).add("historyBoundary", boundary.json())
			.add("recordedView", baseline.view()).add("lastRecordTime", baseline.at());
		addContinuationFields(payload);
		return new CanonicalJson().encode(payload, CompactMatchWrite.SNAPSHOT_LIMIT, COMPACT_SNAPSHOT_DEPTH,
			() -> new IllegalArgumentException("Compact snapshot exceeds encoding limits"));
	}

	private JsonObject testRolls() {
		JsonObject rolls = new JsonObject();
		state.getDiceRoller().getTestRolls().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
			JsonArray queue = new JsonArray(); entry.getValue().forEach(roll -> queue.add(roll.testRoll())); rolls.add(entry.getKey(), queue);
		});
		return rolls;
	}

	private void addContinuationFields(JsonObject payload) {
		payload.add("defaultSetupEnabled", defaultSetup);
		if (confirmedKickoff != null) payload.add("confirmedKickoff", confirmedKickoff);
		if (reactiveDecision.pending()) payload.add("reactiveDecision", reactiveDecision.checkpoint());
		payload.add("reactionVersion", 1);
		payload.add("blockPresentation", blockPresentation.checkpoint());
		payload.add("matchAnnouncements", announcements.checkpoint());
		payload.add("saveResumeEnabled", saveResume);
		payload.add("saveResume", saveResume ? saveResumeState.summaryJson() : JsonValue.NULL);
		payload.add("pendingRoute", movementRules.routeCheckpoint());
		payload.add("activationVersion", 1);
		var activation = movementRules.activationCheckpoint();
		if (activation != null) payload.add("pendingActivation", activation);
		payload.add("clock", new JsonObject().add("homeUsedMs", homeReserveUsedMs).add("awayUsedMs", awayReserveUsedMs));
		if (computerPolicy != null) payload.add("computerMemory", computerPolicy.json());
	}

	MatchProvenance provenance() { return provenance; }

	private JsonObject frozen() {
		return new MatchJson().frozenIdentity(document);
	}

	void validateComputerDecision(JsonObject request) {
		requireAvailable();
		if (computerPolicy == null || request.get("computerDecision") == null)
			throw new IllegalArgumentException("Missing computer policy state");
		computerPolicy.validateDecision(request.get("computerDecision").asObject(), document.computer,
			request.getInt("expectedRevision", -1) == revision);
	}

	void acceptComputerDecision(JsonObject request) {
		requireAvailable();
		computerPolicy.accept(request.get("computerDecision").asObject());
	}

	/** Only the authenticated computer response path adds this private projection. */
	JsonObject computerProjection() {
		requireAvailable();
		ComputerOpponentService opponents = new ComputerOpponentService(null);
		MatchDocument.Member member = opponents.member(document);
		if (member == null) return null;
		ComputerCoach coach = opponents.coach(document);
		boolean home = "home".equals(member.role);
		Game game = state.getGame();
		Team team = home ? game.getTeamHome() : game.getTeamAway();
		TurnData turn = home ? game.getTurnDataHome() : game.getTurnDataAway();
		JsonValue movement = JsonValue.NULL;
		Player<?> mover = game.getActingPlayer().getPlayer();
		if (mover != null && team.hasPlayer(mover)
			&& FieldCoordinateBounds.FIELD.isInBounds(game.getFieldModel().getPlayerCoordinate(mover))
			&& !mover.hasSkillProperty(NamedProperties.movesRandomly))
			movement = movementRules.budget();
		String key = Math.max(1, game.getHalf()) + ":" + drive + ":" + turn.getTurnNr();
		return new JsonObject().add("opponentId", coach.opponentId).add("policyVersion", coach.policyVersion)
			.add("seed", coach.seed).add("policyState", computerPolicy == null ? JsonValue.NULL : computerPolicy.policyState())
			.add("progress", computerPolicy == null ? new JsonObject().add("turnKey", key).add("stalledTurns", 0) : computerPolicy.progress())
			.add("attackDirection", home ? 1 : -1).add("movement", movement);
	}

	private JsonObject compactNative() {
		JsonObject snapshot = nativeStateJson().add("continuation", state.continuationJson());
		return new RecoveryNativeJson().normalize(snapshot);
	}

	private JsonObject nativeStateJson() {
		JsonObject snapshot = state.toJsonValue(false, 0);
		// Native initFrom maps absent distance to zero. Before kickoff execution this value
		// is always overwritten by the scatter roll; normalize only this versioned boundary.
		for (JsonValue step : snapshot.get("stepStack").asObject().get("steps").asArray()) normalizeRecoveryStep(step.asObject());
		if (snapshot.get("currentStep") != null) normalizeRecoveryStep(snapshot.get("currentStep").asObject());
		return snapshot;
	}

	private void normalizeRecoveryStep(JsonObject step) {
		if ("kickoffScatterRoll".equals(step.getString("stepId", null)) && step.get("scatterDistance") == null) step.add("scatterDistance", 0);
	}

	private JsonValue ordered(JsonValue value) {
		if (value.isObject()) {
			JsonObject result = new JsonObject();
			value.asObject().names().stream().sorted().forEach(name -> result.add(name, ordered(value.asObject().get(name))));
			return result;
		}
		if (value.isArray()) {
			JsonArray result = new JsonArray(); for (JsonValue item : value.asArray()) result.add(ordered(item)); return result;
		}
		return value;
	}

	private void exactRecovery(JsonObject object, String... names) {
		if (object.size() != names.length || !new java.util.HashSet<>(object.names()).equals(new java.util.HashSet<>(java.util.Arrays.asList(names))))
			throw new IllegalArgumentException("Unsupported recovery shape");
	}

	private void initializeTeam(Team team, String owner, String name) {
		team.setCoach(owner); team.setName(name);
		for (Player<?> player : team.getPlayers()) {
			state.getGame().getFieldModel().setPlayerState(player, new PlayerState(PlayerState.RESERVE));
			UtilBox.putPlayerIntoBox(state.getGame(), player);
		}
	}

	public boolean isFailed() {
		requireAvailable();
		return failed;
	}
	String checkpointOwner() { return document.home.owner; }

	/** Called while staging a new r4.1 checkpoint, before activation is acknowledged. */
	public void startSaveResumeRetention(long now) {
		requireAvailable();
		if (!saveResume) throw new IllegalStateException("Save/resume is unavailable for this checkpoint runtime");
		saveResumeState = new SaveResumeState(now);
		refreshHumanDecisionClock(false, now);
	}

	public boolean usesSaveResume() {
		requireAvailable();
		return saveResume;
	}

	/** Expiry is durable and fail-closed; it is never a background deletion or an inferred consent. */
	public boolean abandonIfInactive(long now) {
		requireAvailable();
		if (!abandonmentDue(now)) return false;
		saveResumeState.abandoned = true;
		saveResumeState.proposal = null;
		saveResumeState.humanDecisionSince = -1L;
		return true;
	}

	boolean abandonmentDue(long now) {
		return !isAbandoned() && expired(now);
	}

	boolean expired(long now) {
		return saveResume && !isComplete() && !failed && saveResumeState.expired(isComputerMatch(), now, reactionDeadline());
	}

	private long reactionDeadline() {
		return reactiveDecision.pending() ? reactiveDecision.expiresAt() : -1L;
	}

	boolean isAbandoned() { return saveResume && saveResumeState.abandoned; }

	boolean isComputerMatch() {
		requireAvailable();
		return computerMember != null;
	}

	long computerWorkUntil() { return saveResume ? saveResumeState.computerWorkUntil() : Long.MAX_VALUE; }

	/** A native action invalidates pending consent. Only a human action extends retention. */
	public void recordPlayerActivity(String role, long now) {
		requireAvailable();
		if (!saveResume || saveResumeState.abandoned) return;
		saveResumeState.proposal = null;
		if (!saveResumeState.suspended()) refreshHumanActivity(role, now);
		refreshHumanDecisionClock(!computerMemberIs(role), now);
	}

	long humanDecisionSince() { return saveResumeState == null ? -1 : saveResumeState.humanDecisionSince; }

	boolean initializeHumanDecisionClock(long now) {
		if (!saveResume || computerMember == null) return false;
		long previous = saveResumeState.humanDecisionSince;
		refreshHumanDecisionClock(false, now);
		return previous != saveResumeState.humanDecisionSince;
	}

	boolean needsHumanDecisionClockUpdate() {
		return saveResume && computerMember != null && tracksHumanDecision() != (saveResumeState.humanDecisionSince >= 0);
	}

	private boolean tracksHumanDecision() {
		return !isComplete() && !failed && !saveResumeState.abandoned
			&& (!saveResumeState.suspended() || saveResumeState.proposal != null) && humanOwesDecision();
	}

	private void refreshHumanDecisionClock(boolean humanAction, long now) {
		if (!saveResume || computerMember == null) return;
		if (!tracksHumanDecision()) {
			saveResumeState.humanDecisionSince = -1L;
		} else if (humanAction || saveResumeState.humanDecisionSince < 0) {
			saveResumeState.humanDecisionSince = now;
		}
	}

	private boolean humanOwesDecision() {
		Proposal proposal = saveResumeState.proposal;
		if (proposal != null) return computerMember.role.equals(proposal.proposer);
		String decidingRole = reactiveDecision.pending() ? reactiveDecision.actor() : actor();
		return !computerMember.role.equals(decidingRole);
	}

	boolean saveResumeProposalDue(long now) {
		requireAvailable();
		return saveResume && saveResumeState.proposal != null && now >= saveResumeState.proposal.expiresAt;
	}

	/** An expired proposal must not be shown again when a saved match is loaded. */
	public boolean expireSaveResumeProposal(long now) {
		requireAvailable();
		if (saveResumeProposalDue(now)) {
			long expiredAt = saveResumeState.proposal.expiresAt;
			if (isComputerMatch() && (saveResumeState.inactive(true, expiredAt)
				|| reactiveDecisionDue(now) && reactiveDecision.expiresAt() < expiredAt)) return false;
			saveResumeState.proposal = null;
			refreshHumanDecisionClock(false, expiredAt);
			return true;
		}
		return false;
	}

	/** The save protocol performs no engine command and consumes no dice. */
	public JsonObject saveResume(String role, JsonObject request, long now) {
		requireCommittedCompactState();
		if (!saveResume) throw new MatchService.Failure("SAVE_RESUME_UNAVAILABLE");
		String id = request.getString("requestId", null);
		if (failed) throw new MatchService.Failure("SESSION_UNAVAILABLE");
		if (isComplete()) throw new MatchService.Failure("MATCH_COMPLETED");
		if (saveResumeState.abandoned) throw new MatchService.Failure("MATCH_ABANDONED");
		String operation = request.getString("operation", null);
		expireSaveResumeProposal(now);
		if (request.get("expectedRevision").asInt() != revision) throw new MatchService.Failure("STALE_REVISION");
		if ("saveRequest".equals(operation)) {
			if (saveResumeState.suspended()) throw new MatchService.Failure("MATCH_SUSPENDED");
			requestProposal(role, id, "SAVE", now);
		} else if ("resumeRequest".equals(operation)) {
			if (!saveResumeState.suspended()) throw new MatchService.Failure("MATCH_NOT_SUSPENDED");
			requestProposal(role, id, "RESUME", now);
		} else if ("saveAccept".equals(operation) || "resumeAccept".equals(operation)) {
			Proposal proposal = requiredProposal(request, role, operation.startsWith("save") ? "SAVE" : "RESUME");
			if ("SAVE".equals(proposal.intent)) saveResumeState.suspendedAt = now;
			else rebaseClock(now);
			saveResumeState.proposal = null;
			refreshHumanActivity(role, now);
		} else if ("saveReject".equals(operation) || "resumeReject".equals(operation)) {
			requiredProposal(request, role, operation.startsWith("save") ? "SAVE" : "RESUME", false);
			saveResumeState.proposal = null;
			refreshHumanActivity(role, now);
		} else if ("saveCancel".equals(operation) || "resumeCancel".equals(operation)) {
			Proposal proposal = requiredProposal(request, role, operation.startsWith("save") ? "SAVE" : "RESUME", true);
			if (!role.equals(proposal.proposer)) throw new MatchService.Failure("SAVE_PROPOSAL_OWNER");
			saveResumeState.proposal = null;
			refreshHumanActivity(role, now);
		} else throw new MatchService.Failure("INVALID_REQUEST");
		refreshHumanDecisionClock(!computerMemberIs(role), now);
		return reply(id, "ACCEPTED", false, role);
	}

	private void refreshHumanActivity(String role, long now) {
		if (!computerMemberIs(role)) saveResumeState.lastPlayerActivityAt = now;
	}

	boolean computerMemberIs(String role) { return computerMember != null && computerMember.role.equals(role); }

	private void requestProposal(String role, String requestId, String intent, long now) {
		if (saveResumeState.proposal != null) throw new MatchService.Failure("SAVE_PROPOSAL_PENDING");
		String proposalId = java.util.UUID.nameUUIDFromBytes((matchId + "\n" + role + "\n" + requestId + "\n" + intent)
			.getBytes(StandardCharsets.UTF_8)).toString();
		saveResumeState.proposal = new Proposal(proposalId, intent, role, revision, now, now + SaveResumeState.PROPOSAL_MILLIS);
		refreshHumanActivity(role, now);
	}

	private Proposal requiredProposal(JsonObject request, String role, String intent) { return requiredProposal(request, role, intent, false); }

	private Proposal requiredProposal(JsonObject request, String role, String intent, boolean proposerRequired) {
		Proposal proposal = saveResumeState.proposal;
		if (proposal == null) throw new MatchService.Failure("SAVE_PROPOSAL_MISSING");
		if (!intent.equals(proposal.intent) || !proposal.id.equals(request.getString("proposalId", null)))
			throw new MatchService.Failure("SAVE_PROPOSAL_MISMATCH");
		if (proposal.revision != revision) throw new MatchService.Failure("STALE_REVISION");
		if (proposerRequired != role.equals(proposal.proposer)) throw new MatchService.Failure("SAVE_PROPOSAL_OWNER");
		return proposal;
	}

	private void rebaseClock(long now) {
		long paused = Math.max(0L, now - saveResumeState.suspendedAt);
		long started = state.getTurnTimeStarted();
		if (started > 0) state.setTurnTimeStarted(started > Long.MAX_VALUE - paused ? Long.MAX_VALUE : started + paused);
		saveResumeState.suspendedAt = -1L;
	}

	/** Add live status to a wire projection only; replay snapshots retain their frozen schema. */
	public JsonObject decorateSaveResume(JsonObject response) {
		if (response.get("state") != null && !response.get("state").isNull())
			decorateSaveResumeState(response.get("state").asObject());
		return response;
	}

	/** Public live decorations only; coach threat guidance never enters frozen snapshots. */
	public JsonObject decorateSaveResumeState(JsonObject state) {
		requireAvailable();
		String caller = state.getString("callerRole", null);
		if (saveResume) {
			JsonObject saveStatus = saveResumeState.publicJson();
			if ("spectator".equals(caller)) saveStatus.remove("proposalId");
			state.add("saveResume", saveStatus);
		}
		state.add("clock", clockProjection());
		JsonObject reaction = reactiveDecision.publicJson(System.currentTimeMillis());
		if (reaction != null && state.getInt("revision", -1) == revision) {
			if (!reaction.getString("actor", "").equals(caller)) reaction.remove("id");
			state.add("reaction", reaction);
		}
		if (state.getInt("projectionVersion", -1) == 4 && state.getInt("revision", -1) == revision
			&& "PLAY".equals(state.getString("phase", null))
			&& state.getString("actor", "").equals(state.getString("callerRole", null))
			&& (!saveResume || !saveResumeState.suspended() && !saveResumeState.abandoned)) {
			JsonObject threats = new ThreatPresentation().project(this.state, state.getString("callerRole", null), kickoffSelection);
			if (threats != null) state.add("threats", threats);
		}
		return state;
	}

	/** The compact store supplies the generation of the write that owns this status. */
	String format4Status(long generation, long sampledAt) {
		requireAvailable();
		JsonObject save = saveResume ? saveResumeState.publicJson().remove("proposalId") : null;
		boolean paused = saveResume && (saveResumeState.suspended() || saveResumeState.abandoned);
		JsonObject clock = clockProjection(sampledAt);
		clock.add("running", !paused && !clock.get("activeRole").isNull());
		JsonObject reaction = reactiveDecision.publicJson(sampledAt);
		if (reaction != null) {
			reaction.remove("id").remove("serverNow").add("running", !paused);
			if (saveResume && saveResumeState.suspended()) {
				long remaining = Math.max(0L, reaction.getLong("expiresAt", 0L) - saveResumeState.suspendedAt);
				reaction.set("expiresAt", Math.addExact(sampledAt, remaining));
			}
		}
		JsonObject status = new JsonObject().add("formatVersion", 4).add("matchId", matchId)
			.add("revision", revision).add("generation", generation).add("sampledAt", sampledAt)
			.add("saveResume", save == null ? JsonValue.NULL : save).add("clock", clock)
			.add("reaction", reaction == null ? JsonValue.NULL : reaction);
		Format4Json codec = new Format4Json();
		return codec.encode(codec.validateStatus(status));
	}

	private JsonObject clockProjection() { return clockProjection(System.currentTimeMillis()); }

	private JsonObject clockProjection(long sampledAt) {
		Game game = state.getGame();
		long started = state.getTurnTimeStarted();
		boolean running = !isComplete() && started > 0 && (game.isTurnTimeEnabled() || reactiveDecision.pending());
		long now = saveResume && saveResumeState.suspended() ? saveResumeState.suspendedAt : sampledAt;
		long elapsed = running ? Math.max(0L, now - started) : Math.max(0L, game.getTurnTime());
		long excess = Math.max(0L, elapsed - TURN_ALLOWANCE_MS);
		boolean home = clockOwnerHome(homeTurnEndingBeforeStarOfTheShow());
		return new JsonObject().add("activeRole", running ? JsonValue.valueOf(home ? "home" : "away") : JsonValue.NULL)
			.add("turnElapsedMs", running ? elapsed : 0L)
			.add("homeReserveMs", Math.max(0L, RESERVE_ALLOWANCE_MS - homeReserveUsedMs - (home ? excess : 0L)))
			.add("awayReserveMs", Math.max(0L, RESERVE_ALLOWANCE_MS - awayReserveUsedMs - (!home ? excess : 0L)));
	}

	public JsonObject apply(String role, JsonObject request) {
		return apply(role, request, System.currentTimeMillis());
	}

	JsonObject apply(String role, JsonObject request, long decisionTime) {
		return apply(role, request, decisionTime, () -> { }).reply();
	}

	record Applied(JsonObject reply, boolean staged) { }

	/** Admit a write only after validating the visible offer, before any durable mutation. */
	Applied apply(String role, JsonObject request, long decisionTime, Runnable admitWrite) {
		return validate(() -> applyDecision(role, request, decisionTime, admitWrite));
	}

	private <T> T validate(Supplier<T> operation) {
		try {
			return operation.get();
		} catch (DecisionRejected rejected) {
			throw new MatchService.Failure(rejected.code);
		}
	}

	private Applied applyDecision(String role, JsonObject request, long decisionTime, Runnable admitWrite) {
		requireCommittedCompactState();
		if (!expiringReaction) {
			// An expired compact reaction has its own revision and must be written before new coach input.
			if (reactiveDecisionDue(decisionTime)) throw new MatchService.Failure("STALE_REVISION");
		}
		String id = request.getString("requestId", null);
		String key = role + "\n" + id;
		String fingerprint = canonical(request);
		if (staging.duplicate(key, fingerprint)) return new Applied(reply(id, "ACCEPTED", true, role), true);
		if (failed) throw new MatchService.Failure("SESSION_UNAVAILABLE");
		if (isComplete()) throw new MatchService.Failure("MATCH_COMPLETED");
		if (saveResume && saveResumeState.abandoned) throw new MatchService.Failure("MATCH_ABANDONED");
		if (saveResume && saveResumeState.suspended()) throw new MatchService.Failure("MATCH_SUSPENDED");
		if (request.get("expectedRevision").asInt() != revision) throw new MatchService.Failure("STALE_REVISION");
		String operation = request.getString("operation", null);
		String oldActor = actor();
		if (!"concede".equals(operation) && !role.equals(oldActor))
			throw new MatchService.Failure("WRONG_ACTOR");
		var procedure = staging.current();
		Action offered = "action".equals(operation) ? offeredAction(role, request) : null;
		var change = procedure == null ? null : procedure.classify(operation, offered);
		if (change instanceof StagingRules.Adjustment adjustment) {
			staging.stage(procedure, adjustment, offered, role, request, key, fingerprint);
			return new Applied(reply(id, "ACCEPTED", false, role), true);
		}
		admitWrite.run();
		var ending = (StagingRules.Ending) change;
		if (ending == null && role.equals(oldActor) && staging.sequence() > 0)
			throw new MatchService.Failure("INVALID_OPTION");
		// An explicit group supersedes the toggles. The rules session validates the entire replacement.
		if (request.get("playerIds") != null && (ending == null || ending.outcome() != StagingRules.Outcome.CONFIRM_SELECTION))
			throw new MatchService.Failure("INVALID_OPTION");
		if ("place".equals(operation) || "formation".equals(operation)) throw new MatchService.Failure("WRONG_PHASE");
		if (ending != null && ending.outcome() != StagingRules.Outcome.DISCARD && request.get("playerIds") == null) {
			JsonArray errors = staging.errors(procedure);
			if (!errors.isEmpty()) return new Applied(reply(id, "ILLEGAL_SETUP", false, role, errors), false);
		}
		DecisionRules.Dispatch dispatch;
		JsonObject committedBlitz = null;
		Game game = state.getGame();
		MatchPresentation.Rolls rollPresentation = presenters.rolls().apply(state);
		AcceptedActionPresentation narrative = new AcceptedActionPresentation();
		JsonObject logPresentation = new JsonObject().add("version", 1).add("action", JsonValue.NULL).add("movement", JsonValue.NULL);
		JsonObject acceptedDecision = JsonObject.readFrom(request.toString()).add("logPresentation", logPresentation);
		acceptedDecision.remove("computerDecision"); // Keep private plans out of public transcripts; fingerprint retains them.
		JsonObject movement = unfinishedMovement;
		var pending = movementRules.pending();
		if (movement == null && pending != null)
			movement = narrative.movement(pending.declaredRevision(), pending.playerId(), pending.origin());
		if ("concede".equals(operation)) {
			dispatch = null;
		} else if ("route".equals(operation)) {
			JsonObject preview = routePreview(role, revision, request.get("waypoints").asArray());
			if (!preview.getString("playerId", "").equals(request.getString("playerId", "")))
				throw new MatchService.Failure("WRONG_PLAYER");
			dispatch = decisions.followRoute(role, revision, preview);
			var move = movementRules.pending();
			movement = narrative.movement(revision, move.playerId(), move.origin());
		} else if ("movement".equals(operation)) {
			String kind = request.getString("kind", null);
			String playerId = request.getString("playerId", null);
			JsonObject plan = movementPreview(role, revision, playerId, kind, nullableString(request, "targetPlayerId"),
				request.get("targetSquare") == null ? null : request.get("targetSquare").asObject(), request.get("waypoints").asArray());
			if (plan.get("blockHighlight") != null) committedBlitz = plan.get("blockHighlight").asObject();
			dispatch = decisions.declareMovement(role, revision, plan, this::actions);
			var move = movementRules.pending();
			movement = narrative.movement(revision, move.playerId(), move.origin());
			if (dispatch.action() != null) logPresentation.set("action", narrative.action(game, dispatch.action()));
		} else if ("action".equals(operation)) {
			Action selected = offered;
			JsonObject acceptedAction = narrative.action(game, selected);
			narrative.addRerollSource(acceptedAction, selected.command);
			logPresentation.set("action", acceptedAction);
			if ("move".equals(selected.kind) || "jump".equals(selected.kind)) {
				String movingId = game.getActingPlayer().getPlayerId();
				movement = narrative.movement(revision, movingId, game.getFieldModel().getPlayerCoordinate(game.getPlayerById(movingId)));
			}
			// The projected offer already carries the toggled group in native order.
			List<String> chosen = request.get("playerIds") == null ? null
				: request.get("playerIds").asArray().values().stream().map(JsonValue::asString).toList();
			var selection = decisions.validate(selected, chosen);
			dispatch = selection.dispatch();
			if (selection.togglePlayer() != null) {
				KickoffAdjustmentBudget budget = new KickoffBudgetLookup().find(state);
				if (budget == null || budget.kickoffAdjustmentsExhausted()) throw new MatchService.Failure("INVALID_OPTION");
				budget.recordSelectionAdjustment();
				String player = selection.togglePlayer();
				if (!kickoffSelection.remove(player)) kickoffSelection.add(player);
				revision++;
				endRunawayPeriod(decisionTime);
				captureMatchRecord(DecisionLimit.SELECTION, role, acceptedDecision, rollPresentation);
				return new Applied(reply(id, "ACCEPTED", false, role), false);
			}
		} else if ("choice".equals(operation)) {
			if (!promptId().equals(request.getString("promptId", null))) throw new MatchService.Failure("PROMPT_MISMATCH");
			dispatch = decisions.choose(request.getString("optionId", null));
		} else if ("confirm".equals(operation)) {
			dispatch = decisions.confirmSetup();
		} else throw new MatchService.Failure("INVALID_REQUEST");
		ClientCommand command = dispatch == null ? null : dispatch.command();
		int oldHalf = game.getHalf();
		int oldHomeTurn = game.getTurnDataHome().getTurnNr(), oldAwayTurn = game.getTurnDataAway().getTurnNr();
		long oldTurnStarted = state.getTurnTimeStarted();
		boolean oldHomePlaying = game.isHomePlaying();
		var turnEnd = decisions.turnEnd();
		Boolean pendingTouchdownEndingHome = turnEnd.endingHome();
		boolean finishingHalfAfterTouchdown = turnEnd.finishingHalf();
		boolean normalHomePlaying = clockOwnerHome(pendingTouchdownEndingHome);
		long oldElapsed = oldTurnStarted > 0 ? Math.max(0L, System.currentTimeMillis() - oldTurnStarted) : game.getTurnTime();
		int oldScore = homeScore() + awayScore();
		boolean wasSetup = decisions.setup().pending();
		try {
			staging.finish(procedure, ending);
			// No legacy socket is registered for these private engine IDs. Authorization above is persisted-role based.
			blockPresentation.prepare(state, command);
			announcements.prepare(game, command);
			if (committedBlitz != null) blockPresentation.plan(committedBlitz);
			if ("concede".equals(operation)) {
				kickoffSelection.clear();
				decisions.concede(role);
			} else {
				dispatch.execute(this::actions);
			}
			blockPresentation.finishCommand(state, movementRules.pending() != null);
			if (oldTurnStarted > 0 && !game.isTurnTimeEnabled() && game.getFinished() == null)
				game.setTurnTime(Math.max(0L, System.currentTimeMillis() - oldTurnStarted));
			boolean awaitingStarOfTheShow = homeTurnEndingBeforeStarOfTheShow() != null;
			boolean resolvedStarOfTheShow = pendingTouchdownEndingHome != null && !awaitingStarOfTheShow
				&& dispatch != null && dispatch.answersTurnEnd();
			boolean turnCounterChanged = oldHalf != game.getHalf() || oldHomeTurn != game.getTurnDataHome().getTurnNr()
				|| oldAwayTurn != game.getTurnDataAway().getTurnNr();
			// Defer the off-turn counter adjustment's reserve charge until the Star of the Show response.
			if (!awaitingStarOfTheShow
				&& (turnCounterChanged || resolvedStarOfTheShow && pendingTouchdownEndingHome != oldHomePlaying)) {
				long excess = Math.min(RESERVE_ALLOWANCE_MS, Math.max(0L, oldElapsed - TURN_ALLOWANCE_MS));
				if (normalHomePlaying) homeReserveUsedMs = Math.min(RESERVE_ALLOWANCE_MS, homeReserveUsedMs + excess);
				else awayReserveUsedMs = Math.min(RESERVE_ALLOWANCE_MS, awayReserveUsedMs + excess);
			}
			confirmedKickoff = decisions.kickoffConfirmation(command, role, confirmedKickoff);
			kickoffSelection.clear();
			assertSupported();
			revision++;
			refreshReaction(decisionTime);
			boolean newHalf = oldHalf > 0 && game.getHalf() != oldHalf;
			boolean touchdown = homeScore() + awayScore() != oldScore;
			// A scoring update can pause for Star of the Show before the drive transition.
			boolean startsNextDrive = (newHalf || touchdown || resolvedStarOfTheShow) && !awaitingStarOfTheShow;
			// A touchdown that entered cleanup in an earlier decision already advanced the drive.
			if (!isComplete() && startsNextDrive && !(newHalf && finishingHalfAfterTouchdown)) drive++;
			if (defaultSetup && decisions.setup().pending() && (!wasSetup || !oldActor.equals(actor())))
				deployDefaultSetup();
			JsonObject progress = narrative.finishMovement(game, movement, movementRules.pending() != null);
			logPresentation.set("movement", progress == null ? JsonValue.NULL : progress);
			if (!isComplete() && !startsNextDrive && !touchdown) endRunawayPeriod(decisionTime);
			captureMatchRecord(isComplete() ? "FULL_TIME" : newHalf ? "HALFTIME" : touchdown ? "TOUCHDOWN" : DecisionLimit.ACTION, role, acceptedDecision, rollPresentation);
			return new Applied(reply(id, "ACCEPTED", false, role), false);
		} catch (RuntimeException failure) {
			failed = true;
			MatchService.Failure unavailable = new MatchService.Failure("SESSION_UNAVAILABLE");
			unavailable.initCause(failure);
			throw unavailable;
		}
	}

	boolean usesStagedPlacements() { return staging != null; }

	boolean isStagedRequest(JsonObject request) {
		if (staging == null) return false;
		if (staging.sequence() > 0 && staging.accepted(canonical(request))) return true;
		return staging.isStagedRequest(request, revision, this::liveActions);
	}

	JsonObject stagedPlacement() { return staging.message(matchId, revision); }

	private Action offeredAction(String role, JsonObject request) {
		String id = request.getString("actionId", null);
		List<Action> available = staging.project(this::liveActions);
		String prefix = revision + ":";
		if (id == null || !id.startsWith(prefix)) throw new MatchService.Failure("INVALID_OPTION");
		Action option = decisions.select(available, id.substring(prefix.length()));
		if (!role.equals(option.role)) throw new MatchService.Failure("WRONG_ACTOR");
		return option;
	}

	JsonObject forceConfirmStage(long now) {
		if (staging == null) throw new MatchService.Failure("WRONG_PHASE");
		String role = actor();
		return apply(role, staging.forcedConfirmation(role, revision, this::liveActions), now);
	}

	private List<TeamFormations.Formation> savedFormations() {
		FrozenTeam frozen = "home".equals(actor()) ? document.home.team : document.away.team;
		return new SavedFormationDeployment(decisions.setup()).savedFormations(state, frozen);
	}

	private void deployDefaultSetup() {
		staging.deployDefault(actor(), false);
	}

	public JsonObject reply(String requestId, String code, boolean duplicate, String role) {
		return reply(requestId, code, duplicate, role, null);
	}

	private JsonObject reply(String requestId, String code, boolean duplicate, String role, JsonArray setupErrors) {
		try (var ignored = WorkerTask.timing().span(WorkerTiming.Phase.COACH_OFFER); var measurement = WorkerTask.timing().soakProjection()) {
			JsonObject response = new SetupStateReply().create(requestId, failed ? "SESSION_UNAVAILABLE" : code,
				!failed && duplicate, failed ? JsonValue.NULL : liveView(role));
			if (!failed && "ILLEGAL_SETUP".equals(code) && setupErrors != null) response.add("setupErrors", setupErrors);
			return response;
		}
	}

	/** The same public game state as a player, with no player seat assigned. */
	public JsonObject spectatorView() {
		if (failed) throw new MatchService.Failure("SESSION_UNAVAILABLE");
		return liveView("spectator");
	}

	/** Small read-only scoreboard for browse; avoids building the full player and action view. */
	public JsonObject browseSummary() {
		requireAvailable();
		if (failed) throw new MatchService.Failure("SESSION_UNAVAILABLE");
		Game game = state.getGame();
		return new JsonObject().add("phase", browsePhase())
			.add("half", Math.max(1, Math.min(2, game.getHalf())))
			.add("turn", game.getTurnData().getTurnNr())
			.add("homeScore", homeScore()).add("awayScore", awayScore());
	}

	private CompactCoachTranscript compactTranscript() {
		if (compactTranscript == null) compactTranscript = new CompactCoachTranscript(document, presenters.splash());
		return compactTranscript;
	}

	private void rememberCompactRecord(String record) {
		compactRecordFitsLive = record.length() <= 256 * 1024;
		if (revision == 0) return;
		if (compactRecordFitsLive) {
			try {
				catchupTail.append(projectCompactChange(JsonObject.readFrom(record)));
				return;
			} catch (RuntimeException unavailable) {
				// A projection failure cannot unwind a committed decision.
			}
		}
		catchupTail.discardThrough(revision);
	}

	boolean canPublishCompactRecord(int requestedRevision) {
		return !failed && compactRecordFitsLive && revision == requestedRevision;
	}

	CoachChange cachedCompactChange(int requestedRevision) {
		String frame = catchupTail.latestFrame(requestedRevision);
		return frame == null ? null : new CoachChange(frame, compactTranscript().board(committedFormat4.view()));
	}

	CoachChange projectCompactChange(JsonObject record) {
		return compactTranscript().change(record, committedFormat4.view());
	}

	MatchRowSummary rowSummary() {
		String currentActor = actor();
		String promptActor = decisions.prompt() != null ? currentActor : null;
		return new MatchRowSummary(matchId, revision, failed ? new JsonObject() : browseSummary(),
			computerMember == null ? null : computerMember.role, currentActor, promptActor, isComplete(), failed,
			saveResume ? new SaveResumeState(saveResumeState.summaryJson()) : null, reactionDeadline());
	}

	JsonObject resumeSummary(long now) {
		JsonObject summary = browseSummary();
		if (saveResume && !isComplete()) saveResumeState.addResumeDetails(summary, isComputerMatch(), now, reactionDeadline());
		return summary;
	}

	private String browsePhase() {
		return isComplete() ? "FULL_TIME" : step() == StepId.KICKOFF ? "READY_FOR_KICKOFF"
			: step() == StepId.SETUP ? "SETUP" : step() == StepId.COIN_CHOICE || step() == StepId.RECEIVE_CHOICE ? "PRE_MATCH" : "PLAY";
	}

	private JsonObject liveView(String role) {
		if (staging == null || staging.sequence() == 0) return view(role);
		return staging.project(() -> {
			JsonObject view = view(role, true).add("stageSeq", staging.sequence());
			if (staging.setupExhausted()) {
				view.add("setupAdjustmentsExhausted", true);
				view.remove("savedFormations");
			}
			return view;
		});
	}

	private JsonObject view(String role) { return view(role, false); }

	private JsonObject view(String role, boolean live) {
		return view(role, live, () -> captureNativeOutcomes(null).modelSyncs, !"spectator".equals(role));
	}

	private int passingRevision = -1;
	private JsonObject passingGuidance;

	private JsonObject passingGuidance() {
		if (passingRevision != revision) {
			passingGuidance = new PassingProjection().project(state.getGame());
			passingRevision = revision;
		}
		return passingGuidance;
	}

	private JsonObject view(String role, boolean live, Supplier<List<JsonObject>> pendingOutcomes,
		boolean coachOffer) {
		requireAvailable();
		var decision = decisions.pending();
		KickoffAdjustmentBudget budget = new KickoffBudgetLookup().find(state);
		JsonObject passing = "PLAY".equals(browsePhase()) ? passingGuidance() : null;
		String viewActor = decision.actor();
		JsonObject view = publicBoard(live, pendingOutcomes, budget, passing, viewActor);
		view.add("phaseCursor", phases.cursor());
		view.add("decisionKind", decision.kind());
		view.add("callerRole", role).add("actions", new JsonArray()).add("prompt", JsonValue.NULL);
		if (coachOffer && role.equals(viewActor))
			addOffer(view, role, actions(budget, live));
		return view;
	}

	private JsonObject publicBoard(boolean live, Supplier<List<JsonObject>> pendingOutcomes, KickoffAdjustmentBudget budget,
		JsonObject passing, String viewActor) {
		Game game = state.getGame();
		JsonArray players = new JsonArray();
		LimitedActionProjection limitedActions = new LimitedActionProjection();
		NegativeConditionProjection conditions = new NegativeConditionProjection();
		var markers = presenters.markers().apply(game.getRules().getSkillFactory());
		for (Team team : new Team[] { game.getTeamHome(), game.getTeamAway() }) {
			for (Player<?> player : team.getPlayers()) {
				FrozenTeam frozen = team == game.getTeamHome() ? document.home.team : document.away.team;
				FieldCoordinate at = game.getFieldModel().getPlayerCoordinate(player);
				boolean onPitch = FieldCoordinateBounds.FIELD.isInBounds(at);
				PlayerState playerState = game.getFieldModel().getPlayerState(player);
				JsonArray skills = new JsonArray();
				List<String> skillNames = new ArrayList<>();
				for (Skill skill : player.getSkillsIncludingTemporaryOnes()) skillNames.add(skill.getName());
				Collections.sort(skillNames);
				for (String skillName : skillNames) skills.add(skillName);
				JsonObject projected = new JsonObject().add("id", player.getId()).add("name", player.getName())
					.add("slot", rosterSlot(frozen, player)).add("art", artIdentity(frozen, player))
					.add("number", player.getNr()).add("position", positionName(player))
					.add("ma", player.getMovementWithModifiers(game)).add("st", player.getStrengthWithModifiers(game))
					.add("ag", player.getAgilityWithModifiers(game)).add("pa", player.getPassingWithModifiers(game))
					.add("av", player.getArmourWithModifiers(game)).add("skills", skills)
					.add("skillMarkers", markers.project(player))
					.add("conditions", conditions.project(game, player))
					.add("offPitch", offPitch(playerState, onPitch))
					.add("role", team == game.getTeamHome() ? "home" : "away")
					.add("state", playerState.getDescription()).add("status", playerStatus(playerState))
					.add("x", onPitch ? JsonValue.valueOf(at.getX()) : JsonValue.NULL)
					.add("y", onPitch ? JsonValue.valueOf(at.getY()) : JsonValue.NULL);
				FrozenTeam.Player source = frozenPlayer(frozen, player);
				if (source != null && !source.race.isEmpty() && !source.role.isEmpty())
					projected.add("positionRace", source.race).add("positionRole", source.role);
				String limitedAction = limitedActions.kind((team == game.getTeamHome()
					? game.getTurnDataHome() : game.getTurnDataAway()).getLimitedAction(player.getId()));
				if (onPitch && "PLAY".equals(browsePhase()) && limitedAction != null)
					projected.add("limitedAction", limitedAction);
				players.add(projected);
			}
		}
        FieldCoordinate ball = new KickoffBallPresentation().coordinate(state);
        DialogKickSkillParameter kickChoice = game.getDialogParameter() instanceof DialogKickSkillParameter
            ? (DialogKickSkillParameter) game.getDialogParameter() : null;
        JsonObject period = periodView(budget, live);
        JsonObject projected = new JsonObject().add("projectionVersion", 4).add("half", period.get("half")).add("drive", period.get("drive"))
            .add("homeScore", homeScore()).add("awayScore", awayScore())
            .add("homeTurn", period.get("homeTurn")).add("awayTurn", period.get("awayTurn"))
            .add("turn", game.getTurnData().getTurnNr()).add("turnMode", game.getTurnMode().name())
            .add("activePlayerId", game.getActingPlayer().getPlayerId())
            .add("ball", FieldCoordinateBounds.FIELD.isInBounds(ball) ? new JsonObject().add("x", ball.getX()).add("y", ball.getY()) : JsonValue.NULL)
            .add("matchId", matchId).add("revision", revision)
			.add("phase", period.get("phase"))
			.add("actor", viewActor).add("players", players)
			.add("weather", game.getFieldModel().getWeather().name())
			.add("homeRerolls", game.getTurnDataHome().getReRolls()).add("awayRerolls", game.getTurnDataAway().getReRolls())
			.add("homeTeamName", game.getTeamHome().getName()).add("awayTeamName", game.getTeamAway().getName())
			.add("homeTeamArt", new MatchTeamArt().project(document.home.team))
			.add("awayTeamArt", new MatchTeamArt().project(document.away.team))
			.add("homeResources", resources(game.getTeamHome(), game.getTurnDataHome()))
			.add("awayResources", resources(game.getTeamAway(), game.getTurnDataAway()));
		if (game.getActingPlayer().getPlayer() != null && game.getActingPlayer().getPlayerAction() != null)
            projected.add("activePlayerAction", new DeclaredAction().action(game).getName());
		projected.add("ballState", new BallPresentation().project(game));
        if (kickChoice != null) {
            FieldCoordinate alternate = kickChoice.getBallCoordinateWithKick();
            FieldCoordinate deviation = kickChoice.getBallCoordinate();
            projected.add("kickPreview", new JsonObject()
                .add("deviation", new JsonObject().add("x", deviation.getX()).add("y", deviation.getY()))
                .add("withKick", new JsonObject().add("x", alternate.getX()).add("y", alternate.getY())));
        }
		if (passing != null) projected.add("passing", passing);
		if ("PLAY".equals(projected.getString("phase", null))) {
			JsonValue context = blockPresentation.json();
			if (!context.isNull()) projected.add("blockContext", context);
		}
        JsonValue kickoff = period.get("kickoff");
		if (kickoff != null && "PLAY".equals(projected.getString("phase", null))) projected.add("kickoff", kickoff);
		JsonObject tracker = driveTracker.project(state, drive, browsePhase(), pendingOutcomes);
		if (tracker != null) projected.add("driveTracker", tracker);
		return projected;
	}

	private void addOffer(JsonObject projected, String role, List<Action> available) {
		Game game = state.getGame();
		String viewActor = projected.getString("actor", null);
		boolean eligibleCoach = role.equals(viewActor);
		JsonValue prompt = JsonValue.NULL;
		var choice = decisions.prompt();
		if (choice != null) {
			var options = new JsonArray();
			choice.options().forEach(options::add);
			prompt = new JsonObject().add("id", promptId()).add("actor", viewActor).add("kind", choice.kind())
				.add("options", options);
		}
		JsonArray legal = new JsonArray();
        ActionSource source = new ActionSource();
        List<Action> offered = available.stream().filter(action -> role.equals(action.role)).toList();
        for (Action action : offered) {
            JsonValue target = action.targetPlayerId != null ? new JsonObject().add("playerId", action.targetPlayerId)
                : action.targetSquare != null ? new JsonObject().add("x", action.targetSquare.getX()).add("y", action.targetSquare.getY()) : JsonValue.NULL;
            String sourcePlayerId = source.playerId(game, action);
            legal.add(new JsonObject().add("id", actionId(action)).add("kind", action.kind)
                .add("label", action.label).add("actor", action.role).add("target", target)
                .add("sourcePlayerId", sourcePlayerId == null ? JsonValue.NULL : JsonValue.valueOf(sourcePlayerId)));
        }
        JsonArray playerActionMenu = new JsonArray();
        if (!isComplete()) {
            for (Action action : decisions.menu()) {
                if (action.targetPlayerId == null || !role.equals(action.role)) continue;
                playerActionMenu.add(new JsonObject().add("playerId", action.targetPlayerId).add("kind", action.kind)
                    .add("spent", action.spent));
            }
        }
		projected.set("actions", legal).set("prompt", prompt);
		if (eligibleCoach && !isComplete())
			projected.add("gateRef", MatchPhases.gateRef(matchId, revision));
		if (!playerActionMenu.isEmpty()) projected.add("playerActionMenu", playerActionMenu);
		Player<?> mover = game.getActingPlayer().getPlayer();
		if (mover != null
			&& !mover.hasSkillProperty(NamedProperties.movesRandomly)
			&& offered.stream().anyMatch(action -> "move".equals(action.kind) || "jump".equals(action.kind) || "reactionMove".equals(action.kind))) {
			JsonObject forecast = movementRules.adjacent(offered);
			if (forecast != null) projected.add("movementForecast", forecast);
		}
		if (eligibleCoach && "PLAY".equals(projected.getString("phase", null))) {
			JsonObject blockPreview = new BlockPreviewPresentation(state).project(offered, revision);
			if (blockPreview != null) projected.add("blockPreview", blockPreview);
		}
		if (decisions.setup().allowsFormations() && eligibleCoach && !savedFormations().isEmpty()) {
			JsonArray formations = new JsonArray();
			List<TeamFormations.Formation> group = savedFormations();
			for (int index = 0; index < group.size(); index++)
				formations.add(new JsonObject().add("name", group.get(index).name()).add("index", index));
			projected.add("savedFormations", formations);
		}
	}

	private JsonObject resources(Team team, TurnData turnData) {
		int bribes = 0;
		for (Inducement inducement : turnData.getInducementSet().getInducements()) {
			if (inducement.getType().hasUsage(Usage.AVOID_BAN)) bribes += inducement.getUsesLeft();
		}
		JsonObject resources = new JsonObject().add("apothecaries", turnData.getApothecaries())
			.add("assistantCoaches", team.getAssistantCoaches()).add("cheerleaders", team.getCheerleaders());
		if (bribes > 0) resources.add("bribes", bribes);
		return resources;
	}
	private String positionName(Player<?> player) {
		String name = player.getPosition().getName();
		if (name != null && !name.isEmpty()) return name;
		String id = player.getPositionId();
		return id == null || id.isEmpty() ? "Player" : id;
	}
	private String playerStatus(PlayerState playerState) {
		if (playerState.isDistracted()) return "Distracted";
		switch (playerState.getBase()) {
			case PlayerState.STUNNED: return "Stunned";
			case PlayerState.SERIOUS_INJURY: return "Seriously Injured";
			case PlayerState.BANNED: return "Sent Off";
			default: return playerState.getButtonText() == null ? "Unknown" : playerState.getButtonText();
		}
	}
	private String offPitch(PlayerState playerState, boolean onPitch) {
		if (onPitch) return "pitch";
		switch (playerState.getBase()) {
			case PlayerState.RESERVE: return "reserve";
			case PlayerState.KNOCKED_OUT: return "knockedOut";
			case PlayerState.BADLY_HURT:
			case PlayerState.SERIOUS_INJURY:
			case PlayerState.RIP: return "casualty";
			case PlayerState.BANNED: return "sentOff";
			default: return "other";
		}
	}
	private JsonValue artIdentity(FrozenTeam frozen, Player<?> enginePlayer) {
		if (frozen.rosterId == null || frozen.rosterId.isEmpty()) return JsonValue.NULL;
		FrozenTeam.Player player = frozenPlayer(frozen, enginePlayer);
		if (player != null && player.positionId != null && !player.positionId.isEmpty())
			return new JsonObject().add("rosterId", frozen.rosterId).add("positionId", player.positionId);
		return JsonValue.NULL;
	}
	private FrozenTeam.Player frozenPlayer(FrozenTeam frozen, Player<?> enginePlayer) {
		for (FrozenTeam.Player player : frozen.players)
			if ((frozen.sourceTeamId + ":" + player.id).equals(enginePlayer.getId())) return player;
		return null;
	}


	private int rosterSlot(FrozenTeam frozen, Player<?> enginePlayer) {
		// Historical matches exposed the engine number as the public slot.
		if (frozen.teamName.isEmpty()) return enginePlayer.getNr();
		String playerId = enginePlayer.getId();
		for (FrozenTeam.Player player : frozen.players)
			if ((frozen.sourceTeamId + ":" + player.id).equals(playerId)) return player.slot;
		throw new IllegalStateException("Unrecognized frozen player");
	}

	private String actor() { return decisions.pending().actor(); }

	private String promptId() { return matchId + "-" + revision; }
	private StepId step() { return state.getCurrentStep() == null ? StepId.END_GAME : state.getCurrentStep().getId(); }
    private void assertSupported() {
        if (!isComplete() && state.getCurrentStep() == null) throw new IllegalStateException("No resident engine step");
    }
    private String actionId(Action action) { return revision + ":" + action.id; }
    private List<Action> actions() { return actions(new KickoffBudgetLookup().find(state), false); }
    private List<Action> liveActions() { return actions(new KickoffBudgetLookup().find(state), true); }

    private List<Action> actions(KickoffAdjustmentBudget budget, boolean live) {
		var procedure = staging.current();
		boolean exhausted = staging.exhausted(procedure, live ? staging.sequence() : 0);
		var stage = new DecisionRules.Stage(live ? staging.selection() : Set.of(), exhausted, live ? staging.movedCount() : 0);
		var offers = decisions.actions(kickoffSelection, budget, stage, recoveryDice != null);
		if (!exhausted) return offers;
		return offers.stream().filter(action -> procedure.endings().stream()
			.anyMatch(end -> action.id.equals(end.actionId()))).toList();
	}

	private void refreshReaction(long now) {
		reactiveDecision.refresh(state, actions(), revision, now);
	}

	/** The bounded durable fields that reaction refresh can change without executing a decision. */
	String reactiveMaintenanceState() {
		requireAvailable();
		JsonObject reaction = reactiveDecision.checkpoint();
		return new JsonObject().add("reaction", reaction == null ? JsonValue.NULL : reaction)
			.add("turnTimeStarted", state.getTurnTimeStarted()).add("turnTime", state.getGame().getTurnTime()).toString();
	}

	boolean hasPendingReactiveDecision() { return reactiveDecision.pending(); }

	/** Executed only on the communication worker, using the same command and checkpoint path as coach input. */
	public boolean expireReactiveDecision(long now) {
		requireCommittedCompactState();
		if (failed || isComplete() || saveResume && (saveResumeState.suspended() || saveResumeState.abandoned)) return false;
		refreshReaction(isComputerMatch() && reactiveDecision.due(now) ? reactiveDecision.expiresAt() : now);
		if (!reactiveDecision.due(now)) return false;
		long resolutionTime = isComputerMatch() ? reactiveDecision.expiresAt() : now;
		Action decline = reactiveDecision.decline(state, actions());
		String role = decline.role;
		JsonObject request = new JsonObject().add("operation", "action").add("expectedRevision", revision)
			.add("requestId", "timeout-" + reactiveDecision.id() + "-" + revision).add("actionId", actionId(decline));
		expiringReaction = true;
		try { apply(role, request, resolutionTime); }
		finally { expiringReaction = false; }
		if (saveResume && saveResumeState.proposal != null && saveResumeState.proposal.revision != revision)
			saveResumeState.proposal = null;
		refreshHumanDecisionClock(false, resolutionTime);
		return true;
	}

	boolean reactiveDecisionDue(long now) {
		requireAvailable();
		return !failed && !isComplete() && (!saveResume || !saveResumeState.suspended() && !saveResumeState.abandoned)
			&& reactiveDecision.due(now);
	}

    public boolean isComplete() {
		requireAvailable();
		return state.getGame().getFinished() != null;
	}

    private Boolean homeTurnEndingBeforeStarOfTheShow() {
        return decisions.turnEnd().endingHome();
    }

	private boolean clockOwnerHome(Boolean pendingTouchdownEndingHome) {
		if (pendingTouchdownEndingHome != null) return pendingTouchdownEndingHome;
		return reactiveDecision.pending() ? reactiveDecision.normalHome() : state.getGame().isHomePlaying();
	}

    private int homeScore() { return state.getGame().getGameResult().getTeamResultHome().getScore(); }
    private int awayScore() { return state.getGame().getGameResult().getTeamResultAway().getScore(); }
    /** One source for the guard and the period fields frozen in every public snapshot. */
    private JsonObject periodView() { return periodView(new KickoffBudgetLookup().find(state), false); }

    private JsonObject periodView(KickoffAdjustmentBudget budget, boolean live) {
        Game game = state.getGame();
        JsonObject period = new JsonObject().add("phase", browsePhase())
            .add("half", Math.max(1, Math.min(2, game.getHalf()))).add("drive", drive)
            .add("homeTurn", game.getTurnDataHome().getTurnNr()).add("awayTurn", game.getTurnDataAway().getTurnNr());
		JsonObject kickoff = new KickoffPresentation().project(state, live && staging != null ? staging.selection() : kickoffSelection, budget);
		if (live && staging != null && kickoff != null && "selection".equals(kickoff.getString("stage", null)))
			kickoff.add("participantIds", new StagedPlacementMessage().selectedPlayers(staging.selection()));
        if (live && staging != null && kickoff != null && "movement".equals(kickoff.getString("stage", null))
            && staging.sequence() > 0) kickoff.set("completed", kickoff.getInt("completed", 0) + staging.movedCount());
        if (kickoff == null && confirmedKickoff != null && "CHARGE".equals(confirmedKickoff.getString("event", null))) {
            int count = confirmedKickoff.get("playerIds").asArray().size();
            kickoff = new JsonObject().add("version", 1).add("event", "CHARGE").add("actor", confirmedKickoff.get("actor"))
                .add("stage", "movement").add("allowed", count).add("completed", 0).add("selected", count);
        }
        if (kickoff != null && confirmedKickoff != null && "movement".equals(kickoff.getString("stage", null))
            && kickoff.getString("event", "").equals(confirmedKickoff.getString("event", null))) {
            JsonArray ids = confirmedKickoff.get("playerIds").asArray();
            kickoff.set("participantIds", ids).set("selected", ids.size());
            if ("CHARGE".equals(kickoff.getString("event", null))) kickoff.set("allowed", ids.size());
        }
        if (kickoff != null && "PLAY".equals(period.getString("phase", null))) period.add("kickoff", kickoff);
        return period;
    }

    private void endRunawayPeriod(long decisionTime) {
        Game game = state.getGame();
        JsonObject period = periodView();
        if (!decisionLimit.reached(period)) return;
        JsonObject kickoff = period.get("kickoff") == null ? null : period.get("kickoff").asObject();
        System.err.println("DECISION_LIMIT matchId=" + matchId + " limit=" + DecisionLimit.MAX_DECISIONS);
        kickoffSelection.clear();
        TurnMode periodMode = kickoff != null && "CHARGE".equals(kickoff.getString("event", null)) ? TurnMode.BLITZ : TurnMode.REGULAR;
        int halfBefore = game.getHalf(), scoreBefore = homeScore() + awayScore();
        decisions.finishPeriod(
            reactiveDecision.pending() ? reactiveDecision.normalHome() : game.isHomePlaying(), periodMode);
        if (!isComplete() && homeTurnEndingBeforeStarOfTheShow() == null
            && (halfBefore != game.getHalf() || scoreBefore != homeScore() + awayScore())) drive++;
        confirmedKickoff = null;
        if (defaultSetup && decisions.setup().pending()) deployDefaultSetup();
        refreshReaction(decisionTime);
    }

    private void captureMatchRecord(String kind, String role, JsonValue decision) { captureMatchRecord(kind, role, decision, null); }

    private NativeOutcomeCapture.Capture captureNativeOutcomes(MatchPresentation.Rolls rollPresentation) {
        return new NativeOutcomeCapture().since(state.getGameLog(), lastCapturedCommand, rollPresentation);
    }

    private void captureMatchRecord(String kind, String role, JsonValue decision, MatchPresentation.Rolls rollPresentation) {
        NativeOutcomeCapture.Capture capture = captureNativeOutcomes(rollPresentation);
        JsonObject snapshot = view("home", false, () -> capture.modelSyncs, false);
        if (computerPolicy != null) computerPolicy.observe(snapshot,
            reactiveDecision.pending() ? reactiveDecision.normalHome() : state.getGame().isHomePlaying());
        decisionLimit.recorded(kind, snapshot);
        announcements.decorate(capture.modelSyncs);
        JsonArray nativeOutcomes = new JsonArray();
        capture.modelSyncs.forEach(sync -> { blockPresentation.decorate(sync); nativeOutcomes.add(sync); });
        if (compactCapture != null) throw new IllegalStateException("Previous compact decision is uncommitted");
        unfinishedMovement = new AcceptedActionPresentation().unfinishedMovement(decision);
        lastCapturedCommand = capture.lastCommandNr;
        capturedCommandCount = state.getGameLog().size();
        Game game = state.getGame();
        Format4Records.MatchSides sides = new Format4Records.MatchSides(matchId,
            new Format4Records.NativeSide(game.getTeamHome().getId(), game.getTeamHome().getCoach()),
            new Format4Records.NativeSide(game.getTeamAway().getId(), game.getTeamAway().getCoach()));
        Format4Records.Captured captured = format4.capture(committedFormat4, snapshot,
            System.currentTimeMillis(), kind, role, decision, nativeOutcomes, sides, phases.finish(matchId, revision, !isComplete()));
        pendingFormat4 = captured.baseline();
        compactCapture = new CompactMatchWrite.Capture(revision, lastCapturedCommand,
            ordered(nativeOutcomes).toString(), captured.encoded(), compactTurns.capture(snapshot, role));
        driveTracker.recorded(drive, snapshot.getString("phase", null), snapshot.getString("actor", null), capture.modelSyncs);
        blockPresentation.recorded();
        announcements.recorded();
    }
	int chatWatermark() {
		requireAvailable();
		return compactHistory.chatCount();
	}
	/** A revision-bound forecast; neither the engine nor the checkpoint is changed. */
	public JsonObject routePreview(String role, int expectedRevision, JsonArray points) {
		requireAvailable();

		if (expectedRevision != revision) throw new MatchService.Failure("STALE_REVISION");
		if (failed || isComplete() || saveResume && saveResumeState.suspended())
			throw new MatchService.Failure("ROUTE_UNAVAILABLE");
		if (!role.equals(actor())) throw new MatchService.Failure("ROUTE_UNAVAILABLE");
		return validate(() -> movementRules.route(role, revision, points, actions()));
	}

	public JsonObject movementRange(String role, int expectedRevision, String playerId) {
		movementRead(role, expectedRevision);
		return validate(() -> movementRules.range(revision, playerId));
	}

	public JsonObject movementPreview(String role, int expectedRevision, String playerId, String kind,
		String targetPlayerId, JsonArray points) {
		return movementPreview(role, expectedRevision, playerId, kind, targetPlayerId, null, points);
	}

	public JsonObject movementPreview(String role, int expectedRevision, String playerId, String kind,
		String targetPlayerId, JsonObject targetSquareValue, JsonArray points) {
		movementRead(role, expectedRevision);
		if (!role.equals(actor())) throw new MatchService.Failure("ROUTE_UNAVAILABLE");
		var preview = validate(() -> movementRules.preview(role, revision, playerId, kind, targetPlayerId,
			targetSquareValue, points, this::actions));
		JsonObject plan = preview.details();
		if (preview.blitzEndpoint() != null) {
			JsonObject block = new BlockPreviewPresentation(state).blitzPreview(playerId, targetPlayerId, preview.blitzEndpoint(),
				preview.active(), !plan.get("route").asObject().get("steps").asArray().isEmpty());
			plan.add("blockDice", block.get("dice")).add("blockHighlight", block.get("highlight"));
		}
		return plan;
	}

	private void movementRead(String role, int expectedRevision) {
		requireAvailable();
		if (failed || isComplete() || saveResume && saveResumeState.suspended())
			throw new MatchService.Failure("ROUTE_UNAVAILABLE");
		if (expectedRevision != revision) throw new MatchService.Failure("STALE_REVISION");
		if (!("home".equals(role) || "away".equals(role))) throw new MatchService.Failure("AUTHORIZATION");
	}

	private static String nullableString(JsonObject source, String key) {
		JsonValue value = source.get(key);
		return value == null || value.isNull() ? null : value.asString();
	}

	private String canonical(JsonObject request) {
		JsonObject result = new JsonObject();
		request.names().stream().sorted().forEach(name -> {
			JsonValue value = request.get(name);
			if ("to".equals(name) && !value.isNull()) value = new JsonObject().add("x", value.asObject().get("x")).add("y", value.asObject().get("y"));
			result.add(name, value);
		});
		return result.toString();
	}

	/** Private checkpoint state for a consent protocol; public projection is deliberately smaller. */
	static final class SaveResumeState {
		static final long PROPOSAL_MILLIS = 5 * 60 * 1000L;
		static final long RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000L;
		static final long COMPUTER_RETENTION_MILLIS = 60L * 60 * 1000;
		static final long RESUME_COUNTDOWN_QUIET_MILLIS = 5 * 60 * 1000L;
		long lastPlayerActivityAt;
		long humanDecisionSince = -1L;
		long suspendedAt = -1L;
		boolean abandoned;
		Proposal proposal;

		SaveResumeState(long now) { lastPlayerActivityAt = now; }

		SaveResumeState(JsonObject json) {
			if (json.get("history") != null) {
				// Older format-4 snapshots included a copy of the indexed save receipts.
				json.get("history").asArray();
				json = new JsonObject(json).remove("history");
			}
			if (json.get("humanDecisionSince") == null)
				exact(json, "lastPlayerActivityAt", "suspendedAt", "abandoned", "proposal");
			else {
				exact(json, "lastPlayerActivityAt", "humanDecisionSince", "suspendedAt", "abandoned", "proposal");
				humanDecisionSince = json.get("humanDecisionSince").asLong();
				if (humanDecisionSince < 0) throw new IllegalArgumentException("Invalid human decision clock");
			}
			lastPlayerActivityAt = json.get("lastPlayerActivityAt").asLong();
			suspendedAt = json.get("suspendedAt").asLong();
			abandoned = json.get("abandoned").asBoolean();
			if (lastPlayerActivityAt < 0 || suspendedAt < -1) throw new IllegalArgumentException("Invalid save retention state");
			if (!json.get("proposal").isNull()) proposal = new Proposal(json.get("proposal").asObject());
			if (abandoned && proposal != null) throw new IllegalArgumentException("Abandoned match cannot have a proposal");
			if (proposal != null && ((suspendedAt >= 0) != "RESUME".equals(proposal.intent)))
				throw new IllegalArgumentException("Save/resume proposal does not match suspension state");
		}

		boolean certifiesComputerWait(long now) {
			return !abandoned && !suspended() && proposal == null && humanDecisionSince >= 0 && !inactive(true, now);
		}

		boolean inactive(boolean computerMatch, long now) {
			long start = retentionStart(computerMatch);
			return start >= 0 && now - start >= retentionMillis(computerMatch);
		}

		private long retentionStart(boolean computerMatch) {
			if (!computerMatch) return lastPlayerActivityAt;
			return suspended() ? suspendedAt : humanDecisionSince;
		}

		private long retentionMillis(boolean computerMatch) {
			return computerMatch && !suspended() ? COMPUTER_RETENTION_MILLIS : RETENTION_MILLIS;
		}

		boolean expired(boolean computerMatch, long now, long reactionDeadline) {
			if (abandoned) return true;
			long until = playableUntil(computerMatch, reactionDeadline);
			return until != Long.MAX_VALUE && now >= until;
		}

		long playableUntil(boolean computerMatch, long reactionDeadline) {
			if (abandoned) return 0L;
			long start = retentionStart(computerMatch);
			if (start < 0) return Long.MAX_VALUE;
			long retention = Math.addExact(start, retentionMillis(computerMatch));
			if (computerMatch && (proposal != null && proposal.expiresAt < retention
				|| !suspended() && reactionDeadline >= 0 && reactionDeadline < retention)) return Long.MAX_VALUE;
			return retention;
		}

		void addResumeDetails(JsonObject summary, boolean computerMatch, long now, long reactionDeadline) {
			if (expired(computerMatch, now, reactionDeadline)) summary.add("expired", true);
			else {
				long start = retentionStart(computerMatch);
				long retention = retentionMillis(computerMatch);
				long elapsed = now - start;
				if (start >= 0 && elapsed >= RESUME_COUNTDOWN_QUIET_MILLIS && elapsed < retention)
					summary.add("resumeUntil", Math.addExact(start, retention));
			}
		}

		boolean suspended() { return suspendedAt >= 0; }

		long computerWorkUntil() {
			if (abandoned) return 0L;
			if (!suspended()) return Long.MAX_VALUE;
			return proposal == null ? 0L : proposal.expiresAt;
		}

		JsonObject summaryJson() {
			JsonObject result = new JsonObject().add("lastPlayerActivityAt", lastPlayerActivityAt).add("suspendedAt", suspendedAt).add("abandoned", abandoned)
				.add("proposal", proposal == null ? JsonValue.NULL : proposal.json());
			if (humanDecisionSince >= 0) result.add("humanDecisionSince", humanDecisionSince);
			return result;
		}

		JsonObject publicJson() {
			String status = abandoned ? "ABANDONED" : proposal != null ? proposal.intent + "_PENDING" : suspended() ? "SUSPENDED" : "ACTIVE";
			JsonValue proposalId = proposal == null ? JsonValue.NULL : JsonValue.valueOf(proposal.id);
			JsonValue proposer = proposal == null ? JsonValue.NULL : JsonValue.valueOf(proposal.proposer);
			JsonValue expiresAt = proposal == null ? JsonValue.NULL : JsonValue.valueOf(proposal.expiresAt);
			return new JsonObject().add("status", status).add("proposalId", proposalId).add("proposer", proposer).add("expiresAt", expiresAt);
		}

		private static void exact(JsonObject object, String... names) {
			if (object.size() != names.length || !new java.util.HashSet<>(object.names()).equals(new java.util.HashSet<>(java.util.Arrays.asList(names))))
				throw new IllegalArgumentException("Unsupported save/resume shape");
		}
	}

	private static final class Proposal {
		final String id, intent, proposer;
		final int revision;
		final long createdAt, expiresAt;
		Proposal(String id, String intent, String proposer, int revision, long createdAt, long expiresAt) {
			this.id = id; this.intent = intent; this.proposer = proposer; this.revision = revision; this.createdAt = createdAt; this.expiresAt = expiresAt;
			if (!id.matches("[0-9a-f-]{36}") || !("SAVE".equals(intent) || "RESUME".equals(intent)) || !("home".equals(proposer) || "away".equals(proposer)))
				throw new IllegalArgumentException("Invalid save proposal");
			if (revision < 0 || createdAt < 0 || expiresAt != createdAt + SaveResumeState.PROPOSAL_MILLIS) throw new IllegalArgumentException("Invalid save proposal times");
		}
		Proposal(JsonObject json) {
			SaveResumeState.exact(json, "id", "intent", "proposer", "revision", "createdAt", "expiresAt");
			id = json.get("id").asString(); intent = json.get("intent").asString(); proposer = json.get("proposer").asString();
			revision = json.get("revision").asInt(); createdAt = json.get("createdAt").asLong(); expiresAt = json.get("expiresAt").asLong();
			if (!id.matches("[0-9a-f-]{36}") || !("SAVE".equals(intent) || "RESUME".equals(intent)) || !("home".equals(proposer) || "away".equals(proposer)))
				throw new IllegalArgumentException("Invalid save proposal");
			if (revision < 0 || createdAt < 0 || expiresAt != createdAt + SaveResumeState.PROPOSAL_MILLIS) throw new IllegalArgumentException("Invalid save proposal times");
		}
		JsonObject json() { return new JsonObject().add("id", id).add("intent", intent).add("proposer", proposer).add("revision", revision).add("createdAt", createdAt).add("expiresAt", expiresAt); }
	}
}
