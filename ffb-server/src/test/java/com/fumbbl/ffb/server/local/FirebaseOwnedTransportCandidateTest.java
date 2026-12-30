package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.match.FirebaseProviderBounds;
import com.fumbbl.ffb.server.match.FirebaseProviderFailure;
import com.fumbbl.ffb.server.match.FirebaseProviderProbe;
import com.fumbbl.ffb.server.match.FirebaseV2PrincipalAuthenticator;
import com.fumbbl.ffb.server.match.V2PrincipalAuthenticator;
import com.fumbbl.ffb.server.net.ControlledServerCommunication;

import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.ByteArrayContent;
import com.google.auth.oauth2.ComputeEngineCredentials;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.auth.oauth2.UserCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;

import com.eclipsesource.json.JsonObject;
import com.sun.net.httpserver.HttpServer;

import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.junit.jupiter.api.Test;
import org.xbill.DNS.ARecord;
import org.xbill.DNS.DClass;
import org.xbill.DNS.Section;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * PRs advance the operation and worker clocks only for scripted delays. Real DNS, TCP, TLS and
 * stalled sockets still have finite timeouts. Run with -Dffb.firebase.transportTiming=true
 * to measure wall time with the original allocations (see the Firebase transport workflow).
 */
class FirebaseOwnedTransportCandidateTest {
	private static final String PROJECT = "owned-transport-spike";
	private static final boolean TIMING = Boolean.getBoolean("ffb.firebase.transportTiming");
	// Allow scheduling delays while requiring the client to return before the fixture's 15-second timeout.
	private static final Duration STALL_CEILING = Duration.ofSeconds(8);
	private static final FirebaseProviderBounds CORRECTNESS = new FirebaseProviderBounds(1_850, 1_750, 1_750, 3, 5_000);
	private static final FirebaseProviderBounds SINGLE = TIMING ? new FirebaseProviderBounds(1_000, 200, 250, 3, 5_000) : CORRECTNESS;
	private static final FirebaseProviderBounds MULTI_REQUEST_BOUNDS = TIMING ? new FirebaseProviderBounds(1_850, 900, 900, 3, 5_000) : CORRECTNESS;
	private final AtomicLong simulatedNanos = new AtomicLong();
	private final LongSupplier nanos = TIMING ? System::nanoTime : simulatedNanos::get;

	@Test void explicitRejectionRetiresTrustedSessionEvenWhenSigningKeysCannotBeReusedAfterTheOperation() throws Exception {
		try (TlsProvider provider = new TlsProvider(new Behavior("", 200, false, 0, 0, true)); FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(), uri -> provider.port(), MULTI_REQUEST_BOUNDS, nanos)) {
			FirebaseProviderProbe probe = new FirebaseProviderProbe(transport, MULTI_REQUEST_BOUNDS);
			GoogleCredentials credentials = probe.bind(UserCredentials.newBuilder().setClientId("synthetic").setClientSecret("synthetic").setRefreshToken("synthetic").build());
			FirebaseApp app = app(transport, credentials);
			try {
				warmUpTls(transport, provider);
				FirebaseV2PrincipalAuthenticator verifier = probe.verifier(FirebaseAuth.getInstance(app), PROJECT);
				List<com.fumbbl.ffb.server.match.ProviderSessionRejection> observed = new ArrayList<>(); verifier.observeProviderRejection(observed::add);
				String token = provider.token(); assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate(token));
				assertEquals(4, provider.paths.size(), () -> "Provider requests: " + provider.paths);
				assertTrue(provider.paths.getLast().endsWith("/accounts:lookup"), () -> "Expected an account lookup: " + provider.paths);
				assertEquals(1, observed.size()); assertTrue(observed.getFirst().rejects(probe.knownPrincipal(PROJECT)));
				assertEquals(0, transport.destinations());
			} finally { app.delete(); }
		}
	}

	@Test void stalledIoReleasesChannelsAndDestinationsWithinTheAllocation() throws Exception {
		FirebaseProviderBounds bounds = TIMING ? new FirebaseProviderBounds() : CORRECTNESS;
		try (TlsProvider provider = new TlsProvider(new Behavior("*", 200, true, 0)); FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(), uri -> provider.port(), bounds, nanos)) {
			FirebaseOwnedTransportCandidate.Operation operation = transport.begin();
			assertTimeout(STALL_CEILING, () -> {
				try (operation) {
					assertThrows(IOException.class, () -> transport.createRequestFactory()
						.buildGetRequest(new GenericUrl("https://www.googleapis.com/key")).execute());
				}
			});
			operation.requireCompleted();
			assertEquals(List.of("/key"), provider.paths);
			assertEquals(1, operation.attempts());
			assertEquals(0, operation.openChannels()); assertEquals(0, transport.destinations());
			if (TIMING) assertTrue(operation.elapsedMillis() < bounds.operationMillis());
			if (TIMING) System.out.println("FIREBASE_PROVIDER_DEFAULT allocationMs=" + bounds.operationMillis() + " stalledMs=" + operation.elapsedMillis());
		}
	}

	@Test void stalledCredentialRefreshReleasesTheActualWorkerForQueuedRequestExpiryAndDisconnect() throws Exception {
		try (TlsProvider provider = new TlsProvider(new Behavior("/token", 200, true, 0)); FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(), uri -> provider.port(), SINGLE, nanos)) {
			FirebaseProviderProbe probe = new FirebaseProviderProbe(transport, new FirebaseProviderBounds(1_000, 200, 250, 1, 5_000));
			GoogleCredentials credentials = probe.bind(UserCredentials.newBuilder().setClientId("synthetic").setClientSecret("synthetic").setRefreshToken("synthetic").build());
			FirebaseApp app = app(transport, credentials);
			FantasyFootballServer host = mock(FantasyFootballServer.class);
			var queue = new ControlledServerCommunication(host, nanos); when(host.getCommunication()).thenReturn(queue);
			BrowserMatchTransport ingress = new BrowserMatchTransport(host, new BrowserRequestTiming(nanos, ignored -> { }));
			Thread worker = new Thread(queue, "bounded-provider-test-worker");
			try {
				FirebaseV2PrincipalAuthenticator verifier = probe.verifier(FirebaseAuth.getInstance(app), PROJECT);
				String token = provider.token(); List<String> order = new CopyOnWriteArrayList<>();
				CompletableFuture<Void> completed = new CompletableFuture<>();
				ingress.submit(() -> {
					try {
						assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate(token));
						order.add("rejection");
					} catch (Throwable failure) { completed.completeExceptionally(failure); }
				}, () -> completed.completeExceptionally(new AssertionError("Ingress rejected")));
				BrowserMatchSocket socket = mock(BrowserMatchSocket.class);
				assertTrue(ingress.admitConnection()); assertTrue(ingress.connected(socket));
				ingress.queueDecisionCheck(new BrowserProtocol() {
					@Override public void receive(BrowserConnection connection, String text) { }
					@Override public void disconnect(BrowserConnection connection) { }
					@Override public void expireDecisions() { order.add("expiry"); }
				});
				ingress.disconnect(socket, () -> order.add("disconnect"));
				ingress.submit(() -> { assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate(token)); order.add("next-request"); }, () -> completed.completeExceptionally(new AssertionError("Ingress rejected")));
				queue.execute(() -> completed.complete(null));
				long started = System.nanoTime(); worker.start(); completed.get(15, TimeUnit.SECONDS);
				if (TIMING) assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2_000);
				assertEquals(List.of("rejection", "expiry", "disconnect", "next-request"), order);
				JsonObject metrics = ingress.getMetrics().toJson();
				assertEquals(0, metrics.getLong("activeConnections", -1));
				assertEquals(0, metrics.getInt("ingressQueueDepth", -1));
				assertEquals(0, transport.destinations()); assertEquals(2, provider.paths.size());
			} finally { ingress.destroy(); queue.shutdown(); worker.join(2_000); assertFalse(worker.isAlive()); app.delete(); }
		}
	}

	@Test void productionCredentialRebindingAndAuthenticatorShareOneColdOperationAndFailClosedWithoutRetries() throws Exception {
		for (boolean service : new boolean[] {false, true}) for (boolean unavailable : new boolean[] {false, true}) {
			try (TlsProvider provider = new TlsProvider(new Behavior("/token", unavailable ? 503 : 200, false, 0)); FirebaseDnsCandidateTest.DnsServer server = dns();
				FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(), uri -> provider.port(), MULTI_REQUEST_BOUNDS, nanos)) {
				FirebaseProviderProbe probe = new FirebaseProviderProbe(transport, MULTI_REQUEST_BOUNDS);
				// Deliberately omit the factory: the production binder must replace the source's default transport.
				GoogleCredentials original = service ? ServiceAccountCredentials.newBuilder().setClientEmail("synthetic@example.invalid")
					.setPrivateKey(provider.privateKey()).setScopes(List.of("https://www.googleapis.com/auth/cloud-platform")).build()
					: UserCredentials.newBuilder().setClientId("synthetic").setClientSecret("synthetic").setRefreshToken("synthetic").build();
				FirebaseApp app = app(transport, probe.bind(original));
				try {
					warmUpTls(transport, provider);
					FirebaseV2PrincipalAuthenticator verifier = probe.verifier(FirebaseAuth.getInstance(app), PROJECT);
					String token = provider.token();
					int previousOperations = transport.operations();
					int previousQueries = server.queries.get();
					long started = System.nanoTime();
					if (unavailable) {
						assertThrows(V2PrincipalAuthenticator.Rejected.class, () -> verifier.authenticate(token));
						assertEquals(2, provider.paths.size());
					} else {
						var principal = assertDoesNotThrow(() -> verifier.authenticate(token),
							() -> "Cold authentication service=" + service + " elapsedMs="
								+ TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
								+ " dnsQueries=" + (server.queries.get() - previousQueries)
								+ " connections=" + provider.connections.get() + " TLS requests=" + provider.paths);
						verifier.reauthorize(principal);
						assertEquals(3, provider.paths.size());
					}
					long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
					assertEquals(previousOperations + 1, transport.operations(), "One allocation must cover all requests");
					assertEquals(0, transport.destinations());
					if (TIMING) System.out.println("FIREBASE_PROVIDER_BOUND service=" + service + " unavailable=" + unavailable + " elapsedMs=" + elapsed + " httpCalls=" + provider.paths.size());
				} finally { app.delete(); }
			}
		}
	}

	@Test void coldUserAndServiceCredentialsVerifyThroughRealDnsTlsOAuthAndRevocationWithinOneAllocation() throws Exception {
		for (boolean service : new boolean[] {false, true}) {
			try (TlsProvider provider = new TlsProvider(); FirebaseDnsCandidateTest.DnsServer server = dns();
				FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(), uri -> provider.port(), SINGLE, nanos)) {
				GoogleCredentials credentials = service ? ServiceAccountCredentials.newBuilder().setClientEmail("synthetic@example.invalid")
					.setPrivateKey(provider.privateKey()).setScopes(List.of("https://www.googleapis.com/auth/cloud-platform"))
					.setHttpTransportFactory(() -> transport).build().createWithCustomRetryStrategy(false)
					: UserCredentials.newBuilder().setClientId("synthetic").setClientSecret("synthetic").setRefreshToken("synthetic")
					.setHttpTransportFactory(() -> transport).build();
				String token = provider.token();
				FirebaseApp app = app(transport, credentials);
				FirebaseOwnedTransportCandidate.Operation operation;
				try {
					assertEquals(0, server.queries.get(), "SDK startup must not warm DNS");
					assertTrue(provider.paths.isEmpty(), "SDK startup must not fetch keys, credentials or users");
					operation = transport.begin();
					try (operation) {
						assertEquals("synthetic", FirebaseAuth.getInstance(app).verifyIdToken(token, true).getUid());
						if (TIMING) assertTrue(operation.elapsedMillis() < 1_000, "Cold operation returned in " + operation.elapsedMillis() + " ms");
						assertEquals(3, provider.paths.size());
						assertTrue(provider.paths.get(0).contains("/robot/")); assertEquals("/token", provider.paths.get(1));
						assertTrue(provider.paths.get(2).contains("accounts:lookup"));
						assertReleased(operation, transport);
						if (TIMING) System.out.println("FIREBASE_OWNED_SPIKE cold service=" + service + " elapsedMs=" + operation.elapsedMillis() + " dnsQueries=" + server.queries.get());
					}
				} finally { app.delete(); }
				assertEquals(0, operation.openChannels()); assertEquals(0, transport.destinations());
			}
		}
	}

	@Test void computeCredentialFactoryAndMetadataRefreshRemainInsideTheSameColdVerification() throws Exception {
		AtomicInteger metadataCalls = new AtomicInteger();
		HttpServer metadata = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		metadata.createContext("/", exchange -> {
			metadataCalls.incrementAndGet();
			String body = exchange.getRequestURI().getPath().contains("universe") ? "googleapis.com" : "{\"access_token\":\"synthetic\",\"expires_in\":3600,\"token_type\":\"Bearer\"}";
			byte[] bytes = body.getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(200, bytes.length);
			try (var output = exchange.getResponseBody()) { output.write(bytes); }
		});
		metadata.start();
		try (TlsProvider provider = new TlsProvider(); FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(),
				uri -> "https".equals(uri.getScheme()) ? provider.port() : metadata.getAddress().getPort(), SINGLE, nanos)) {
			GoogleCredentials credentials = new FirebaseProviderProbe(transport, SINGLE).bind(ComputeEngineCredentials.newBuilder().build());
			String token = provider.token(); FirebaseApp app = app(transport, credentials);
			FirebaseOwnedTransportCandidate.Operation operation = transport.begin();
			try (operation) {
				assertEquals("synthetic", FirebaseAuth.getInstance(app).verifyIdToken(token, true).getUid());
				if (TIMING) assertTrue(operation.elapsedMillis() < 1_000);
				assertEquals(1, metadataCalls.get()); assertEquals(2, provider.paths.size());
				assertReleased(operation, transport);
				if (TIMING) System.out.println("FIREBASE_OWNED_SPIKE compute elapsedMs=" + operation.elapsedMillis() + " metadataCalls=" + metadataCalls.get());
			} finally { app.delete(); }
			assertEquals(0, operation.openChannels()); assertEquals(0, transport.destinations());
		} finally { metadata.stop(0); }
	}

	@Test void stalledTlsHandshakeClosesTheActualTcpChannelBeforeOperationReturn() throws Exception {
		try (ServerSocket listener = new ServerSocket(0); TlsProvider trust = new TlsProvider(); FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), trust.clientTrust(), uri -> listener.getLocalPort(), SINGLE, nanos)) {
			CompletableFuture<Boolean> closed = CompletableFuture.supplyAsync(() -> {
				try (Socket peer = listener.accept()) {
					peer.setSoTimeout(15_000);
					int first = peer.getInputStream().read();
					if (first != 22) return false; // TLS handshake record; never respond to it.
					while (peer.getInputStream().read() >= 0) { }
					return true;
				} catch (IOException failure) { throw new IllegalStateException(failure); }
			});
			FirebaseOwnedTransportCandidate.Operation operation = transport.begin();
			try (operation) {
				assertThrows(IOException.class, () -> transport.createRequestFactory().buildGetRequest(new GenericUrl("https://www.googleapis.com/key")).execute());
				if (TIMING) assertTrue(operation.elapsedMillis() < 1_000, "TLS stall returned in " + operation.elapsedMillis());
				assertEquals(0, operation.openChannels());
				assertReleased(operation, transport);
				assertTrue(closed.get(15, TimeUnit.SECONDS));
				if (TIMING) System.out.println("FIREBASE_OWNED_SPIKE tlsStall elapsedMs=" + operation.elapsedMillis() + " peerClosed=true channels=0");
			}
			assertEquals(0, transport.destinations());
		}
	}

	@Test void realOAuth503DoesNotInvokeServiceOrFirebaseBackoff() throws Exception {
		for (boolean service : new boolean[] {false, true}) {
			try (TlsProvider provider = new TlsProvider(new Behavior("/token", 503, false, 0)); FirebaseDnsCandidateTest.DnsServer server = dns();
				FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(), uri -> provider.port(), SINGLE, nanos)) {
				GoogleCredentials credentials = service ? ServiceAccountCredentials.newBuilder().setClientEmail("synthetic@example.invalid")
					.setPrivateKey(provider.privateKey()).setScopes(List.of("https://www.googleapis.com/auth/cloud-platform"))
					.setHttpTransportFactory(() -> transport).build().createWithCustomRetryStrategy(false)
					: UserCredentials.newBuilder().setClientId("synthetic").setClientSecret("synthetic").setRefreshToken("synthetic").setHttpTransportFactory(() -> transport).build();
				String token = provider.token(); FirebaseApp app = app(transport, credentials);
				FirebaseOwnedTransportCandidate.Operation operation = transport.begin();
				try (operation) {
					assertThrows(FirebaseAuthException.class, () -> FirebaseAuth.getInstance(app).verifyIdToken(token, true));
					assertEquals(List.of(200, 503), operation.statuses()); assertEquals(2, provider.paths.size());
					if (TIMING) assertTrue(operation.elapsedMillis() < 1_000, "OAuth failure exceeded allocation");
					assertReleased(operation, transport);
					if (TIMING) System.out.println("FIREBASE_OWNED_SPIKE oauth503 service=" + service + " elapsedMs=" + operation.elapsedMillis() + " attempts=" + operation.attempts());
				} finally { app.delete(); }
				assertEquals(0, operation.openChannels()); assertEquals(0, transport.destinations());
			}
		}
	}

	@Test void coldSequentialDelaysCannotReceiveThreeIndependentAllocations() throws Exception {
		// Each response fits a 1,750 ms I/O budget, but 200 + 200 + 1,500 ms exceeds the shared budget.
		try (TlsProvider provider = new TlsProvider(new Behavior("*", 200, false, 200, 3_600, false, 1_500));
			FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(), uri -> provider.port(), MULTI_REQUEST_BOUNDS, nanos)) {
			GoogleCredentials credentials = UserCredentials.newBuilder().setClientId("synthetic").setClientSecret("synthetic").setRefreshToken("synthetic").setHttpTransportFactory(() -> transport).build();
			String token = provider.token(); FirebaseApp app = app(transport, credentials);
			try {
				warmUpTls(transport, provider);
				try (var operation = transport.begin()) {
					assertThrows(FirebaseAuthException.class, () -> FirebaseAuth.getInstance(app).verifyIdToken(token, true));
					assertEquals(3, operation.attempts(), () -> "Provider requests: " + provider.paths);
					assertEquals(3, provider.paths.size(), () -> "Provider requests: " + provider.paths);
					assertTrue(provider.paths.getLast().endsWith("/accounts:lookup"), () -> "Expected an account lookup: " + provider.paths);
					// The transport can record a response status before rejecting it for arriving after the deadline.
					assertEquals(List.of(200, 200), operation.statuses().stream().limit(2).toList(),
						"Signing key and credential requests must succeed before the account lookup times out");
					if (!TIMING) {
						assertEquals(List.of(200, 200, 200), operation.statuses());
						assertThrows(FirebaseProviderFailure.class, operation::requireCompleted);
					}
					assertEquals(0, operation.openChannels());
				}
				assertEquals(0, transport.destinations());
			} finally { app.delete(); }
		}
	}

	@Test void stalledOAuthRefreshClosesItsSocketAndCannotBackoffOutsideDeadline() throws Exception {
		try (TlsProvider provider = new TlsProvider(new Behavior("/token", 200, true, 0)); FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(), uri -> provider.port(), SINGLE, nanos)) {
			GoogleCredentials credentials = ServiceAccountCredentials.newBuilder().setClientEmail("synthetic@example.invalid").setPrivateKey(provider.privateKey())
				.setScopes(List.of("https://www.googleapis.com/auth/cloud-platform")).setHttpTransportFactory(() -> transport).build().createWithCustomRetryStrategy(false);
			String token = provider.token(); FirebaseApp app = app(transport, credentials);
			FirebaseOwnedTransportCandidate.Operation operation = transport.begin();
			try (operation) {
				assertTimeout(STALL_CEILING, () -> assertThrows(FirebaseAuthException.class,
					() -> FirebaseAuth.getInstance(app).verifyIdToken(token, true)));
				if (TIMING) assertTrue(operation.elapsedMillis() < 1_000);
				assertEquals(2, provider.paths.size());
				assertEquals("/token", provider.paths.getLast());
				assertEquals(2, operation.attempts());
				assertEquals(0, operation.openChannels());
				assertReleased(operation, transport);
				if (TIMING) System.out.println("FIREBASE_OWNED_SPIKE oauthStall elapsedMs=" + operation.elapsedMillis() + " attempts=" + operation.attempts());
			} finally { app.delete(); }
		}
	}

	@Test void unavailableLocalAcceptBacklogRefusesConnectAndReleasesItsChannel() throws Exception {
		List<Socket> fillers = new ArrayList<>();
		try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress()); TlsProvider trust = new TlsProvider();
			FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), trust.clientTrust(), uri -> listener.getLocalPort(), SINGLE, nanos)) {
			boolean saturated = false;
			for (int count = 0; count < 32; count++) {
				Socket socket = new Socket();
				try { socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()), 30); fillers.add(socket); }
				catch (java.net.SocketTimeoutException expected) { socket.close(); saturated = true; break; }
				catch (java.net.ConnectException expected) { socket.close(); saturated = true; break; }
			}
			assertTrue(saturated, "Fixture could not saturate the local accept backlog");
			FirebaseOwnedTransportCandidate.Operation operation = transport.begin();
			try (operation) {
				assertThrows(IOException.class, () -> transport.createRequestFactory().buildGetRequest(new GenericUrl("http://www.googleapis.com/connect")).execute());
				if (TIMING) assertTrue(operation.elapsedMillis() < 1_000);
				assertEquals(0, operation.requestsWithHeaders());
				assertEquals(0, operation.openChannels());
				assertReleased(operation, transport);
				if (TIMING) System.out.println("FIREBASE_OWNED_SPIKE connectFailure elapsedMs=" + operation.elapsedMillis() + " requestsWithHeaders=0 channels=0");
			}
		} finally { for (Socket socket : fillers) socket.close(); }
	}

	@Test void stalledUploadClosesTheActualChannelWithoutWaitingForWriteCompletion() throws Exception {
		CountDownLatch release = new CountDownLatch(1);
		try (ServerSocket listener = uploadListener(); TlsProvider trust = new TlsProvider(); FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), trust.clientTrust(), uri -> listener.getLocalPort(), SINGLE, nanos)) {
			transport.sendBufferBytes(1_024);
			CompletableFuture<Boolean> closed = CompletableFuture.supplyAsync(() -> {
				try (Socket peer = listener.accept()) {
					peer.setReceiveBufferSize(1_024); peer.setSoTimeout(15_000);
					int tail = 0; while (tail != 0x0d0a0d0a) { int next = peer.getInputStream().read(); if (next < 0) return false; tail = (tail << 8) | next; }
					if (!release.await(15, TimeUnit.SECONDS)) return false;
					while (peer.getInputStream().read() >= 0) { }
					return true;
				} catch (Exception failure) { throw new IllegalStateException(failure); }
			});
			FirebaseOwnedTransportCandidate.Operation operation = transport.begin();
			try (operation) {
				assertThrows(IOException.class, () -> transport.createRequestFactory().buildPostRequest(new GenericUrl("http://www.googleapis.com/upload"), new ByteArrayContent("application/octet-stream", new byte[262_144])).execute());
				if (TIMING) assertTrue(operation.elapsedMillis() < 1_000);
				assertEquals(1, operation.requestsWithHeaders()); assertEquals(0, operation.completedWrites());
				assertEquals(0, operation.openChannels()); assertReleased(operation, transport);
				long returnedMillis = operation.elapsedMillis(); release.countDown();
				assertTrue(closed.get(15, TimeUnit.SECONDS));
				if (TIMING) System.out.println("FIREBASE_OWNED_SPIKE writeStall elapsedMs=" + returnedMillis + " completedWrites=0 channels=0 peerClosed=true");
			} finally { release.countDown(); }
		}
	}
	private void assertReleased(FirebaseOwnedTransportCandidate.Operation operation, FirebaseOwnedTransportCandidate transport) {
		operation.close();
		if (TIMING) assertTrue(operation.elapsedMillis() < 1_000, "Whole operation including cleanup exceeded allocation: " + operation.elapsedMillis());
		assertEquals(0, operation.openChannels()); assertEquals(0, transport.destinations());
	}

	@Test void hostnameAndCertificateTrustRemainEnforced() throws Exception {
		for (boolean wrongHost : new boolean[] {false, true}) {
			try (TlsProvider provider = new TlsProvider(new Behavior("", 200, true, 0)); FirebaseDnsCandidateTest.DnsServer server = dns();
				FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()),
					wrongHost ? provider.clientTrust() : new SslContextFactory.Client(), uri -> provider.port(), SINGLE, nanos)) {
				FirebaseOwnedTransportCandidate.Operation operation = transport.begin();
				try (operation) {
					IOException failure = assertThrows(IOException.class, () -> transport.createRequestFactory().buildGetRequest(
						new GenericUrl(wrongHost ? "https://wrong.invalid/key" : "https://www.googleapis.com/key")).execute());
					boolean handshake = false;
					for (Throwable cause = failure; cause != null; cause = cause.getCause()) if (cause instanceof javax.net.ssl.SSLHandshakeException) handshake = true;
					assertTrue(handshake, "TLS verification must reject this certificate"); assertReleased(operation, transport);
				}
			}
		}
	}

	@Test void exhaustedSharedBudgetAndLateChannelCreationNeverStartNetworkWork() throws Exception {
		AtomicLong workerNanos = new AtomicLong();
		BrowserRequestTiming timing = new BrowserRequestTiming(workerNanos::get, ignored -> { });
		try (TlsProvider provider = new TlsProvider(); FirebaseDnsCandidateTest.DnsServer server = dns();
			FirebaseOwnedTransportCandidate transport = new FirebaseOwnedTransportCandidate(new FirebaseDnsCandidate(server.address()), provider.clientTrust(), uri -> provider.port(), SINGLE, nanos)) {
			try (BrowserRequestTiming.Scope scope = timing.handling(timing.queued())) {
				workerNanos.set(1_000_000_000L); assertThrows(IOException.class, transport::begin); assertEquals(0, server.queries.get());
			}
			FirebaseOwnedTransportCandidate.Operation operation = transport.begin(); operation.close();
			try (java.nio.channels.SocketChannel late = java.nio.channels.SocketChannel.open()) {
				assertThrows(IOException.class, () -> operation.track(late)); assertFalse(late.isOpen());
				assertEquals(0, server.queries.get()); assertEquals(0, transport.destinations());
			}
		}
	}
	private ServerSocket uploadListener() throws IOException {
		ServerSocket socket = new ServerSocket(); socket.setReceiveBufferSize(1_024);
		socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0)); return socket;
	}

	private FirebaseDnsCandidateTest.DnsServer dns() throws IOException {
		return new FirebaseDnsCandidateTest.DnsServer(query -> {
			var answer = FirebaseDnsCandidateTest.answer(query);
			answer.addRecord(new ARecord(query.getQuestion().getName(), DClass.IN, 30, InetAddress.getLoopbackAddress()), Section.ANSWER);
			return answer;
		});
	}

	private void warmUpTls(FirebaseOwnedTransportCandidate transport, TlsProvider provider) throws IOException {
		// Initialize loopback TLS without warming the SDK signing-key or credential caches.
		try (var warmup = transport.begin()) {
			transport.createRequestFactory().buildGetRequest(new GenericUrl("https://www.googleapis.com/fixture-warmup"))
				.execute().disconnect();
		}
		provider.paths.clear();
		provider.connections.set(0);
	}

	private FirebaseApp app(FirebaseOwnedTransportCandidate transport, GoogleCredentials credentials) {
		FirebaseApp app = FirebaseApp.initializeApp(FirebaseOptions.builder().setProjectId(PROJECT).setCredentials(credentials).setHttpTransport(transport)
			.setConnectTimeout(250).setReadTimeout(900).setWriteTimeout(900).build(), "owned-spike-" + UUID.randomUUID());
		try {
			// FirebaseProviderRuntime constructs this SDK service at startup, before admitting operations.
			FirebaseAuth.getInstance(app);
			return app;
		} catch (RuntimeException | Error failure) {
			app.delete();
			throw failure;
		}
	}

	private record Behavior(String path, int status, boolean stall, int delayMillis, int maxAge, boolean disabled, int lookupDelayMillis) {
		Behavior(String path, int status, boolean stall, int delayMillis) { this(path, status, stall, delayMillis, 3600, false); }
		Behavior(String path, int status, boolean stall, int delayMillis, int maxAge, boolean disabled) {
			this(path, status, stall, delayMillis, maxAge, disabled, delayMillis);
		}
	}
	private final class TlsProvider implements AutoCloseable {
		final AtomicInteger connections = new AtomicInteger();
		final List<String> paths = new CopyOnWriteArrayList<>();
		private final KeyStore store;
		private final SSLServerSocket server;
		private final Thread thread;
		private volatile Throwable failure;
		private volatile Socket active;
		TlsProvider() throws Exception { this(new Behavior("", 200, false, 0)); }
		TlsProvider(Behavior behavior) throws Exception {
			store = KeyStore.getInstance("PKCS12");
			try (var input = getClass().getResourceAsStream("/firebase-spike/owned-transport.p12")) { store.load(input, "synthetic".toCharArray()); }
			KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); keys.init(store, "synthetic".toCharArray());
			SSLContext ssl = SSLContext.getInstance("TLS"); ssl.init(keys.getKeyManagers(), null, null);
			server = (SSLServerSocket) ssl.getServerSocketFactory().createServerSocket(0, 8, InetAddress.getLoopbackAddress());
			thread = Thread.ofPlatform().daemon(true).name("synthetic-firebase-tls").start(() -> {
				try {
					while (!server.isClosed()) try (Socket peer = server.accept()) {
						connections.incrementAndGet();
						active = peer; peer.setSoTimeout(15_000);
						ByteArrayOutputStream bytes = new ByteArrayOutputStream(); int tail = 0;
						while (tail != 0x0d0a0d0a) { int value = peer.getInputStream().read(); if (value < 0) throw new IOException("Incomplete request"); bytes.write(value); tail = (tail << 8) | value; }
						String headers = bytes.toString(StandardCharsets.ISO_8859_1); String path = headers.split(" ")[1]; paths.add(path);
						for (String line : headers.split("\r\n")) if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) peer.getInputStream().readNBytes(Integer.parseInt(line.substring(line.indexOf(':') + 1).trim()));
						boolean special = behavior.path.equals("*") || path.equals(behavior.path);
						if (special && behavior.stall) { while (peer.getInputStream().read() >= 0) { } active = null; continue; }
						int delayMillis = path.endsWith("/accounts:lookup") ? behavior.lookupDelayMillis : behavior.delayMillis;
						if (special && delayMillis > 0) {
							if (TIMING) Thread.sleep(delayMillis);
							else simulatedNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(delayMillis));
						}
						String body;
						if (path.contains("/robot/")) body = new JsonObject().add("synthetic", "-----BEGIN CERTIFICATE-----\n" + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(store.getCertificate("synthetic").getEncoded()) + "\n-----END CERTIFICATE-----\n").toString();
						else if (path.equals("/token")) body = "{\"access_token\":\"synthetic\",\"expires_in\":3600,\"token_type\":\"Bearer\"}";
						else body = "{\"users\":[{\"localId\":\"synthetic\",\"disabled\":" + behavior.disabled + ",\"validSince\":\"1\"}]}";
						byte[] content = body.getBytes(StandardCharsets.UTF_8);
						int status = special ? behavior.status : 200;
						peer.getOutputStream().write(("HTTP/1.1 " + status + " Synthetic\r\nContent-Type: application/json\r\nCache-Control: max-age=" + behavior.maxAge + "\r\nContent-Length: " + content.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
						peer.getOutputStream().write(content); peer.getOutputStream().flush(); active = null;
					}
				} catch (Throwable stopped) { if (!server.isClosed() && behavior.delayMillis == 0 && !behavior.stall) failure = stopped; }
			});
		}
		int port() { return server.getLocalPort(); }
		PrivateKey privateKey() throws Exception { return (PrivateKey) store.getKey("synthetic", "synthetic".toCharArray()); }
		SslContextFactory.Client clientTrust() throws Exception {
			KeyStore trust = KeyStore.getInstance("PKCS12"); trust.load(null, null); trust.setCertificateEntry("synthetic", store.getCertificate("synthetic"));
			SslContextFactory.Client ssl = new SslContextFactory.Client(); ssl.setTrustStore(trust); ssl.setEndpointIdentificationAlgorithm("HTTPS"); return ssl;
		}
		String token() throws Exception {
			long now = Instant.now().getEpochSecond(); Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
			String header = encoder.encodeToString("{\"alg\":\"RS256\",\"kid\":\"synthetic\"}".getBytes(StandardCharsets.UTF_8));
			String claims = new JsonObject().add("aud", PROJECT).add("iss", "https://securetoken.google.com/" + PROJECT).add("sub", "synthetic").add("iat", now).add("auth_time", now).add("exp", now + 3600).toString();
			String payload = header + "." + encoder.encodeToString(claims.getBytes(StandardCharsets.UTF_8));
			Signature signature = Signature.getInstance("SHA256withRSA"); signature.initSign(privateKey()); signature.update(payload.getBytes(StandardCharsets.US_ASCII));
			return payload + "." + encoder.encodeToString(signature.sign());
		}
		@Override public void close() throws Exception {
			server.close(); Socket peer = active; if (peer != null) peer.close(); thread.join(2_000);
			assertFalse(thread.isAlive()); if (failure != null) throw new AssertionError("TLS fixture failed", failure);
		}
	}
}
