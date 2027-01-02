package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.match.command.HistoryQuery;
import com.fumbbl.ffb.server.match.command.PreparationCommand;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.sql.SQLException;
import java.util.function.Predicate;

/** Synchronous application entry points. Every invocation uses the current worker deadline. */
public final class MatchRequests {
	private final V2MatchAccess access;
	private final SetupApplication setup;
	private final MatchService matches;
	private final V2PreparationService preparation;

	public MatchRequests(V2MatchAccess access, SetupApplication setup, MatchService matches, V2PreparationService preparation) {
		this.access = access;
		this.setup = setup;
		this.matches = matches;
		this.preparation = preparation;
	}

	/** The application reports lost authority. Only transport knows which enrollment to remove. */
	@FunctionalInterface
	public interface Denial {
		void denied(String matchId, V2PublicationAuthorization.Audience audience, String code);
	}

	private String role(AuthenticatedPrincipal principal, String id, Denial denial) throws SQLException {
		try {
			String role = access.playerRole(principal, id);
			if (role == null) throw new MatchService.Failure("NOT_FOUND");
			return role;
		} catch (MatchService.Failure failure) {
			denial.denied(id, V2PublicationAuthorization.Audience.PLAYER, failure.code);
			throw failure;
		}
	}

	private AuthenticatedPrincipal player(AuthenticatedPrincipal principal, String id, Denial denial) throws SQLException {
		try { return access.require(principal, ApplicationScope.PLAYER); }
		catch (MatchService.Failure failure) {
			denial.denied(id, V2PublicationAuthorization.Audience.PLAYER, failure.code);
			throw failure;
		}
	}

	public PreparationResult prepare(AuthenticatedPrincipal principal, PreparationCommand command,
		Predicate<String> connected, Denial denial) throws SQLException {
		String matchId = command instanceof PreparationCommand.ForMember member ? member.matchId() : null;
		principal = player(principal, matchId, denial);
		return switch (command) {
			case PreparationCommand.Load load -> {
				String owner = role(principal, load.matchId(), denial);
				try {
					yield PreparationResult.accepted(load.requestId(), owner, matches.load(owner, load.matchId()));
				} catch (MatchService.Failure failure) {
					yield PreparationResult.rejected(load.requestId(), failure.code);
				} catch (SQLException failure) {
					yield PreparationResult.rejected(load.requestId(), "PERSISTENCE_FAILED");
				} catch (RuntimeException failure) {
					yield PreparationResult.rejected(load.requestId(), "INVALID_REQUEST");
				}
			}
			case PreparationCommand.Activate activate -> {
				String owner = role(principal, activate.matchId(), denial);
				if (activate.expectedRevision() < 1 || activate.expectedRevision() == Integer.MAX_VALUE)
					yield PreparationResult.rejected(activate.requestId(), "INVALID_REQUEST");
				yield setup.activate(owner, activate);
			}
			case PreparationCommand.Release release -> {
				String id = release.matchId();
				role(principal, id, denial);
				if (preparation.isComputerMatch(id)) throw new MatchService.Failure("RELEASE_NOT_PERMITTED");
				String opponent = access.opponentAccount(principal, id);
				yield preparation.releaseAbandoned(principal.accountId(), id, release.requestId(),
					opponent != null && !connected.test(opponent));
			}
			case PreparationCommand.ForAccount account -> preparation.handle(principal.accountId(), account);
		};
	}

	/** Operation arguments belong to the native decision. Keep the original number for canonical receipt identity. */
	public record Play(String requestId, String matchId, String operation, JsonValue expectedRevision, JsonObject arguments) {
		JsonObject decision() {
			// The stored digest includes the historical R2 header, even for a request arriving over V2.
			var decision = new JsonObject().add("version", 1).add("type", "setup").add("requestId", requestId)
				.add("matchId", matchId).add("operation", operation);
			if (expectedRevision != null) decision.add("expectedRevision", expectedRevision);
			for (var argument : arguments) decision.add(argument.getName(), argument.getValue());
			return decision;
		}
	}

	public SetupApplication.HandleOutcome play(AuthenticatedPrincipal principal, Play command, boolean supportsChanges,
		Denial denial) throws SQLException {
		String owner = role(principal, command.matchId(), denial);
		if (!supportsChanges) throw new MatchService.Failure("RELOAD_REQUIRED");
		return setup.handlePlayerWithOutcome(owner, command.decision(), principal.accountId());
	}

	/** Called only on the authenticated computer service channel. Check membership again even for probes. */
	public SetupApplication.HandleOutcome computer(Play command, Denial denial) throws SQLException {
		String owner = preparation.computerMembershipRole(command.matchId());
		if (owner == null) {
			denial.denied(command.matchId(), V2PublicationAuthorization.Audience.COMPUTER, "NOT_FOUND");
			throw new MatchService.Failure("NOT_FOUND");
		}
		return setup.handleComputerWithOutcome(owner, command.decision());
	}

	public MatchResultJson.Result result(AuthenticatedPrincipal principal, MatchResultJson.Query query, Denial denial) throws SQLException {
		String owner = role(principal, query.matchId(), denial);
		return new MatchResultJson().read(setup, owner, query);
	}

	public JsonObject history(AuthenticatedPrincipal principal, HistoryQuery query, Denial denial) throws SQLException {
		String id = query.matchId();
		SetupApplication.HistoryReadAccess reader = () -> role(principal, id, denial);
		try { reader.check(); }
		catch (MatchService.Failure failure) {
			if (!"NOT_FOUND".equals(failure.code) && !"AUTHORIZATION".equals(failure.code)) throw failure;
			reader = () -> {
				try { access.spectatorTranscript(principal, id); }
				catch (MatchService.Failure denied) {
					denial.denied(id, V2PublicationAuthorization.Audience.SPECTATOR, denied.code);
					throw denied;
				}
			};
			reader.check();
		}
		try {
			return switch (query.kind()) {
				case SEEK -> setup.seekMatchRecords(id, query.revision(), query.limit());
				case RECORDS -> setup.matchRecordPage(id, query.revision(), query.limit());
				case LIVE_TRANSCRIPT -> setup.authorizedTranscriptPage(id, query.revision(), query.limit(), reader);
				case TRANSCRIPT -> setup.transcriptPage(id, query.revision(), query.limit());
			};
		} catch (MatchService.Failure failure) {
			MatchRecovery.Contract.RECORD.rejected(failure);
			if ("RECOVERY_UNSUPPORTED".equals(failure.code)
				&& (query.kind() == HistoryQuery.Kind.SEEK || query.kind() == HistoryQuery.Kind.RECORDS))
				throw new MatchService.Failure("REPLAY_UNSUPPORTED");
			throw failure;
		}
	}
}
