package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.BrowserConnection;
import com.fumbbl.ffb.server.local.BrowserSavedTeamJson;
import com.fumbbl.ffb.server.local.BrowserV2Adapter;

import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import com.eclipsesource.json.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FirebaseV2PrincipalAuthenticatorTest {
	private static final String PROJECT = "browser-project";

	@Test void oneThousandRequestsRefreshOnlyLocalAuthorityAndRejectTheNextPermissionChange() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken token = token("firebase-subject", 1900000000L);
		when(auth.verifyIdToken("bearer", false)).thenReturn(token);
		when(auth.verifyIdToken("bearer", true)).thenReturn(token);
		Directory directory = new Directory();
		Clock clock = mock(Clock.class);
		when(clock.millis()).thenReturn(1_800_000_000_000L);
		var verifier = new FirebaseV2PrincipalAuthenticator(auth, PROJECT, directory, clock, System::nanoTime);
		var access = new V2MatchAccess(null, verifier.liveDirectory(), clock);
		var adapter = new BrowserV2Adapter(verifier, access, mock(SetupApplication.class), mock(MatchService.class),
			mock(V2PreparationService.class), mock(BrowserSavedTeamJson.class));
		Session session = new Session();
		session.authenticate(adapter, "play", "bearer");
		assertEquals("ACCEPTED", session.code);
		clearInvocations(auth);
		for (int index = 0; index < 1000; index++) {
			assertEquals("ACCEPTED", session.configure(adapter, index));
		}
		assertEquals(1000, directory.reauthorizeCalls);
		directory.disabled = true;
		assertEquals("AUTHENTICATION_REQUIRED", session.configure(adapter, 1000));
		directory.disabled = false;
		directory.removeSpectator = true;
		assertEquals("AUTHORIZATION", session.configure(adapter, 1001));
		assertEquals(1002, directory.reauthorizeCalls);
		verifyNoInteractions(auth);
	}

	@Test void tokenExpiringDuringLocalRefreshCannotAuthorizeTheRequest() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		Clock clock = mock(Clock.class);
		when(clock.millis()).thenReturn(9999L, 10000L);
		var verifier = new FirebaseV2PrincipalAuthenticator(auth, PROJECT, new Directory(), clock, System::nanoTime);
		var session = new FirebaseProviderProbe(null).principal(PROJECT, "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "subject", 100, 10000);
		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.reauthorize(session));
		verifyNoInteractions(auth);
	}

	@Test void outageBlocksAuthenticationButExistingSessionWorksUntilExpiry() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken token = token("firebase-subject", 1900000000L);
		when(auth.verifyIdToken("bearer", false)).thenReturn(token);
		when(auth.verifyIdToken("bearer", true)).thenReturn(token).thenThrow(new IllegalStateException(new java.io.IOException()));
		Clock clock = mock(Clock.class);
		when(clock.millis()).thenReturn(1_800_000_000_000L);
		var verifier = new FirebaseV2PrincipalAuthenticator(auth, PROJECT, new Directory(), clock, System::nanoTime);
		verifier.observeProviderRejection(rejection -> { throw new AssertionError("Outage retired a session"); });
		var access = new V2MatchAccess(null, verifier.liveDirectory(), clock);
		AuthenticatedPrincipal session = verifier.authenticate("bearer");
		for (int attempt = 0; attempt < 4; attempt++) {
			assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate("bearer"));
		}
		verify(auth, times(4)).verifyIdToken("bearer", true);
		clearInvocations(auth);
		when(clock.millis()).thenReturn(session.expiresAtMillis() - 1);
		assertEquals(session, access.require(session, ApplicationScope.SPECTATOR));
		when(clock.millis()).thenReturn(session.expiresAtMillis());
		assertEquals("AUTHENTICATION_REQUIRED", assertThrows(MatchService.Failure.class,
			() -> access.require(session, ApplicationScope.SPECTATOR)).code);
		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.reauthorize(session));
		verifyNoInteractions(auth);
	}

	@Test void revokedRenewalRetiresBothPlayAndPreparationConnections() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken token = token("firebase-subject", 1900000000L);
		when(auth.verifyIdToken(anyString(), eq(false))).thenReturn(token);
		when(auth.verifyIdToken(anyString(), eq(true))).thenReturn(token);
		var verifier = new FirebaseV2PrincipalAuthenticator(auth, PROJECT, new Directory());
		var adapter = new BrowserV2Adapter(verifier, new V2MatchAccess(null, verifier.liveDirectory(), Clock.systemUTC()),
			mock(SetupApplication.class), mock(MatchService.class), mock(V2PreparationService.class), mock(BrowserSavedTeamJson.class));
		Session play = new Session(), preparation = new Session(), renewal = new Session();
		play.authenticate(adapter, "play", "first");
		preparation.authenticate(adapter, "preparation", "second");
		assertEquals("ACCEPTED", play.code);
		assertEquals("ACCEPTED", preparation.code);
		FirebaseAuthException revoked = mock(FirebaseAuthException.class);
		when(revoked.getAuthErrorCode()).thenReturn(AuthErrorCode.REVOKED_ID_TOKEN);
		doThrow(revoked).when(auth).verifyIdToken("renewal", true);
		renewal.authenticate(adapter, "play", "renewal");
		assertEquals("AUTHENTICATION_FAILED", renewal.code);
		verify(auth, times(3)).verifyIdToken(anyString(), eq(true));
		for (Session peer : new Session[] {play, preparation}) {
			assertEquals("VIEW_UNAVAILABLE", peer.code);
			assertEquals(1008, peer.closed);
			peer.authenticate(adapter, "play", "retry");
			assertEquals("VIEW_UNAVAILABLE", peer.code);
		}
	}

	private static final class Session implements BrowserConnection {
		String code;
		int closed;
		@Override public void send(String message) { code = JsonObject.readFrom(message).getString("code", ""); }
		@Override public void close(int status, String reason) { closed = status; }
		String configure(BrowserV2Adapter adapter, int index) {
			code = null;
			adapter.receive(this, new JsonObject().add("version", 2).add("type", "diagnostics").add("requestId", "test-" + index)
				.add("operation", "configure").add("enabled", false).toString());
			return code;
		}
		void authenticate(BrowserV2Adapter adapter, String purpose, String bearer) {
			adapter.receive(this, new JsonObject().add("version", 2).add("type", "authenticate").add("requestId", bearer)
				.add("bearer", bearer).add("purpose", purpose).toString());
		}
	}

	@Test void devAndProdCredentialsAreRejectedAcrossProjectsBeforeAccountCreation() throws Exception {
		String[] projects = {"dev-moles-under-the-pitch-org", "molesunderthepitch-dotorg"};
		for (int index = 0; index < projects.length; index++) {
			String expected = projects[index]; String foreign = projects[1 - index];
			for (boolean foreignIssuer : new boolean[] {false, true}) {
				FirebaseAuth auth = mock(FirebaseAuth.class); FirebaseToken token = token("synthetic-subject", 1900000000L);
				Map<String, Object> claims = new HashMap<>(token.getClaims());
				claims.put("aud", foreignIssuer ? expected : foreign);
				claims.put("iss", "https://securetoken.google.com/" + (foreignIssuer ? foreign : expected));
				when(token.getClaims()).thenReturn(claims); when(auth.verifyIdToken("synthetic", true)).thenReturn(token);
				when(auth.verifyIdToken("synthetic", false)).thenReturn(token);
				Directory directory = new Directory();
				assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> new FirebaseV2PrincipalAuthenticator(auth, expected, directory).authenticate("synthetic"));
				assertEquals(0, directory.authenticateCalls);
			}
		}
	}

	@Test void verifiesRevocationAndPassesOnlyValidatedIdentityToDirectory() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken token = token("firebase-subject", 1900000000L);
		when(auth.verifyIdToken("bearer", true)).thenReturn(token);
		when(auth.verifyIdToken("bearer", false)).thenReturn(token);
		Directory directory = new Directory();

		new FirebaseV2PrincipalAuthenticator(auth, PROJECT, directory).authenticate("bearer");

		verify(auth).verifyIdToken("bearer", true);
		assertEquals(1, directory.authenticateCalls);
		assertEquals("https://securetoken.google.com/" + PROJECT, directory.identity.issuer);
		assertEquals("firebase-subject", directory.identity.subject);
		assertEquals(1900000000000L, directory.identity.expiresAtMillis);
	}

	@Test void rejectsInvalidProviderClaimsWithoutCallingDirectoryOrCreatingAccount() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken token = token("firebase-subject", 1900000000L);
		when(token.getClaims()).thenReturn(new HashMap<String, Object>());
		when(auth.verifyIdToken(anyString(), eq(true))).thenReturn(token);
		when(auth.verifyIdToken(anyString(), eq(false))).thenReturn(token);
		Directory directory = new Directory();

		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> new FirebaseV2PrincipalAuthenticator(auth, PROJECT, directory).authenticate("bad"));

		assertEquals(0, directory.authenticateCalls);
		assertEquals(0, directory.reauthorizeCalls);
	}

	@Test void propagatesDirectoryRejectionWithoutRetryingOrCreatingAccount() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken token = token("firebase-subject", 1900000000L);
		when(auth.verifyIdToken("bearer", true)).thenReturn(token);
		when(auth.verifyIdToken("bearer", false)).thenReturn(token);
		Directory directory = new Directory(); directory.rejectAuthentication = true;

		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> new FirebaseV2PrincipalAuthenticator(auth, PROJECT, directory).authenticate("bearer"));

		assertEquals(1, directory.authenticateCalls);
		assertEquals(0, directory.reauthorizeCalls);
	}

	@Test void providerDiagnosticsAreOptInAndNeverIncludeBearer() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseAuthException failure = mock(FirebaseAuthException.class);
		when(failure.getErrorCode()).thenReturn(com.google.firebase.ErrorCode.INVALID_ARGUMENT);
		when(auth.verifyIdToken("synthetic-secret-bearer", true)).thenThrow(failure);
		when(auth.verifyIdToken("synthetic-secret-bearer", false)).thenThrow(failure);
		Directory directory = new Directory();
		String previous = System.getProperty("ffb.v2.auth.diagnostics");
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		PrintStream originalError = System.err;
		try (PrintStream captured = new PrintStream(output, true, StandardCharsets.UTF_8.name())) {
			System.clearProperty("ffb.v2.auth.diagnostics");
			System.setErr(captured);
			assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> new FirebaseV2PrincipalAuthenticator(auth, PROJECT, directory).authenticate("synthetic-secret-bearer"));
			assertEquals("", output.toString(StandardCharsets.UTF_8.name()));
			System.setProperty("ffb.v2.auth.diagnostics", "true");
			assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> new FirebaseV2PrincipalAuthenticator(auth, PROJECT, directory).authenticate("synthetic-secret-bearer"));
		} finally {
			System.setErr(originalError);
			if (previous == null) System.clearProperty("ffb.v2.auth.diagnostics"); else System.setProperty("ffb.v2.auth.diagnostics", previous);
		}
		String diagnostic = output.toString(StandardCharsets.UTF_8.name());
		assertTrue(diagnostic.contains("stage=provider code=INVALID_ARGUMENT"));
		assertFalse(diagnostic.contains("synthetic-secret-bearer"));
	}

	@Test void directorySqlDiagnosticsExposeOnlySqlStateAndExceptionType() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken validToken = token("synthetic-subject", 1900000000L);
		when(auth.verifyIdToken("synthetic-bearer", true)).thenReturn(validToken);
		when(auth.verifyIdToken("synthetic-bearer", false)).thenReturn(validToken);
		Directory directory = new Directory();
		directory.authenticationFailure = new SQLException("private database detail", "08000");
		String previous = System.getProperty("ffb.v2.auth.diagnostics");
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		PrintStream originalError = System.err;
		try (PrintStream captured = new PrintStream(output, true, StandardCharsets.UTF_8.name())) {
			System.setProperty("ffb.v2.auth.diagnostics", "true");
			System.setErr(captured);
			assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> new FirebaseV2PrincipalAuthenticator(auth, PROJECT, directory).authenticate("synthetic-bearer"));
		} finally {
			System.setErr(originalError);
			if (previous == null) System.clearProperty("ffb.v2.auth.diagnostics"); else System.setProperty("ffb.v2.auth.diagnostics", previous);
		}
		String diagnostic = output.toString(StandardCharsets.UTF_8.name());
		assertTrue(diagnostic.contains("stage=principal_directory_sql code=state_08000_SQLException"));
		assertFalse(diagnostic.contains("private database detail"));
		assertFalse(diagnostic.contains("synthetic-bearer"));
		assertFalse(diagnostic.contains("synthetic-subject"));
	}

	private FirebaseToken token(String subject, long expirationSeconds) {
		FirebaseToken token = mock(FirebaseToken.class);
		Map<String, Object> claims = new HashMap<>();
		claims.put("aud", PROJECT); claims.put("iss", "https://securetoken.google.com/" + PROJECT); claims.put("exp", expirationSeconds); claims.put("auth_time", 1800000000L);
		when(token.getClaims()).thenReturn(claims); when(token.getUid()).thenReturn(subject);
		return token;
	}

	private static final class Directory implements V2PrincipalDirectory {
		private int authenticateCalls;
		private int reauthorizeCalls;
		private VerifiedIdentity identity;
		private boolean rejectAuthentication;
		private boolean disabled;
		private boolean removeSpectator;
		private SQLException authenticationFailure;

		@Override public AuthenticatedPrincipal authenticate(VerifiedIdentity candidate) throws SQLException, V2PrincipalAuthenticator.Rejected {
			authenticateCalls++; identity = candidate;
			if (authenticationFailure != null) throw authenticationFailure;
			if (rejectAuthentication) throw new V2PrincipalAuthenticator.Rejected();
			return new AuthenticatedPrincipal("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", java.util.EnumSet.of(ApplicationScope.SPECTATOR), candidate.expiresAtMillis, candidate.issuer, candidate.subject, candidate.authenticationTimeMillis);
		}

		@Override public AuthenticatedPrincipal reauthorize(AuthenticatedPrincipal principal) throws SQLException, V2PrincipalAuthenticator.Rejected {
			reauthorizeCalls++;
			if (disabled) throw new V2PrincipalAuthenticator.Rejected();
			if (removeSpectator) return new AuthenticatedPrincipal(principal.accountId(), EnumSet.of(ApplicationScope.PLAYER),
				principal.expiresAtMillis(), principal.issuer(), principal.subject(), principal.authenticationTimeMillis());
			return principal;
		}
	}
}
