package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.BrowserRequestTiming;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import com.google.firebase.auth.UserRecord;

import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Firebase verifies revocation at authentication. Requests check expiry and local permissions. */
public final class FirebaseV2PrincipalAuthenticator implements V2PrincipalAuthenticator, AutoCloseable {
	private final BrowserRequestTiming timing = new BrowserRequestTiming();
	private final Clock clock;
	private final FirebaseAuth auth;
	private final String projectId;
	private final V2PrincipalDirectory principals;
	private final FirebaseProviderRuntime provider;
	private Consumer<ProviderSessionRejection> rejectionObserver = ignored -> { };

	public FirebaseV2PrincipalAuthenticator(String projectId, V2PrincipalDirectory principals) {
		if (projectId == null || projectId.isEmpty() || principals == null) throw new IllegalArgumentException("project and principal directory are required");
		this.projectId = projectId; this.principals = principals;
		this.clock = Clock.systemUTC();
		this.provider = new FirebaseProviderRuntime(projectId); this.auth = provider.auth;
	}

	FirebaseV2PrincipalAuthenticator(FirebaseAuth auth, String projectId, V2PrincipalDirectory principals) {
		this(auth, projectId, principals, Clock.systemUTC(), System::nanoTime);
	}

	FirebaseV2PrincipalAuthenticator(FirebaseAuth auth, String projectId, V2PrincipalDirectory principals, Clock clock, LongSupplier nanos) {
		this(new FirebaseProviderRuntime(auth, nanos), projectId, principals, clock);
	}

	FirebaseV2PrincipalAuthenticator(FirebaseProviderRuntime provider, String projectId, V2PrincipalDirectory principals, Clock clock) {
		if (provider == null || provider.auth == null || projectId == null || projectId.isEmpty() || principals == null) throw new IllegalArgumentException("auth, project and principal directory are required");
		this.provider = provider; this.auth = provider.auth; this.projectId = projectId; this.principals = principals;
		this.clock = clock;
	}

	@Override public AuthenticatedPrincipal authenticate(String bearer) throws Rejected {
		FirebaseProviderCircuitBreaker.Lease lease = null;
		FirebaseProviderTransport.Operation operation = null;
		VerifiedIdentity verified = null;
		long revokedBefore = 0;
		try {
			lease = provider.breaker.acquire();
			operation = provider.transport.begin();
			FirebaseToken token;
			try (FirebaseProviderTransport.Operation scope = operation;
				BrowserRequestTiming.Scope ignored = timing.span(BrowserRequestTiming.Phase.FIREBASE_LOOKUP)) {
				// Retain only trusted metadata before revocation can reject. A later key-cache
				// refresh must not prevent retirement of an explicitly rejected session.
				verified = identity(auth.verifyIdToken(bearer, false));
				try {
					token = auth.verifyIdToken(bearer, true);
				} catch (Exception failure) {
					if (provider.errors.identityRejection(failure) == FirebaseProviderFailure.IdentityRejection.TOKEN_REVOKED) {
						revokedBefore = revocationCutoff(verified, lease);
					}
					throw failure;
				}
			} catch (Exception failure) {
				provider.failedCredential(failure);
				if (provider.errors.isAvailabilityFailure(failure)) lease.unavailable();
				throw failure;
			}
			try { operation.requireCompleted(); } catch (FirebaseProviderFailure failure) { lease.unavailable(); throw failure; }
			VerifiedIdentity identity = identity(token);
			lease.success();
			return authenticateIdentity(identity);
		} catch (Exception failure) {
			if (operation != null) diagnostic("provider_operation", "http_" + operation.attempts() + "_responses_" + operation.statuses().size() + "_ms_" + operation.elapsedMillis());
			FirebaseProviderFailure transportFailure = provider.errors.transportFailure(failure);
			if (transportFailure != null) diagnostic("provider_transport", transportFailure.kind().name() + "_" + transportFailure.status());
			Throwable root = failure;
			for (int depth = 0; root.getCause() != null && depth < 31; depth++) root = root.getCause();
			diagnostic("provider_cause", root.getClass().getSimpleName());
			// A failed initial verification must also invalidate an already-known session. This
			// verification is local-only: without an active transport scope no key I/O can start.
			try {
				VerifiedIdentity known = verified == null ? identity(auth.verifyIdToken(bearer, false)) : verified;
				observe(known, provider.errors.identityRejection(failure), revokedBefore);
			} catch (Exception ignored) { /* Untrusted input supplies no rejection observation. */ }
			diagnostic("provider", failure instanceof FirebaseAuthException firebase && firebase.getErrorCode() != null
				? firebase.getErrorCode().name() : failure.getClass().getSimpleName());
			throw new Rejected();
		} finally {
			if (operation != null) operation.close();
			if (lease != null) lease.close();
		}
	}

	private VerifiedIdentity identity(FirebaseToken token) throws Rejected {
		try {
			String issuer = "https://securetoken.google.com/" + projectId;
			Object audience = token.getClaims().get("aud"); Object claimedIssuer = token.getClaims().get("iss"); Object expires = token.getClaims().get("exp"); Object authenticationTime = token.getClaims().get("auth_time");
			if (!issuer.equals(claimedIssuer) || !projectId.equals(audience) || token.getUid() == null || token.getUid().isEmpty() || !(expires instanceof Number) || !(authenticationTime instanceof Number)) {
				diagnostic("claims", "rejected");
				throw new Rejected();
			}
			long expiration = ((Number) expires).longValue() * 1000L;
			long authenticatedAt = ((Number) authenticationTime).longValue() * 1000L;
			if (expiration <= clock.millis() || authenticatedAt < 1 || authenticatedAt > expiration) {
				diagnostic("time_claims", "rejected");
				throw new Rejected();
			}
			return new VerifiedIdentity(issuer, token.getUid(), expiration, authenticatedAt);
		} catch (Rejected rejected) {
			throw rejected;
		} catch (Exception failure) {
			diagnostic("claims", failure.getClass().getSimpleName());
			throw new Rejected();
		}
	}

	private AuthenticatedPrincipal authenticateIdentity(VerifiedIdentity identity) throws Rejected {
		try {
			AuthenticatedPrincipal principal = principals.authenticate(identity);
			if (principal == null || principal.expiresAtMillis() <= clock.millis()) throw new Rejected();
			return principal;
		} catch (SQLException failure) {
			diagnostic("principal_directory_sql", "state_" + failure.getSQLState() + "_" + failure.getClass().getSimpleName());
			throw new Rejected();
		} catch (Rejected rejected) {
			diagnostic("principal_directory", "rejected");
			throw rejected;
		} catch (Exception failure) {
			diagnostic("principal_directory", failure.getClass().getSimpleName());
			throw new Rejected();
		}
	}

	private static void diagnostic(String stage, String code) {
		if (!Boolean.getBoolean("ffb.v2.auth.diagnostics")) return;
		String safeCode = code == null ? "unspecified" : code.replaceAll("[^A-Za-z0-9_.-]", "_");
		if (safeCode.length() > 64) safeCode = safeCode.substring(0, 64);
		System.err.println("FFB_V2_AUTH_DIAGNOSTIC stage=" + stage + " code=" + safeCode);
	}

	@Override public AuthenticatedPrincipal reauthorize(AuthenticatedPrincipal principal) throws Rejected {
		try {
			if (principal == null || !("https://securetoken.google.com/" + projectId).equals(principal.issuer())
				|| principal.subject() == null || principal.authenticationTimeMillis() < 1
				|| principal.expiresAtMillis() <= clock.millis()) throw new Rejected();
			AuthenticatedPrincipal current;
			try (BrowserRequestTiming.Scope ignored = timing.span(BrowserRequestTiming.Phase.LOCAL_AUTHORIZATION)) {
				current = principals.reauthorize(principal);
			}
			if (current == null || principal.expiresAtMillis() <= clock.millis()) throw new Rejected();
			return current;
		} catch (Rejected rejected) {
			throw rejected;
		} catch (Exception failure) {
			throw new Rejected();
		}
	}

	@Override public void close() throws Exception { provider.close(); }
	@Override public void observeProviderRejection(Consumer<ProviderSessionRejection> observer) {
		if (observer == null) throw new IllegalArgumentException("Provider rejection observer required");
		rejectionObserver = observer;
	}

	// The SDK reports revocation without its timestamp. Use the same operation, deadline and breaker lease.
	private long revocationCutoff(VerifiedIdentity identity, FirebaseProviderCircuitBreaker.Lease lease) {
		try {
			UserRecord user = auth.getUser(identity.subject);
			if (user == null) return 0;
			if (user.isDisabled()) return Long.MAX_VALUE;
			return user.getTokensValidAfterTimestamp();
		} catch (Exception failure) {
			provider.failedCredential(failure);
			if (provider.errors.isAvailabilityFailure(failure)) lease.unavailable();
			return switch (provider.errors.identityRejection(failure)) {
				case USER_DISABLED, USER_NOT_FOUND -> Long.MAX_VALUE;
				default -> 0;
			};
		}
	}

	private void observe(VerifiedIdentity identity, FirebaseProviderFailure.IdentityRejection reason, long revokedBefore) {
		if (reason == FirebaseProviderFailure.IdentityRejection.NONE) return;
		long before = reason == FirebaseProviderFailure.IdentityRejection.TOKEN_REVOKED
			? Math.max(identity.authenticationTimeMillis + 1, revokedBefore) : Long.MAX_VALUE;
		rejectionObserver.accept(new ProviderSessionRejection(identity.issuer, identity.subject, before));
	}

	/** Refreshes local lifecycle and scope state without provider I/O. */
	public V2PrincipalDirectory liveDirectory() {
		return new V2PrincipalDirectory() {
			@Override public Snapshot authorizePublication(String matchId, Family family, List<Target> targets) throws SQLException {
				return principals.authorizePublication(matchId, family, targets);
			}
			@Override public AuthenticatedPrincipal authenticate(VerifiedIdentity identity) throws SQLException, Rejected { return principals.authenticate(identity); }
			@Override public AuthenticatedPrincipal reauthorize(AuthenticatedPrincipal principal) throws SQLException, Rejected {
				return FirebaseV2PrincipalAuthenticator.this.reauthorize(principal);
			}
		};
	}
}
