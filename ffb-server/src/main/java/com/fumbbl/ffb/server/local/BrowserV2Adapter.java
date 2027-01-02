package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.db.JdbcConnections;
import com.fumbbl.ffb.server.match.ApplicationScope;
import com.fumbbl.ffb.server.match.AuthenticatedPrincipal;
import com.fumbbl.ffb.server.match.ComputerOpponentService;
import com.fumbbl.ffb.server.match.FrozenTeam;
import com.fumbbl.ffb.server.match.LobbyReadBudget;
import com.fumbbl.ffb.server.match.MatchChat;
import com.fumbbl.ffb.server.match.MatchDocument;
import com.fumbbl.ffb.server.match.MatchMembership;
import com.fumbbl.ffb.server.match.MatchPersistenceLog;
import com.fumbbl.ffb.server.match.MatchRequests;
import com.fumbbl.ffb.server.match.MatchResultJson;
import com.fumbbl.ffb.server.match.MatchService;
import com.fumbbl.ffb.server.match.PreparationResult;
import com.fumbbl.ffb.server.match.ProviderSessionRejection;
import com.fumbbl.ffb.server.match.SetupApplication;
import com.fumbbl.ffb.server.match.V2MatchAccess.PublicationDenial;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2PreparationService;
import com.fumbbl.ffb.server.match.V2PrincipalAuthenticator;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization;
import com.fumbbl.ffb.server.match.command.HistoryQuery;
import com.fumbbl.ffb.server.match.command.PreparationCommand;
import com.fumbbl.ffb.server.skilluse.SkillUsePreferenceService;
import com.fumbbl.ffb.server.skilluse.SkillUsePreferences;
import com.fumbbl.ffb.server.team.TeamJsonInput;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.LongSupplier;

/** One authenticated protocol for preparation, play and read-only observation. */
public final class BrowserV2Adapter implements BrowserProtocol {
	private final BrowserRequestTiming timing = new BrowserRequestTiming();
	private final V2PrincipalAuthenticator authenticator;
	private final V2MatchAccess access;
	private final SetupApplication setup;
	private final ActiveMatchPublisher publisher;
	private final PublicationDelivery delivery;
	private final MatchRequests requests;
	private final BrowserMatchCommands commands = new BrowserMatchCommands();
	private final V2PreparationService preparation;
	private final BrowserSavedTeamJson<?> teams;
	private final ComputerOpponentService computers;
	private final Clock clock;
	private final MatchDriftReports drift = new MatchDriftReports(System::nanoTime);
	private SkillUsePreferenceService skillUsePreferences;
	private final DispatcherSubscription dispatcher = new DispatcherSubscription(this::send);
	private final Set<BrowserConnection> computerConnections = new HashSet<>();
	private final TeamJsonInput input = new TeamJsonInput();
	private final Map<BrowserConnection, AuthenticatedPrincipal> principals = new LinkedHashMap<>();
	private final Map<BrowserConnection, String> connectionPurposes = new LinkedHashMap<>();
	private final Set<BrowserConnection> diagnostics = new HashSet<>();
	private final Map<BrowserConnection, Long> diagnosticProbeAt = new LinkedHashMap<>();
	private boolean diagnosticsAllowed;
	private final Map<BrowserConnection, LobbyReadLimiter> lobbyReads = new LinkedHashMap<>();
	private LongSupplier readNanos = System::nanoTime;
	void readClock(LongSupplier nanos) { readNanos = nanos; }
	private final Map<BrowserConnection, Long> preparationCompletedAt = new LinkedHashMap<>();
	private final Map<BrowserConnection, String> preparationSubscriptions = new LinkedHashMap<>();
	private final Set<BrowserConnection> retired = Collections.newSetFromMap(new WeakHashMap<BrowserConnection, Boolean>());

	public BrowserV2Adapter(V2PrincipalAuthenticator authenticator, V2MatchAccess access, SetupApplication setup,
		MatchService matches, V2PreparationService preparation, BrowserSavedTeamJson<?> teams) {
		this(authenticator, access, setup, matches, preparation, teams, new ComputerOpponentService(null));
	}

	public BrowserV2Adapter(V2PrincipalAuthenticator authenticator, V2MatchAccess access, SetupApplication setup,
		MatchService matches, V2PreparationService preparation, BrowserSavedTeamJson<?> teams, ComputerOpponentService computers) {
		this(authenticator, access, setup, matches, preparation, teams, computers, Clock.systemUTC());
	}

	BrowserV2Adapter(V2PrincipalAuthenticator authenticator, V2MatchAccess access, SetupApplication setup,
		MatchService matches, V2PreparationService preparation, BrowserSavedTeamJson<?> teams, ComputerOpponentService computers, Clock clock) {
		this.authenticator = authenticator; this.access = access; this.setup = setup;
		this.requests = new MatchRequests(access, setup, matches, preparation);
		this.preparation = preparation; this.teams = teams;
		this.computers = computers;
		this.clock = clock;
		this.delivery = new PublicationDelivery(access);
		this.publisher = new ActiveMatchPublisher(access, setup, delivery, drift);
		authenticator.observeProviderRejection(this::providerRejected);
	}

	public void configureSkillUsePreferences(SkillUsePreferenceService service) { skillUsePreferences = service; }
	/** Called by the server-owned fixed transport policy, never by a browser field. */
	void configureDiagnostics(boolean allowed) { diagnosticsAllowed = allowed; }

	@Override public boolean hasPendingPublications() { return publisher.hasPending(); }
	@Override public synchronized void retryPublications() { publisher.retryPublications(); }

	@Override public synchronized void expireDecisions() {
		setup.expireDecisions().forEach((id, publication) -> {
			JsonObject state = publication.state();
			if (publication.abandonedAwayState().isPresent()) {
				dispatcher.ended(id);
				publisher.publishAbandonment(id, state, publication.abandonedAwayState().get());
				return;
			}
			if (isSuspended(state)) dispatcher.suspended(id);
			else dispatcher.changed(id, state, publication.saveResumeChanged());
			publisher.publish(id, null, state);
		});
	}

	@Override public synchronized void receive(BrowserConnection connection, String text) {
		if (retired.contains(connection)) return;
		String requestId = null;
		String setupMatchId = null;
		String historyMatchId = null;
		boolean lobbyRead = false;
		try {
			input.checkEnvelope(text);
			JsonObject request = JsonObject.readFrom(text);
			requestId = request.getString("requestId", null);
			if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,100}")) throw new IllegalArgumentException();
			if (request.getInt("version", -1) != 2) { fail(connection, requestId, "UNSUPPORTED_VERSION"); return; }
			BrowserV2RequestType type = BrowserV2RequestType.fromWireName(request.getString("type", ""));
			if (type == BrowserV2RequestType.SETUP) setupMatchId = request.getString("matchId", null);
			timing.selectRequest(request);
			enableDiagnosticsReplies(connection);
			if (type == BrowserV2RequestType.AUTHENTICATE_COMPUTER) {
				fields(request, "version", "type", "requestId", "serviceToken");
				if (principals.containsKey(connection) || computerConnections.contains(connection)) {
					fail(connection, requestId, "IDENTITY_REBINDING_FORBIDDEN"); return;
				}
				if (!computers.authenticate(request.get("serviceToken").asString())) {
					fail(connection, requestId, "AUTHENTICATION_FAILED"); return;
				}
				computerConnections.add(connection);
				send(connection, new JsonObject().add("type", "computerAuthentication")
					.add("requestId", requestId).add("code", "ACCEPTED"));
				return;
			}
			if (type == BrowserV2RequestType.AUTHENTICATE) {
				List<String> authenticationFields = new ArrayList<>(Arrays.asList("version", "type", "requestId", "bearer"));
				if (request.get("purpose") != null) authenticationFields.add("purpose");
				JsonValue requestedTranscript = request.get("liveTranscript");
				JsonValue keyframes = request.get("liveKeyframes");
				if (keyframes != null) {
					if (!keyframes.isBoolean()) throw new IllegalArgumentException();
					authenticationFields.add("liveKeyframes");
				}
				JsonValue changes = request.get("coachChanges");
				if (changes != null) {
					if (!changes.isBoolean()) throw new IllegalArgumentException();
					authenticationFields.add("coachChanges");
				}
				if (requestedTranscript != null) authenticationFields.add("liveTranscript");
				fields(request, authenticationFields.toArray(new String[0]));
				if (requestedTranscript != null && !requestedTranscript.isBoolean()) throw new IllegalArgumentException();
				boolean liveTranscript = requestedTranscript != null && requestedTranscript.asBoolean();
				String purpose = request.getString("purpose", "play");
				boolean coachChanges = changes != null && changes.asBoolean() && liveTranscript;
				if (!"play".equals(purpose) && !"preparation".equals(purpose)) throw new IllegalArgumentException();
				if (principals.containsKey(connection) || computerConnections.contains(connection)) {
					fail(connection, requestId, "IDENTITY_REBINDING_FORBIDDEN"); return;
				}
				AuthenticatedPrincipal principal = authenticator.authenticate(request.get("bearer").asString());
				coachChanges = coachChanges && principal.hasScope(ApplicationScope.PLAYER);
				for (BrowserConnection prior : new ArrayList<>(principals.keySet())) {
					if (principals.get(prior).accountId().equals(principal.accountId())
						&& purpose.equals(connectionPurposes.get(prior))) {
						retire(prior, "CONNECTION_REPLACED", "Connection replaced by a newer authenticated session");
					}
				}
				principals.put(connection, principal);
				connectionPurposes.put(connection, purpose);
				publisher.liveTranscript(connection, liveTranscript);
				JsonObject authentication = new JsonObject().add("type", "authentication").add("requestId", requestId)
					.add("code", "ACCEPTED").add("accountId", principal.accountId());
				if (coachChanges) {
					publisher.enableCoachChanges(connection);
					authentication.add("coachChanges", true);
				}
				if (liveTranscript) authentication.add("liveTranscript", true);
				if (liveTranscript && "play".equals(purpose) && JsonValue.TRUE.equals(keyframes)) {
					drift.enable(connection);
					authentication.add("liveKeyframes", true);
				}
				send(connection, authentication);
				return;
			}
			if (computerConnections.contains(connection)) {
				handleComputerConnection(connection, request);
				return;
			}
			AuthenticatedPrincipal principal = principals.get(connection);
			if (type == BrowserV2RequestType.MATCH_DRIFT) {
				fields(request, "version", "type", "requestId", "matchId", "revision", "clientBuild", "paths");
				if (principal == null) throw new MatchService.Failure("AUTHENTICATION_REQUIRED");
				AuthenticatedPrincipal reporter = principal;
				drift.receive(connection, request, (id, spectator) -> {
					if (spectator) spectatorTranscript(connection, reporter, id);
					else playerRole(connection, reporter, id);
				});
				send(connection, new JsonObject().add("type", "matchDrift").add("requestId", requestId).add("code", "ACCEPTED"));
				return;
			}
			if (type == BrowserV2RequestType.DIAGNOSTICS) {
				String operation = request.getString("operation", "");
				if ("configure".equals(operation)) {
					if (request.get("detailVersion") != null) {
						fields(request, "version", "type", "requestId", "operation", "enabled", "detailVersion");
						if (request.getInt("detailVersion", -1) != 1) throw new IllegalArgumentException();
					} else fields(request, "version", "type", "requestId", "operation", "enabled");
				}
				else if ("probe".equals(operation)) fields(request, "version", "type", "requestId", "operation");
				else throw new IllegalArgumentException();
				if (principal == null) throw new MatchService.Failure("AUTHENTICATION_REQUIRED");
				access.require(principal, principal.hasScope(ApplicationScope.PLAYER) ? ApplicationScope.PLAYER : ApplicationScope.SPECTATOR);
				if ("configure".equals(operation)) {
					boolean enabled = request.get("enabled").asBoolean();
					if (enabled && !diagnosticsAllowed) { fail(connection, requestId, "UNSUPPORTED_MESSAGE"); return; }
					if (enabled) diagnostics.add(connection);
					else diagnostics.remove(connection);
					connection.diagnosticsEnabled(enabled);
					boolean details = enabled && request.get("detailVersion") != null;
					connection.diagnosticDetailsEnabled(details);
					JsonObject configured = new JsonObject().add("type", "diagnostics").add("requestId", requestId).add("code", "ACCEPTED").add("enabled", enabled);
					if (request.get("detailVersion") != null) configured.add("detailVersion", 1);
					send(connection, configured);
				} else {
					if (!diagnosticsAllowed || !diagnostics.contains(connection)) { fail(connection, requestId, "DIAGNOSTICS_DISABLED"); return; }
					long now = clock.millis(), previous = diagnosticProbeAt.getOrDefault(connection, Long.MIN_VALUE);
					if (previous != Long.MIN_VALUE && (now < previous || now - previous < 1000)) {
						fail(connection, requestId, "RATE_LIMITED"); return;
					}
					diagnosticProbeAt.put(connection, now);
					send(connection, new JsonObject().add("type", "diagnostics").add("requestId", requestId)
						.add("code", "ACCEPTED").add("enabled", true));
				}
				return;
			}
			if (type == BrowserV2RequestType.ACKNOWLEDGE_EXPIRED) {
				fields(request, "version", "type", "requestId", "matchId");
				String id = request.get("matchId").asString();
				if (!id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) throw new IllegalArgumentException();
				lobbyRead = true;
				admitLobbyRead(connection, principal, ApplicationScope.PLAYER);
				access.acknowledgeExpired(principal, id, setup);
				send(connection, new JsonObject().add("type", "acknowledgeExpired").add("requestId", requestId)
					.add("matchId", id).add("code", "ACCEPTED"));
				return;
			}
			if (type == BrowserV2RequestType.SKILL_USE_PREFERENCES) {
				principal = access.require(principal, ApplicationScope.PLAYER);
				String operation = request.getString("operation", "");
				if ("load".equals(operation)) fields(request, "version", "type", "requestId", "operation");
				else if ("update".equals(operation)) fields(request, "version", "type", "requestId", "operation", "useCase", "mode");
				else throw new IllegalArgumentException();
				if (skillUsePreferences == null) { fail(connection, requestId, "PREFERENCES_UNAVAILABLE"); return; }
				SkillUsePreferences preferences = "load".equals(operation) ? skillUsePreferences.load(principal.accountId())
					: skillUsePreferences.update(principal.accountId(), SkillUsePreferences.UseCase.fromKey(request.get("useCase").asString()),
						SkillUsePreferences.Mode.fromKey(request.get("mode").asString()));
				send(connection, new JsonObject().add("type", "skillUsePreferences").add("requestId", requestId)
					.add("code", "ACCEPTED").add("preferences", preferences.toJson()));
				return;
			}
			if (type == BrowserV2RequestType.CURRENT_MATCHES) {
				JsonValue requestedDetails = request.get("includeResumeDetails");
				if (requestedDetails == null) fields(request, "version", "type", "requestId", "after");
				else fields(request, "version", "type", "requestId", "after", "includeResumeDetails");
				if (requestedDetails != null && !requestedDetails.isBoolean()) throw new IllegalArgumentException();
				boolean includeResumeDetails = requestedDetails != null && requestedDetails.asBoolean();
				JsonValue after = request.get("after");
				if (!after.isNull() && (!after.isString()
					|| !after.asString().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))) throw new IllegalArgumentException();
				lobbyRead = true;
				admitLobbyRead(connection, principal, ApplicationScope.PLAYER);
				LobbyReadBudget budget = new LobbyReadBudget();
				budget.check();
				List<MatchMembership> memberships = access.currentMatches(principal, after.isNull() ? null : after.asString());
				if (expirePreparation(connection)) return;
				JsonArray entries = new JsonArray();
				int count = Math.min(LobbyReadBudget.MAX_ENTRIES, memberships.size());
				List<String> ids = new ArrayList<>();
				for (int index = 0; index < count; index++) ids.add(memberships.get(index).matchId);
				Map<String, MatchDocument> documents = setup.browseDocuments(ids, budget);
				List<String> active = new ArrayList<>();
				for (MatchDocument document : documents.values()) if (document.lifecycle == MatchDocument.Lifecycle.ACTIVATED) active.add(document.matchId);
				long serverNow = setup.retentionTime(clock.millis());
				Map<String, JsonObject> states = includeResumeDetails ? setup.currentMatchStates(active, documents, serverNow, budget)
					: setup.browseStates(active, budget);
				for (int index = 0; index < count; index++) {
					MatchMembership membership = memberships.get(index);
					JsonObject entry = new JsonObject().add("matchId", membership.matchId).add("callerRole", membership.role)
						.add("lifecycle", "UNAVAILABLE").add("homeTeamName", JsonValue.NULL)
						.add("awayTeamName", JsonValue.NULL).add("phase", JsonValue.NULL);
					budget.check();
					MatchDocument document = documents.get(membership.matchId);
					if (document != null) {
						if (document.lifecycle == MatchDocument.Lifecycle.COMPLETED) continue;
						entry.set("lifecycle", document.lifecycle.name())
							.set("homeTeamName", document.home.team.teamName == null || document.home.team.teamName.isEmpty() ? "Home" : document.home.team.teamName)
							.set("awayTeamName", document.away == null ? JsonValue.NULL
								: JsonValue.valueOf(document.away.team.teamName == null || document.away.team.teamName.isEmpty() ? "Away" : document.away.team.teamName));
						if (document.lifecycle == MatchDocument.Lifecycle.ACTIVATED) {
							JsonObject state = states.get(membership.matchId);
							if (state == null || state.get("phase") == null) entry.set("lifecycle", "UNAVAILABLE");
							else {
								entry.set("phase", state.get("phase"));
								if (includeResumeDetails) {
									if (state.getBoolean("expired", false)) entry.set("lifecycle", "EXPIRED");
									else if (state.get("resumeUntil") != null) entry.add("resumeUntil", state.get("resumeUntil"));
								}
							}
						}
					}
					entries.add(entry);
				}
				JsonObject response = new JsonObject().add("type", "currentMatches").add("requestId", requestId).add("code", "ACCEPTED")
					.add("matches", entries).add("next", memberships.size() > count
						? JsonValue.valueOf(memberships.get(count - 1).matchId) : JsonValue.NULL);
				if (includeResumeDetails) response.add("serverNow", serverNow);
				sendLobby(connection, budget, response);
				return;
			}
			if (type == BrowserV2RequestType.BROWSE) {
				JsonValue requestedDetails = request.get("includeDetails");
				if (requestedDetails == null) fields(request, "version", "type", "requestId");
				else fields(request, "version", "type", "requestId", "includeDetails");
				if (requestedDetails != null && !requestedDetails.isBoolean()) throw new IllegalArgumentException();
				boolean includeDetails = requestedDetails != null && requestedDetails.asBoolean();
				lobbyRead = true;
				admitLobbyRead(connection, principal, ApplicationScope.SPECTATOR);
				LobbyReadBudget budget = new LobbyReadBudget();
				budget.check();
				List<String> visible = access.browse(principal);
				List<String> ids = visible.subList(0, Math.min(LobbyReadBudget.MAX_ENTRIES, visible.size()));
				Map<String, MatchDocument> documents = includeDetails ? setup.browseDocuments(ids, budget) : Map.of();
				List<String> active = new ArrayList<>();
				for (MatchDocument document : documents.values()) if (document.lifecycle == MatchDocument.Lifecycle.ACTIVATED && document.away != null) active.add(document.matchId);
				Map<String, JsonObject> states = includeDetails ? setup.browseStates(active, budget) : Map.of();
				JsonArray list = new JsonArray();
				for (String id : ids) {
					budget.check();
					JsonObject entry = new JsonObject().add("matchId", id).add("label", "Home vs Away");
					MatchDocument document = documents.get(id);
					if (document != null && document.lifecycle == MatchDocument.Lifecycle.ACTIVATED && document.away != null)
						entry.add("details", browseDetails(document, states.get(id), publisher.spectatorCount(id)));
					list.add(entry);
				}
				sendLobby(connection, budget, new JsonObject().add("type", "browse").add("requestId", requestId).add("code", "ACCEPTED").add("matches", list));
				return;
			}
			int repairBase = -1;
			if (request.get("repairBase") != null) {
				if (!(type == BrowserV2RequestType.WATCH && JsonValue.TRUE.equals(request.get("spectatorChanges"))
					|| type == BrowserV2RequestType.SETUP && "load".equals(request.getString("operation", "")) && publisher.usesCoachChanges(connection)))
					throw new IllegalArgumentException();
				repairBase = request.get("repairBase").asInt();
				if (repairBase < 0 || repairBase > Integer.MAX_VALUE - 1) throw new IllegalArgumentException();
				request.remove("repairBase");
			}
			if (type == BrowserV2RequestType.WATCH) {
				boolean changes = request.get("spectatorChanges") != null;
				if (changes) {
					fields(request, "version", "type", "requestId", "matchId", "spectatorChanges");
					if (!JsonValue.TRUE.equals(request.get("spectatorChanges"))) throw new IllegalArgumentException();
				} else fields(request, "version", "type", "requestId", "matchId");
				String id = request.get("matchId").asString();
				if (principal == null) throw new MatchService.Failure("AUTHENTICATION_REQUIRED");
				if (!changes || !publisher.usesLiveTranscript(connection)) throw new MatchService.Failure("RELOAD_REQUIRED");
				JsonObject state = publisher.watch(connection, principal, id, requestId);
				preparationSubscriptions.remove(connection);
				publisher.sendWatchSnapshot(connection, id, state, repairBase); return;
			}
			if (type == BrowserV2RequestType.MATCH_TRANSCRIPT || type == BrowserV2RequestType.MATCH_RECORD_PAGE) {
				boolean compact = type == BrowserV2RequestType.MATCH_RECORD_PAGE;
				boolean seek = compact && request.get("target") != null;
				fields(request, "version", "type", "requestId", "matchId", seek ? "target" : "from", "limit");
				String id = request.get("matchId").asString();
				if (!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) throw new IllegalArgumentException();
				historyMatchId = id;
				int revision = request.get(seek ? "target" : "from").asInt(), limit = request.get("limit").asInt();
				HistoryQuery.Kind kind = seek ? HistoryQuery.Kind.SEEK : compact ? HistoryQuery.Kind.RECORDS
					: publisher.usesLiveTranscript(connection) ? HistoryQuery.Kind.LIVE_TRANSCRIPT : HistoryQuery.Kind.TRANSCRIPT;
				var query = new HistoryQuery(requestId, id, kind, revision, limit);
				JsonObject page = requests.history(principal, query, denial(connection));
				send(connection, new JsonObject().add("type", type.wireName()).add("requestId", requestId)
					.add("code", "ACCEPTED").add("matchId", id).add("page", page));
				return;
			}
			if (type == BrowserV2RequestType.ROUTE_PREVIEW) {
				fields(request, "version", "type", "requestId", "matchId", "expectedRevision", "waypoints");
				String id = request.get("matchId").asString();
				principal = requirePlayerScope(connection, principal, id);
				if (!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) throw new IllegalArgumentException();
				if (request.get("expectedRevision").asInt() < 0) throw new IllegalArgumentException();
				JsonArray waypoints = request.get("waypoints").asArray();
				if (waypoints.size() < 1 || waypoints.size() > 20) throw new IllegalArgumentException();
				String role = playerRole(connection, principal, id);
				JsonObject route = setup.routePreview(role, id, request.get("expectedRevision").asInt(), waypoints);
				send(connection, new JsonObject().add("type", "routePreview").add("requestId", requestId)
					.add("code", "ACCEPTED").add("matchId", id).add("route", route));
				return;
			}
			if (type == BrowserV2RequestType.MOVEMENT_RANGE || type == BrowserV2RequestType.MOVEMENT_PREVIEW) {
				boolean preview = type == BrowserV2RequestType.MOVEMENT_PREVIEW;
				if (preview && request.get("targetSquare") != null) fields(request, "version", "type", "requestId", "matchId", "expectedRevision",
					"playerId", "kind", "targetPlayerId", "targetSquare", "waypoints");
				else if (preview) fields(request, "version", "type", "requestId", "matchId", "expectedRevision",
					"playerId", "kind", "targetPlayerId", "waypoints");
				else fields(request, "version", "type", "requestId", "matchId", "expectedRevision", "playerId");
				String id = request.get("matchId").asString();
				principal = requirePlayerScope(connection, principal, id);
				if (!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
					|| request.get("expectedRevision").asInt() < 0
					|| request.get("playerId").asString().length() > 200) throw new IllegalArgumentException();
				String role = playerRole(connection, principal, id);
				JsonObject result;
				if (preview) {
					String kind = request.get("kind").asString();
					if (!("move".equals(kind) || "blitz".equals(kind) || "foul".equals(kind)
						|| "pass".equals(kind) || "handOff".equals(kind))) throw new IllegalArgumentException();
					String target = request.get("targetPlayerId").isNull() ? null : request.get("targetPlayerId").asString();
					if (target != null && target.length() > 200) throw new IllegalArgumentException();
					if (request.get("targetSquare") != null) {
						JsonObject square = request.get("targetSquare").asObject();
						if (!"pass".equals(kind) || target != null || square.size() != 2
							|| !square.names().containsAll(Arrays.asList("x", "y"))
							|| square.get("x").asInt() < 0 || square.get("x").asInt() > 25
							|| square.get("y").asInt() < 0 || square.get("y").asInt() > 14) throw new IllegalArgumentException();
					}
					JsonArray waypoints = request.get("waypoints").asArray();
					if (waypoints.size() > 20) throw new IllegalArgumentException();
					result = setup.movementPreview(role, id, request.get("expectedRevision").asInt(),
						request.get("playerId").asString(), kind, target,
						request.get("targetSquare") == null ? null : request.get("targetSquare").asObject(), waypoints);
				} else result = setup.movementRange(role, id, request.get("expectedRevision").asInt(),
					request.get("playerId").asString());
				send(connection, new JsonObject().add("type", type.wireName()).add("requestId", requestId)
					.add("code", "ACCEPTED").add("matchId", id).add(preview ? "plan" : "range", result));
				return;
			}
			if (type == BrowserV2RequestType.MATCH_CHAT) {
				String operation = request.getString("operation", "");
				if ("load".equals(operation)) fields(request, "version", "type", "requestId", "operation", "matchId", "from", "limit");
				else if ("send".equals(operation)) fields(request, "version", "type", "requestId", "operation", "matchId", "text");
				else throw new IllegalArgumentException();
				String id = request.get("matchId").asString();
				if (!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) throw new IllegalArgumentException();
				String role;
				try { role = playerRole(connection, principal, id); }
				catch (MatchService.Failure notPlayer) {
					if (!"NOT_FOUND".equals(notPlayer.code) && !"AUTHORIZATION".equals(notPlayer.code)) throw notPlayer;
					spectatorTranscript(connection, principal, id);
					role = "spectator";
				}
				JsonObject page;
				boolean duplicate = false;
				if ("load".equals(operation)) {
					int from = request.get("from").asInt(), limit = request.get("limit").asInt();
					if (from < 0 || from > 512 || limit < 1 || limit > 32) throw new IllegalArgumentException();
					page = setup.chatPage(id, from, limit);
				} else {
					String content = request.get("text").asString();
					MatchChat.Outcome outcome = setup.sendChat(id, principal.accountId(), role, requestId, content);
					duplicate = outcome.duplicate;
					page = outcome.replyPage();
					if (page == null) page = setup.chatPage(id, outcome.message.getInt("index", -1), 1);
				}
				send(connection, new JsonObject().add("type", "matchChat").add("requestId", requestId)
					.add("code", "ACCEPTED").add("matchId", id).add("duplicate", duplicate).add("page", page));
				if ("send".equals(operation) && !duplicate) publisher.publishChat(id, connection, page);
				return;
			}
			JsonObject response;
			Double soakSpeed = null;
			if (type == BrowserV2RequestType.SETUP) {
				principal = requirePlayerScope(connection, principal, setupMatchId);
				String id = request.get("matchId").asString();
				var outcome = requests.play(principal, commands.play(request), publisher.usesCoachChanges(connection), denial(connection));
				response = outcome.response();
				timing.soakPosition(response);
				if (response.getBoolean("duplicate", false) && response.get("state").isNull()) {
					// A verified private receipt can settle the intent without enrolling a viewer.
					if ("ACCEPTED".equals(response.getString("code", "")))
						send(connection, new JsonObject().add("type", "coachReceipt").add("requestId", requestId).add("code", "ACCEPTED"));
					else send(connection, response.remove("acceptedRevision"));
					return;
				}
				if ("ACCEPTED".equals(response.getString("code", ""))) {
					// Retain the socket's original credential identity; publication refreshes scopes locally.
					publisher.enrollPlayer(connection, principals.get(connection), id);
					preparationSubscriptions.remove(connection);
				}
				if (outcome.staged()) {
					send(connection, response);
					publisher.publishPlacement(id, connection, outcome.placement());
					return;
				}
				JsonValue state = response.get("state");
				try (var ignored = timing.span(BrowserRequestTiming.Phase.PUBLICATION)) {
					LiveMatchTranscript transcript = publisher.transcript(id,
						state != null && state.isObject() ? state.asObject() : new JsonObject());
					String operation = request.getString("operation", "");
					if ("load".equals(operation) || "concessionStatus".equals(operation)) {
						publisher.sendCoachSnapshot(connection, id, response, repairBase);
					} else if (state instanceof JsonObject && "ACCEPTED".equals(response.getString("code", ""))) {
						try (var measurement = timing.soakProjection()) {
							publisher.acknowledgeCommit(connection, response, transcript);
						}
					} else {
						send(connection, response);
					}
					publisher.publishStopped(id, connection, response.getString("code", ""));
					notifyComputerOfSetupOutcome(id, request, outcome, false);
					if (outcome.publish()) {
						try (var measurement = timing.soakProjection()) {
							publisher.publish(id, connection, state.asObject(), transcript);
						}
					}
				}
				return;
			} else if (type == BrowserV2RequestType.MATCH_RESULT) {
				principal = requirePlayerScope(connection, principal, request.getString("matchId", null));
				String id = request.get("matchId").asString();
				MatchResultJson.Query query;
				try { query = commands.result(request); }
				catch (RuntimeException invalid) {
					playerRole(connection, principal, id);
					send(connection, commands.resultReply(new MatchResultJson.Result(requestId, "INVALID_REQUEST", JsonValue.NULL, null)));
					return;
				}
				response = commands.resultReply(requests.result(principal, query, denial(connection)));
			} else if (type == BrowserV2RequestType.PREPARED_MATCH) {
				String operation = request.getString("operation", "");
				boolean member = "activate".equals(operation) || "load".equals(operation);
				boolean soak = "activate".equals(operation) && request.get("soakSpeed") != null;
				PreparationCommand command;
				try {
					if (soak) {
						if (!diagnosticsAllowed) throw new IllegalArgumentException();
						soakSpeed = request.get("soakSpeed").asDouble();
						if (soakSpeed != 0 && !new PresentationBudget().validSpeed(soakSpeed)) throw new IllegalArgumentException();
						request.remove("soakSpeed");
					}
					command = commands.preparation(request);
				} catch (RuntimeException invalid) {
					// A malformed request still refreshes local permissions before returning an operation-specific error.
					boolean release = "release".equals(operation);
					String id = member || release ? request.getString("matchId", null) : null;
					principal = requirePlayerScope(connection, principal, id);
					if (member) playerRole(connection, principal, request.get("matchId").asString());
					if (release || soak && request.get("soakSpeed") != null) throw invalid;
					send(connection, commands.prepared(PreparationResult.rejected(requestId, "INVALID_REQUEST"), !member));
					return;
				}
				var prepared = requests.prepare(principal, command,
					account -> principals.values().stream().anyMatch(p -> p.accountId().equals(account)), denial(connection));
				response = commands.prepared(prepared, !member);
			} else {
				principal = requirePlayerScope(connection, principal,
					type == BrowserV2RequestType.COMPUTER ? request.getString("matchId", null) : null);
				if (type == BrowserV2RequestType.COMPUTER) {
					handleComputer(connection, principal, request);
					return;
				}
				if (type == BrowserV2RequestType.SAVED_TEAM) response = teams.handle(principal.accountId(), request.set("version", 1).toString());
				else if (type == BrowserV2RequestType.CATALOG) {
					if (request.get("rosterId") == null) fields(request, "version", "type", "requestId");
					else fields(request, "version", "type", "requestId", "rosterId");
					response = request.get("rosterId") == null ? teams.browserCatalog().catalog(requestId)
						: teams.browserCatalog().catalog(requestId, request.get("rosterId").asString());
				}
				else if (type == BrowserV2RequestType.VALIDATE_TEAM) { fields(request, "version", "type", "requestId", "draft");
					if (request.get("draft").asObject().getInt("draftVersion", -1) != 2) throw new IllegalArgumentException("Unsupported draft version");
					response = teams.browserCatalog().evaluate(requestId, request.get("draft").asObject()); }
				else { fail(connection, requestId, "UNSUPPORTED_MESSAGE"); return; }
			}
			send(connection, response);
			if (type == BrowserV2RequestType.PREPARED_MATCH && "ACCEPTED".equals(response.getString("code", ""))) {
				String id = response.get("document").asObject().getString("matchId", null);
				preparationSubscriptions.put(connection, id);
				preparationCompletedAt.remove(connection);
				publisher.remove(connection);
				if (!"load".equals(request.getString("operation", ""))) preparationChanged(id, connection);
				if ("activate".equals(request.getString("operation", "")) && !response.getBoolean("duplicate", false)
					&& preparation.isComputerMatch(id)) {
					if (soakSpeed != null) publisher.computerSpeed(id, soakSpeed);
					dispatcher.advertise(id);
				}
			}
		} catch (V2PrincipalAuthenticator.Rejected rejected) { fail(connection, requestId, "AUTHENTICATION_FAILED"); }
		catch (MatchService.Failure rejected) { fail(connection, requestId, rejected.code); }
		catch (SQLException unavailable) {
			if (setupMatchId != null) new MatchPersistenceLog().rejected("setup-access", setupMatchId, requestId, unavailable);
			if (historyMatchId != null) new MatchPersistenceLog().rejected("history-read", historyMatchId, requestId, unavailable);
			fail(connection, requestId, lobbyRead && unavailable instanceof JdbcConnections.NotStarted ? "RATE_LIMITED" : "PERSISTENCE_FAILED");
		}
		catch (RuntimeException malformed) { fail(connection, requestId, "MALFORMED_MESSAGE"); }
	}

	private MatchRequests.Denial denial(BrowserConnection connection) {
		return (id, audience, code) -> publisher.authorizationDenied(connection, id, audience, code);
	}

	private AuthenticatedPrincipal requirePlayerScope(BrowserConnection connection, AuthenticatedPrincipal principal,
		String matchId) throws SQLException {
		try { return access.require(principal, ApplicationScope.PLAYER); }
		catch (MatchService.Failure denied) {
			publisher.authorizationDenied(connection, matchId, V2PublicationAuthorization.Audience.PLAYER, denied.code);
			throw denied;
		}
	}

	private String playerRole(BrowserConnection connection, AuthenticatedPrincipal principal, String matchId) throws SQLException {
		try { return access.playerRole(principal, matchId); }
		catch (MatchService.Failure denied) {
			publisher.authorizationDenied(connection, matchId, V2PublicationAuthorization.Audience.PLAYER, denied.code);
			throw denied;
		}
	}

	private void spectatorTranscript(BrowserConnection connection, AuthenticatedPrincipal principal, String matchId) throws SQLException {
		try { access.spectatorTranscript(principal, matchId); }
		catch (MatchService.Failure denied) {
			publisher.authorizationDenied(connection, matchId, V2PublicationAuthorization.Audience.SPECTATOR, denied.code);
			throw denied;
		}
	}

	private void handleComputer(BrowserConnection connection, AuthenticatedPrincipal principal, JsonObject request) throws SQLException {
		String operation = request.getString("operation", "");
		String id = request.getString("requestId", null);
		if ("speedStatus".equals(operation) || "speed".equals(operation)) {
			String matchId = request.get("matchId").asString();
			String role = playerRole(connection, principal, matchId);
			String opponent = preparation.activeComputerRole(matchId);
			boolean human = role != null && opponent != null && !opponent.equals(role);
			if ("speedStatus".equals(operation)) {
				fields(request, "version", "type", "operation", "requestId", "matchId");
				send(connection, computerResponse(id, !human ? "SPEED_UNAVAILABLE"
					: publisher.unpaced(matchId) ? "SPEED_UNPACED" : "SPEED_AVAILABLE"));
				return;
			}
			fields(request, "version", "type", "operation", "requestId", "matchId", "speed");
			if (!human || publisher.unpaced(matchId)) throw new MatchService.Failure("AUTHORIZATION");
			double speed = request.get("speed").asDouble();
			if (!new PresentationBudget().validSpeed(speed)) throw new IllegalArgumentException();
			publisher.computerSpeed(matchId, speed);
			send(connection, computerResponse(id, "ACCEPTED"));
			return;
		}
		if (!"status".equals(operation)) throw new IllegalArgumentException();
		fields(request, "version", "type", "operation", "requestId");
		send(connection, computerResponse(id, dispatcher.connected() ? "READY" : "UNAVAILABLE"));
	}

	private void handleComputerConnection(BrowserConnection connection, JsonObject request) throws SQLException {
		BrowserV2RequestType type = BrowserV2RequestType.fromWireName(request.getString("type", ""));
		String id = request.getString("requestId", null);
		if (type == BrowserV2RequestType.COMPUTER && "register".equals(request.getString("operation", ""))) {
			boolean watch = request.get("watchChanges") != null;
			boolean suspension = request.get("watchSuspension") != null;
			List<String> registerFields = new ArrayList<>(List.of("version", "type", "operation", "requestId"));
			for (String flag : List.of("watchChanges", "watchSuspension")) {
				JsonValue value = request.get(flag);
				if (value == null) continue;
				if (!JsonValue.TRUE.equals(value)) throw new IllegalArgumentException();
				registerFields.add(flag);
			}
			fields(request, registerFields.toArray(String[]::new));
			if (suspension && !watch) throw new IllegalArgumentException();
			V2PreparationService.ComputerInventory inventory = preparation.activeComputerMatches();
			List<String> activeMatches = inventory.matches();
			dispatcher.register(connection, watch, suspension, activeMatches);
			// Only correlated chunks before READY form an authoritative snapshot, including an empty list.
			if (watch) dispatcher.jobs(activeMatches, id);
			JsonObject ready = computerResponse(id, "READY");
			send(connection, ready);
			if (!watch) dispatcher.jobs(activeMatches, null);
		} else if (type == BrowserV2RequestType.SETUP) {
			String matchId = request.get("matchId").asString();
			boolean pacing = "load".equals(request.getString("operation", "")) && JsonValue.TRUE.equals(request.get("pacing"));
			if (pacing) request.remove("pacing");
			SetupApplication.HandleOutcome outcome = requests.computer(commands.play(request), denial(connection));
			JsonObject response = outcome.response();
			boolean supportsProbes = publisher.supportsComputerProbes(connection, matchId)
				|| "load".equals(request.getString("operation", "")) && request.get("seenGeneration") != null;
			if (!supportsProbes) response.remove("storageGeneration");
			LiveMatchTranscript transcript = publisher.transcript(matchId,
				response.get("state") instanceof JsonObject state ? state : new JsonObject());
			if ("ACCEPTED".equals(response.getString("code", "")) && response.get("state") instanceof JsonObject) {
				publisher.enrollComputer(connection, matchId, supportsProbes);
				if (pacing) publisher.enablePacing(connection);
				publisher.addTiming(connection, matchId, response, transcript);
			}
			send(connection, response);
			publisher.publishStopped(matchId, connection, response.getString("code", ""));
			notifyComputerOfSetupOutcome(matchId, request, outcome, true);
			if (outcome.staged()) publisher.publishPlacement(matchId, connection, outcome.placement());
			if (outcome.publish()) publisher.publish(matchId, connection, response.get("state").asObject(), transcript);
		} else { fail(connection, id, "UNSUPPORTED_MESSAGE"); }
	}

	private void notifyComputerOfSetupOutcome(String matchId, JsonObject request, SetupApplication.HandleOutcome outcome,
		boolean fromComputer) {
		try (var ignored = timing.span(BrowserRequestTiming.Phase.COMPUTER_NOTIFICATION)) {
			JsonObject response = outcome.response();
			String code = response.getString("code", "");
			if ("MATCH_ABANDONED".equals(code)) dispatcher.ended(matchId);
			else if (outcome.publish()) {
				JsonObject state = response.get("state").asObject();
				if (isSuspended(state)) {
					dispatcher.suspended(matchId);
					return;
				}
				String operation = request.getString("operation", "");
				boolean saveResumeChanged = "ACCEPTED".equals(code) && !response.getBoolean("duplicate", false)
					&& SetupApplication.SAVE_RESUME_OPERATIONS.contains(operation);
				if (saveResumeChanged && ("resumeRequest".equals(operation) || "resumeAccept".equals(operation)))
					reenlistComputerJob(matchId, request.getString("requestId", null));
				if (!fromComputer || saveResumeChanged || "concede".equals(operation) || "STALE_REVISION".equals(code)
					|| "load".equals(operation)) dispatcher.changed(matchId, state, saveResumeChanged);
				else if ("FULL_TIME".equals(state.getString("phase", null))) dispatcher.forget(matchId);
			}
		}
	}

	static boolean isSuspended(JsonObject state) {
		JsonValue save = state.get("saveResume");
		return save != null && save.isObject() && "SUSPENDED".equals(save.asObject().getString("status", null));
	}

	private void reenlistComputerJob(String matchId, String requestId) {
		if (!dispatcher.connected() || dispatcher.watches(matchId)) return;
		try {
			if (!preparation.isComputerMatch(matchId)) return;
		} catch (SQLException unavailable) {
			// The next authoritative inventory reads the committed resume state.
			new MatchPersistenceLog().rejected("computer-resume-dispatch", matchId, requestId, unavailable);
			return;
		}
		dispatcher.advertise(matchId);
	}
	private JsonObject computerResponse(String requestId, String code) {
		return new JsonObject().add("type", "computer").add("requestId", requestId).add("code", code);
	}

	private JsonObject browseDetails(MatchDocument document, JsonObject state, int spectators) {
		MatchDocument.Member computer = computers.member(document);
		String coach = computer == null ? null : computerCoach(document, computer);
		JsonObject details = new JsonObject().add("home", browseTeam(document.home.team, "Home", computer == document.home ? coach : null))
			.add("away", browseTeam(document.away.team, "Away", computer == document.away ? coach : null))
			.add("ruleset", document.home.team.ruleset).add("competition", JsonValue.NULL)
			.add("spectators", spectators);
		for (String field : Arrays.asList("phase", "half", "turn", "homeScore", "awayScore"))
			details.add(field, state == null || state.get(field) == null ? JsonValue.NULL : state.get(field));
		return details;
	}

	private JsonObject browseTeam(FrozenTeam team, String fallback, String coach) {
		String type = team.rosterId;
		try { type = JsonObject.readFrom(team.resolvedCatalogJson).getString("name", team.rosterId); }
		catch (RuntimeException unavailable) { /* Historic frozen catalog may omit a display name. */ }
		return new JsonObject().add("name", team.teamName == null || team.teamName.isEmpty() ? fallback : team.teamName)
			.add("type", type).add("teamValue", team.total)
			.add("coach", coach == null ? JsonValue.NULL : JsonValue.valueOf(coach));
	}

	private String computerCoach(MatchDocument document, MatchDocument.Member computer) {
		com.fumbbl.ffb.server.match.ComputerCoach coach = computers.coach(document);
		if (computer.team.coachName != null) return computer.team.coachName;
		return ComputerOpponentService.BUGMAN_ID.equals(coach.opponentId)
			? ComputerOpponentService.LEGACY_BUGMAN_NAME : computers.coachName(coach.opponentId);
	}

	void preparationChanged(String matchId, BrowserConnection source) {
		List<PublicationDelivery.Recipient> recipients = new ArrayList<>();
		for (BrowserConnection connection : preparationSubscriptions.keySet()) {
			if (connection == source || !matchId.equals(preparationSubscriptions.get(connection))) continue;
			AuthenticatedPrincipal principal = principals.get(connection);
			if (principal == null) continue;
			recipients.add(new PublicationDelivery.Recipient() {
				@Override public boolean enrolled() { return principals.get(connection) == principal && matchId.equals(preparationSubscriptions.get(connection)); }
				@Override public V2PublicationAuthorization.Target target() { return new V2PublicationAuthorization.Target(principal, V2PublicationAuthorization.Audience.PLAYER); }
				@Override public void send(V2PublicationAuthorization.Snapshot authorization, int slot) {
					access.publicationRole(authorization, target(), slot);
					BrowserV2Adapter.this.send(connection, new JsonObject().add("type", "preparationChanged").add("requestId", JsonValue.NULL)
						.add("code", "ACCEPTED").add("matchId", matchId), () -> access.publicationRole(authorization, target(), slot));
				}
				@Override public void unavailable(PublicationDenial reason) {
					preparationSubscriptions.remove(connection);
					fail(connection, null, reason.name());
				}
				@Override public void delayed(V2PublicationAuthorization.Snapshot authorization, int slot, V2PublicationAuthorization.Family family) {
					access.publicationRole(authorization, target(), slot);
					BrowserV2Adapter.this.send(connection, new JsonObject().add("type", "publicationDelayed").add("requestId", JsonValue.NULL)
						.add("code", "PUBLICATION_DELAYED").add("matchId", matchId).add("family", family.name()),
						() -> access.publicationRole(authorization, target(), slot));
				}
			});
		}
		delivery.publish(matchId, V2PublicationAuthorization.Family.PREPARATION, recipients, matchId.length());
	}

	private void admitLobbyRead(BrowserConnection connection, AuthenticatedPrincipal principal, ApplicationScope scope) throws SQLException {
		if (principal == null) throw new MatchService.Failure("AUTHENTICATION_REQUIRED");
		if (!lobbyReads.computeIfAbsent(connection, ignored -> new LobbyReadLimiter(readNanos)).acquire()) {
			// Even overload responses refresh authorization; do not leak a viewer's former authority.
			access.require(principal, scope);
			throw new MatchService.Failure("RATE_LIMITED");
		}
	}

	private void sendLobby(BrowserConnection connection, LobbyReadBudget budget, JsonObject response) {
		budget.response(response);
		send(connection, response);
	}

	@Override public synchronized void disconnect(BrowserConnection connection) {
		diagnostics.remove(connection);
		diagnosticProbeAt.remove(connection);
		lobbyReads.remove(connection);
		connection.diagnosticsEnabled(false);
		dispatcher.disconnect(connection);
		computerConnections.remove(connection);
		principals.remove(connection); connectionPurposes.remove(connection); preparationCompletedAt.remove(connection); publisher.disconnect(connection); preparationSubscriptions.remove(connection);
	}
	private synchronized void providerRejected(ProviderSessionRejection observation) {
		for (BrowserConnection connection : new ArrayList<>(principals.keySet())) {
			if (!observation.rejects(principals.get(connection))) continue;
			retire(connection, "AUTHENTICATION_REQUIRED", "Authentication rejected");
		}
	}

	private void retire(BrowserConnection connection, String code, String reason) {
		retired.add(connection);
		disconnect(connection);
		try { fail(connection, null, code); } catch (RuntimeException ignored) { /* Already disconnected. */ }
		try { connection.close(1008, reason); } catch (RuntimeException ignored) { /* Continue retiring peers. */ }
	}

	/** The preparation inventory poll also supplies liveness; active matches have no elapsed-time limit. */
	private boolean expirePreparation(BrowserConnection connection) throws SQLException {
		String id = preparationSubscriptions.get(connection);
		if (!"preparation".equals(connectionPurposes.get(connection)) || id == null) return false;
		access.playerRole(principals.get(connection), id);
		MatchDocument document = setup.browseDocument(id);
		if (document.lifecycle != MatchDocument.Lifecycle.COMPLETED) { preparationCompletedAt.remove(connection); return false; }
		Long completedAt = preparationCompletedAt.get(connection);
		if (completedAt == null) {
			completedAt = setup.completedAt(document);
			preparationCompletedAt.put(connection, completedAt);
		}
		if (clock.millis() - completedAt < 15 * 60 * 1000L) return false;
		fail(connection, null, "PREPARATION_EXPIRED");
		retired.add(connection);
		disconnect(connection);
		connection.close(1000, "Match preparation retention ended");
		return true;
	}
	private void send(BrowserConnection connection, JsonObject response) {
		send(connection, response, () -> { });
	}
	private void send(BrowserConnection connection, JsonObject response, Runnable admission) {
		String message;
		try (BrowserRequestTiming.Scope ignored = timing.span(BrowserRequestTiming.Phase.RESPONSE_SERIALIZE)) { message = response.set("version", 2).toString(); }
		timing.reply(connection, response, () -> {
			admission.run();
			if ("matchRecordPage".equals(response.getString("type", null))
				|| "matchTranscript".equals(response.getString("type", null)) && publisher.usesLiveTranscript(connection))
				connection.sendRecordPage(message);
			else connection.send(message);
		});
	}
	private void enableDiagnosticsReplies(BrowserConnection connection) {
		try {
			if (diagnosticsAllowed && diagnostics.contains(connection) && principals.containsKey(connection)
				&& principals.get(connection).expiresAtMillis() > clock.millis()) timing.enableReplies(connection);
		} catch (RuntimeException unavailable) { /* A diagnostic clock must not change gameplay. */ }
	}
	private void fail(BrowserConnection connection, String id, String code) {
		send(connection, new JsonObject().add("type", "error").add("requestId", id == null ? JsonValue.NULL : JsonValue.valueOf(id)).add("code", code));
	}
	private void fields(JsonObject request, String... allowed) {
		if (request.size() != allowed.length || !new HashSet<>(request.names()).equals(new HashSet<>(Arrays.asList(allowed)))) throw new IllegalArgumentException();
	}
}
