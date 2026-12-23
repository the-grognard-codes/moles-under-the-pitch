package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.match.worker.WorkerTask;
import com.fumbbl.ffb.server.match.worker.WorkerTiming;

import com.google.firebase.ErrorCode;
import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Clock;
import java.util.EnumSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FirebaseProviderPolicyTest {
	@Test void nestedProviderCallsRetainBothReservesAndCannotReadmitAfterExpiry() throws Exception {
		AtomicLong nanos = new AtomicLong();
		try (var transport = FirebaseProviderTransport.withoutNetworkForTests(new FirebaseProviderBounds());
			var task = WorkerTask.enter(nanos::get, 0, WorkerTiming.NONE)) {
			try (var operation = transport.begin()) {
				nanos.set(1_700_000_000L);
				assertEquals(50_000_000L, operation.remainingIo());
				nanos.set(1_750_000_000L);
				assertThrows(SocketTimeoutException.class, operation::attempt);
				assertEquals(0, operation.attempts());
				nanos.set(1_850_000_001L);
				assertThrows(FirebaseProviderFailure.class, operation::requireCompleted);
			}
			assertEquals(FirebaseProviderFailure.Kind.ADMISSION,
				assertThrows(FirebaseProviderFailure.class, transport::begin).kind());
		}
	}

	@Test void outageAcrossIdentitiesOpensDependencyBreakerAndAllowsOneMonotonicProbe() throws Exception {
		AtomicLong nanos = new AtomicLong(); FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken healthy = verifiedToken(auth);
		when(auth.verifyIdToken(anyString(), eq(true))).thenThrow(new IllegalStateException(new ConnectException("synthetic")));
		FirebaseV2PrincipalAuthenticator verifier = new FirebaseV2PrincipalAuthenticator(auth, "project", directory(), Clock.systemUTC(), nanos::get);
		for (int index = 0; index < 128; index++) {
			String bearer = "subject-" + index;
			assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate(bearer));
		}
		verify(auth, times(3)).verifyIdToken(anyString(), eq(true));
		nanos.set(4_999_999_999L);
		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate("early"));
		verify(auth, times(3)).verifyIdToken(anyString(), eq(true));
		nanos.incrementAndGet();
		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate("failed-probe"));
		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate("blocked"));
		verify(auth, times(4)).verifyIdToken(anyString(), eq(true));
		nanos.addAndGet(5_000_000_000L); doReturn(healthy).when(auth).verifyIdToken(anyString(), eq(true));
		verifier.authenticate("recovery"); verifier.authenticate("other");
		verify(auth, times(6)).verifyIdToken(anyString(), eq(true));
	}

	@Test void ordinaryDenialsNeverOpenOrHealAndOnlyOneRecoveryProbeIsAdmitted() throws Exception {
		AtomicLong nanos = new AtomicLong(); FirebaseProviderBounds bounds = new FirebaseProviderBounds();
		FirebaseProviderCircuitBreaker breaker = new FirebaseProviderCircuitBreaker(bounds, nanos::get);
		breaker.acquire().unavailable(); breaker.acquire().close(); breaker.acquire().unavailable();
		breaker.acquire().close(); breaker.acquire().unavailable();
		assertThrows(FirebaseProviderFailure.class, breaker::acquire);
		nanos.set(5_000_000_000L); FirebaseProviderCircuitBreaker.Lease probe = breaker.acquire();
		assertThrows(FirebaseProviderFailure.class, breaker::acquire);
		probe.close();
		FirebaseProviderCircuitBreaker.Lease nextProbe = breaker.acquire();
		assertThrows(FirebaseProviderFailure.class, breaker::acquire); // Denial did not heal the open breaker.
		nextProbe.unavailable(); assertThrows(FirebaseProviderFailure.class, breaker::acquire);
		nanos.addAndGet(5_000_000_000L); breaker.acquire().success();
		try (FirebaseProviderCircuitBreaker.Lease recovered = breaker.acquire()) { recovered.success(); }
	}
	@Test void revokedProbeDoesNotDelayTheNextValidIdentityOrCacheTheDeniedIdentity() throws Exception {
		AtomicLong nanos = new AtomicLong(); FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken healthy = verifiedToken(auth);
		when(auth.verifyIdToken(anyString(), eq(true))).thenThrow(new IllegalStateException(new ConnectException("synthetic")));
		FirebaseV2PrincipalAuthenticator verifier = new FirebaseV2PrincipalAuthenticator(auth, "project", directory(), Clock.systemUTC(), nanos::get);
		for (int index = 0; index < 3; index++) assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate("outage"));
		nanos.addAndGet(5_000_000_000L);
		FirebaseAuthException disabled = mock(FirebaseAuthException.class);
		when(disabled.getAuthErrorCode()).thenReturn(AuthErrorCode.USER_DISABLED);
		doThrow(disabled).when(auth).verifyIdToken("disabled", true);
		doReturn(healthy).when(auth).verifyIdToken("valid", true);
		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate("disabled"));
		verifier.authenticate("valid"); // Same monotonic instant, without another cooldown.
		assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate("disabled"));
		verify(auth, times(2)).verifyIdToken("disabled", true); verify(auth).verifyIdToken("valid", true);
	}

	@Test void successfulProviderCheckResetsOutageStreakEvenWhenTheLocalDatabaseRejects() throws Exception {
		FirebaseAuth auth = mock(FirebaseAuth.class);
		FirebaseToken healthy = verifiedToken(auth);
		IllegalStateException unavailable = new IllegalStateException(new ConnectException());
		when(auth.verifyIdToken(anyString(), eq(true))).thenThrow(unavailable).thenThrow(unavailable).thenReturn(healthy).thenThrow(unavailable).thenReturn(healthy);
		V2PrincipalDirectory localDenied = new V2PrincipalDirectory() {
			@Override public AuthenticatedPrincipal authenticate(VerifiedIdentity identity) throws java.sql.SQLException { throw new java.sql.SQLException("synthetic local database failure"); }
			@Override public AuthenticatedPrincipal reauthorize(AuthenticatedPrincipal principal) throws java.sql.SQLException { throw new java.sql.SQLException("synthetic local database failure"); }
		};
		FirebaseV2PrincipalAuthenticator verifier = new FirebaseV2PrincipalAuthenticator(auth, "project", localDenied);
		for (int index = 0; index < 5; index++) {
			String bearer = "subject-" + index;
			assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate(bearer));
		}
		verify(auth, times(5)).verifyIdToken(anyString(), eq(true));
	}

	@Test void typedHttpFailuresTakePrecedenceOverSdkWrappingAndIdentityErrorsAreNotOutages() {
		FirebaseProviderErrors errors = new FirebaseProviderErrors();
		for (int status : new int[] {408, 429, 500, 503}) assertTrue(errors.isAvailabilityFailure(new IOException(FirebaseProviderFailure.response(status, new byte[0], false))));
		for (int status : new int[] {301, 400, 401, 403, 404}) assertFalse(errors.isAvailabilityFailure(new IOException(FirebaseProviderFailure.response(status, new byte[0], false))));
		for (AuthErrorCode code : new AuthErrorCode[] {AuthErrorCode.INVALID_ID_TOKEN, AuthErrorCode.EXPIRED_ID_TOKEN, AuthErrorCode.REVOKED_ID_TOKEN, AuthErrorCode.USER_DISABLED, AuthErrorCode.USER_NOT_FOUND}) {
			FirebaseAuthException failure = mock(FirebaseAuthException.class); when(failure.getAuthErrorCode()).thenReturn(code);
			when(failure.getErrorCode()).thenReturn(ErrorCode.UNAVAILABLE); assertFalse(errors.isAvailabilityFailure(failure));
		}
		assertTrue(errors.isAvailabilityFailure(new ConnectException()));
		assertFalse(errors.isAvailabilityFailure(new FirebaseProviderFailure(FirebaseProviderFailure.Kind.ADMISSION)));
		assertFalse(errors.isAvailabilityFailure(new FirebaseProviderFailure(FirebaseProviderFailure.Kind.CIRCUIT_OPEN)));
	}

	@Test void unsafeBoundsAndEndpointsFailBeforeNetworkWork() {
		for (int allocation : new int[] {-1, 0, 199, 1851}) assertThrows(IllegalArgumentException.class, () -> new FirebaseProviderBounds(allocation, 100, 100, 3, 5000));
		FirebaseProviderBounds bounds = new FirebaseProviderBounds();
		for (String uri : new String[] {"http://www.googleapis.com/key", "https://evil.invalid/", "https://www.googleapis.com:8443/", "https://secret@www.googleapis.com/", "https://www.googleapis.com/#fragment"})
			assertThrows(IllegalArgumentException.class, () -> bounds.requireEndpoint(URI.create(uri)));
		bounds.requireEndpoint(URI.create("https://www.googleapis.com/key"));
		bounds.requireEndpoint(URI.create("http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token"));
	}

	@Test void unsupportedCredentialTypesAreRejectedRatherThanUsingAnIndependentTransport() {
		FirebaseProviderBounds bounds = new FirebaseProviderBounds();
		FirebaseProviderCredentials binder = new FirebaseProviderCredentials(bounds, FirebaseProviderTransport.withoutNetworkForTests(bounds));
		assertThrows(IllegalArgumentException.class, () -> binder.bind(com.google.auth.oauth2.GoogleCredentials.create(null)));
		assertThrows(IllegalArgumentException.class, () -> binder.bind(null));
	}

	@Test void adcAndResolverDiscoveryCannotBeIntroducedOnTheWorker() throws Exception {
		FirebaseProviderBounds bounds = new FirebaseProviderBounds();
		FirebaseProviderCredentials binder = new FirebaseProviderCredentials(bounds, FirebaseProviderTransport.withoutNetworkForTests(bounds));
		new com.fumbbl.ffb.server.local.CaptureRequestProbe().within(() -> {
			assertThrows(IllegalStateException.class, binder::applicationDefault);
			assertThrows(IllegalStateException.class, FirebaseDnsResolver::new);
			return null;
		});
	}

	private FirebaseToken verifiedToken(FirebaseAuth auth) throws Exception {
		FirebaseToken token = mock(FirebaseToken.class);
		when(token.getUid()).thenReturn("synthetic");
		when(token.getClaims()).thenReturn(Map.of("aud", "project", "iss", "https://securetoken.google.com/project",
			"auth_time", 1_800_000_000L, "exp", 1_900_000_000L));
		when(auth.verifyIdToken(anyString(), eq(false))).thenReturn(token);
		return token;
	}

	private AuthenticatedPrincipal principal(String subject) { return new AuthenticatedPrincipal("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", EnumSet.of(ApplicationScope.PLAYER), 1_900_000_000_000L, "https://securetoken.google.com/project", subject, 1_800_000_000_000L); }
	private V2PrincipalDirectory directory() { return new V2PrincipalDirectory() {
		@Override public AuthenticatedPrincipal authenticate(VerifiedIdentity identity) { return principal(identity.subject); }
		@Override public AuthenticatedPrincipal reauthorize(AuthenticatedPrincipal principal) { return principal; }
	}; }
}
