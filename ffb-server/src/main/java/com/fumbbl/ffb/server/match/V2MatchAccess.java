package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.match.worker.WorkerTask;
import com.fumbbl.ffb.server.match.worker.WorkerTiming;

import com.eclipsesource.json.JsonObject;

import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;

/** Authorization-before-read boundary for the separately versioned browser runtime. */
public final class V2MatchAccess {
	/** A best-effort push cannot fit this task; it supplies no evidence of recipient revocation. */
	public static final class PublicationDeferred extends RuntimeException {
		private PublicationDeferred() { super("Publication request budget exhausted"); }
	}
	public enum PublicationDenial { AUTHENTICATION_REQUIRED, VIEW_UNAVAILABLE }

	private final MatchMembershipRepository memberships;
	private final V2PrincipalDirectory directory;
	private final Clock clock;

	public V2MatchAccess(MatchMembershipRepository memberships, V2PrincipalDirectory directory, Clock clock) {
		this.memberships = memberships; this.directory = directory; this.clock = clock;
	}

	public PublicationDenial publicationDenial(Exception failure) {
		return failure instanceof MatchService.Failure denied && PublicationDenial.AUTHENTICATION_REQUIRED.name().equals(denied.code)
			? PublicationDenial.AUTHENTICATION_REQUIRED : PublicationDenial.VIEW_UNAVAILABLE;
	}

	/** @throws PublicationDeferred when the task budget is exhausted; retain enrollment and retry with fresh authorization. */
	public V2PublicationAuthorization.Snapshot publication(String matchId, V2PublicationAuthorization.Family family,
		List<V2PublicationAuthorization.Target> targets) throws SQLException, PublicationDeferred {
		if (targets.size() > V2PublicationAuthorization.MAX_TARGETS) throw new MatchService.Failure("VIEW_UNAVAILABLE");
		if (targets.isEmpty()) return new V2PublicationAuthorization.Snapshot(Map.of());
		requirePublicationBudget();
		try (WorkerTiming.Scope ignored = WorkerTask.timing().span(WorkerTiming.Phase.LOCAL_AUTHORIZATION)) {
			V2PublicationAuthorization.Snapshot snapshot = directory.authorizePublication(matchId, family, List.copyOf(targets));
			if (snapshot == null) throw new SQLException("Local publication authorization is unavailable");
			return snapshot;
		}
	}

	/** Recheck expiry immediately before enqueueing; a batch read never extends the original token.
	 * @throws PublicationDeferred when the task budget is exhausted, without evidence of recipient denial.
	 * @throws MatchService.Failure when local authorization or token expiry denies delivery.
	 */
	public String publicationRole(V2PublicationAuthorization.Snapshot snapshot, V2PublicationAuthorization.Target target, int slot) throws PublicationDeferred {
		if (snapshot == null) throw new MatchService.Failure("VIEW_UNAVAILABLE");
		requirePublicationToken(target);
		String role = snapshot.role(slot);
		boolean allowed = switch (target.audience()) {
			case SPECTATOR -> "spectator".equals(role);
			case PLAYER -> "home".equals(role) || "away".equals(role);
			case COMPUTER -> "away".equals(role);
		};
		if (!allowed) throw new MatchService.Failure("VIEW_UNAVAILABLE");
		requirePublicationBudget();
		return role;
	}

	/** Checks the token and deadline for a staged push to an already authorized live viewer. */
	public void requireStagedPublication(V2PublicationAuthorization.Target target) throws PublicationDeferred {
		requirePublicationToken(target);
		requirePublicationBudget();
	}

	private void requirePublicationToken(V2PublicationAuthorization.Target target) {
		if (target.principal() != null && target.principal().expiresAtMillis() <= clock.millis()) {
			throw new MatchService.Failure(PublicationDenial.AUTHENTICATION_REQUIRED.name());
		}
	}

	private void requirePublicationBudget() {
		if (WorkerTask.expired()) throw new PublicationDeferred();
	}

	/** Resolves the only engine role a player path may use after scope and membership checks. */
	public String playerRole(AuthenticatedPrincipal principal, String matchId) throws SQLException {
		principal = require(principal, ApplicationScope.PLAYER);
		MatchMembership membership = memberships.find(matchId, principal.accountId());
		if (membership == null || !matchId.equals(membership.matchId) || !principal.accountId().equals(membership.accountId))
			throw new MatchService.Failure("NOT_FOUND");
		return membership.role;
	}

	/** Authorizes a spectator snapshot without revealing unregistered or non-visible match identifiers. */
	public void spectatorSnapshot(AuthenticatedPrincipal principal, String matchId) throws SQLException {
		require(principal, ApplicationScope.SPECTATOR);
		if (!memberships.isActive(matchId)) throw new MatchService.Failure("NOT_FOUND");
	}

	/** Public history remains readable after full time for a registered match. */
	public void spectatorTranscript(AuthenticatedPrincipal principal, String matchId) throws SQLException {
		require(principal, ApplicationScope.SPECTATOR);
		if (!memberships.hasMatch(matchId)) throw new MatchService.Failure("NOT_FOUND");
	}

	/** Browse is scope-gated before the first visibility read and returns only v2-registered matches. */
	public String opponentAccount(AuthenticatedPrincipal principal, String matchId) throws SQLException {
		if (!"home".equals(playerRole(principal, matchId))) throw new MatchService.Failure("AUTHORIZATION");
		return memberships.accountForRole(matchId, "away");
	}

	public List<String> browse(AuthenticatedPrincipal principal) throws SQLException {
		require(principal, ApplicationScope.SPECTATOR);
		return memberships.activeMatches();
	}

	/** Account-scoped, keyset-paged inventory, including preparations that are not activated yet. */
	public List<MatchMembership> currentMatches(AuthenticatedPrincipal principal, String afterMatchId) throws SQLException {
		principal = require(principal, ApplicationScope.PLAYER);
		return memberships.unfinishedMatches(principal.accountId(), afterMatchId);
	}

	/** Verify the committed expiry before recording this participant's first acknowledgement. */
	public void acknowledgeExpired(AuthenticatedPrincipal principal, String matchId, SetupApplication setup) throws SQLException {
		String account = require(principal, ApplicationScope.PLAYER).accountId();
		Boolean acknowledged = memberships.acknowledged(matchId, account);
		if (acknowledged == null) throw new MatchService.Failure("NOT_FOUND");
		if (acknowledged) return;
		LobbyReadBudget budget = new LobbyReadBudget();
		List<String> ids = List.of(matchId);
		Map<String, MatchDocument> documents = setup.browseDocuments(ids, budget);
		MatchDocument document = documents.get(matchId);
		if (document == null) throw new MatchService.Failure("NOT_FOUND");
		if (document.lifecycle != MatchDocument.Lifecycle.ACTIVATED) throw new MatchService.Failure("MATCH_NOT_EXPIRED");
		long now = clock.millis();
		JsonObject state = setup.currentMatchStates(ids, documents, now, budget).get(matchId);
		if (state == null) throw new MatchService.Failure("PERSISTENCE_FAILED");
		if (!state.getBoolean("expired", false)) throw new MatchService.Failure("MATCH_NOT_EXPIRED");
		budget.check();
		try { memberships.acknowledge(matchId, account, now); }
		catch (MatchMembershipRepository.OutcomeUnknown failure) { throw new MatchService.Failure("ACKNOWLEDGEMENT_OUTCOME_UNKNOWN"); }
	}

	public AuthenticatedPrincipal require(AuthenticatedPrincipal principal, ApplicationScope scope) throws SQLException {
		try (WorkerTiming.Scope ignored = WorkerTask.timing().span(WorkerTiming.Phase.AUTHORIZATION)) {
			if (principal == null || principal.expiresAtMillis() <= clock.millis()) throw new MatchService.Failure("AUTHENTICATION_REQUIRED");
			AuthenticatedPrincipal refreshed;
			try { refreshed = principal.refreshedBy(directory.reauthorize(principal)); }
			catch (V2PrincipalAuthenticator.Rejected rejected) { throw new MatchService.Failure("AUTHENTICATION_REQUIRED"); }
			if (refreshed.expiresAtMillis() <= clock.millis()) throw new MatchService.Failure("AUTHENTICATION_REQUIRED");
			if (!refreshed.hasScope(scope)) throw new MatchService.Failure("AUTHORIZATION");
			return refreshed;
		}
	}
}
