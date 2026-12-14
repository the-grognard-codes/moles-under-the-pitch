package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.FantasyFootballServer;
import com.fumbbl.ffb.server.net.ServerCommunication;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.eclipse.jetty.ee8.servlet.ServletContextHandler;
import org.eclipse.jetty.ee8.websocket.server.config.JettyWebSocketServletContainerInitializer;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Loopback contract for the v2-only servlet surface and WebSocket upgrade boundary. */
class BrowserV2RouteTest {
	private BrowserV2Adapter adapter;
	private ServerCommunication communication;
	private Server jetty;
	private int port;

	@BeforeEach void startJetty() throws Exception {
		startJetty(null);
	}

	private void startJetty(String proxyProfile) throws Exception {
		FantasyFootballServer server = mock(FantasyFootballServer.class);
		communication = mock(ServerCommunication.class);
		adapter = mock(BrowserV2Adapter.class);
		when(server.getCommunication()).thenReturn(communication);
		when(server.getProperty(anyString())).thenReturn(null);
		when(server.getProperty("local.browser.v2.proxy.profile")).thenReturn(proxyProfile);
		when(communication.execute(any(Runnable.class))).thenAnswer(call -> { ((Runnable) call.getArgument(0)).run(); return true; });
		jetty = new Server();
		ServerConnector connector = new ServerConnector(jetty); connector.setHost("127.0.0.1"); connector.setPort(0); jetty.addConnector(connector);
		connector.open(); port = connector.getLocalPort();
		when(server.getProperty("server.base")).thenReturn("http://127.0.0.1:" + port);
		ServletContextHandler context = new ServletContextHandler(); context.setContextPath("/");
		JettyWebSocketServletContainerInitializer.configure(context, null);
		BrowserV2Runtime.mountRoutes(context, server, adapter);
		jetty.setHandler(context); jetty.start(); port = connector.getLocalPort();
	}

	@AfterEach void stopJetty() throws Exception { if (jetty != null) jetty.stop(); }

	@Test
	@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "MUTP_VIEWER_EXPIRY", matches = "1")
	void liveViewerExpiry() throws Exception {
		ViewerExpiryFixture fixture = new ViewerExpiryFixture();
		doAnswer(call -> {
			fixture.receive(call.getArgument(0), call.getArgument(1));
			return null;
		}).when(adapter).receive(any(BrowserConnection.class), anyString());
		Process probe = new ProcessBuilder("node", "../browser-client/test/viewer-expiry.mjs", Integer.toString(port))
			.inheritIO().start();
		try {
			assertTrue(probe.waitFor(60, TimeUnit.SECONDS));
			assertEquals(0, probe.exitValue());
		} finally {
			probe.destroyForcibly();
		}
	}

	@Test void localHealthReportsEngineStatus() throws Exception {
		when(communication.isHealthy()).thenReturn(true, false);
		assertTrue(http("/health/engine").startsWith("HTTP/1.1 204"));
		assertTrue(http("/health/engine").startsWith("HTTP/1.1 503"));
	}

	@Test void realIpv6ConnectorReportsEngineStatusWhenLoopbackIsAvailable() throws Exception {
		InetAddress loopback = InetAddress.getByName("::1");
		try (ServerSocket probe = new ServerSocket()) {
			probe.bind(new InetSocketAddress(loopback, 0));
		} catch (IOException unavailable) {
			assumeTrue(false, "IPv6 loopback unavailable: " + unavailable.getClass().getSimpleName());
		}
		ServerConnector ipv6 = new ServerConnector(jetty);
		ipv6.setHost("::1"); ipv6.setPort(0);
		jetty.addConnector(ipv6); ipv6.start();
		when(communication.isHealthy()).thenReturn(true, false);
		for (int expected : new int[] { 204, 503 }) {
			try (Socket socket = new Socket()) {
				socket.connect(new InetSocketAddress(loopback, ipv6.getLocalPort()), 5000);
				socket.setSoTimeout(5000);
				socket.getOutputStream().write(("GET /health/engine HTTP/1.1\r\nHost: [::1]:" + ipv6.getLocalPort()
					+ "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
				socket.getOutputStream().flush();
				assertTrue(header(socket.getInputStream()).startsWith("HTTP/1.1 " + expected));
			}
		}
	}

	@Test void healthAcceptsAllNumericLoopbackFormsWithoutUsingForwardedHeaders() {
		for (String address : new String[] { "127.0.0.1", "127.0.0.2", "::1", "0:0:0:0:0:0:0:1", "::1%0", "[::1]", "[0:0:0:0:0:0:0:1]", "[::1%0]", "[::1%eth0]" }) {
			FantasyFootballServer server = mock(FantasyFootballServer.class);
			ServerCommunication worker = mock(ServerCommunication.class);
			when(server.getCommunication()).thenReturn(worker);
			when(worker.isHealthy()).thenReturn(true);
			HttpServletRequest request = mock(HttpServletRequest.class);
			HttpServletResponse response = mock(HttpServletResponse.class);
			when(request.getRemoteAddr()).thenReturn(address);
			when(request.getHeader("X-Forwarded-For")).thenReturn("192.0.2.10");
			new BrowserV2Runtime.EngineHealthServlet(server).doGet(request, response);
			verify(response).setStatus(HttpServletResponse.SC_NO_CONTENT);
		}
	}

	@Test void healthRejectsHostnamesAndMalformedAddressesWithoutResolvingThem() {
		for (String address : new String[] { "localhost", "bad.invalid", "deadbeef", "zzz:1", "999.0.0.1", "127.0.0.1.", "", "::invalid", "192.0.2.10", "2001:db8::1", "[fe80::1%eth0]", "[2001:db8::1]", ":", "1:2:3" }) {
			FantasyFootballServer server = mock(FantasyFootballServer.class);
			HttpServletRequest request = mock(HttpServletRequest.class);
			HttpServletResponse response = mock(HttpServletResponse.class);
			when(request.getRemoteAddr()).thenReturn(address);
			new BrowserV2Runtime.EngineHealthServlet(server).doGet(request, response);
			verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
			verifyNoInteractions(server);
		}
	}

	@Test void hostLikeInputsNeverReachAnAddressParser() {
		try (MockedStatic<InetAddress> addresses = mockStatic(InetAddress.class)) {
			for (String address : new String[] { "deadbeef%:zone", "999.0.0.1%:zone", "999.0.0.1", "127.0.0.1.", ".::1", "[.::1]", ".::1%zone" }) {
				FantasyFootballServer server = mock(FantasyFootballServer.class);
				HttpServletRequest request = mock(HttpServletRequest.class);
				HttpServletResponse response = mock(HttpServletResponse.class);
				when(request.getRemoteAddr()).thenReturn(address);
				new BrowserV2Runtime.EngineHealthServlet(server).doGet(request, response);
				verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
			}
			addresses.verifyNoInteractions();
		}
	}

	@Test void healthHidesStatusFromNonLoopbackPeersEvenWithForwardedLoopbackAddress() {
		FantasyFootballServer server = mock(FantasyFootballServer.class);
		HttpServletRequest request = mock(HttpServletRequest.class);
		HttpServletResponse response = mock(HttpServletResponse.class);
		when(request.getRemoteAddr()).thenReturn("192.0.2.10");
		when(request.getHeader("X-Forwarded-For")).thenReturn("127.0.0.1");
		new BrowserV2Runtime.EngineHealthServlet(server).doGet(request, response);
		verify(response).setStatus(HttpServletResponse.SC_NOT_FOUND);
		verifyNoInteractions(server);
	}

	@Test void devProxyHandoffRequiresExactPublicHostAndOrigin() throws Exception {
		stopJetty(); startJetty("dev");
		try (RawWebSocket socket = open("/browser/v2", new String[] {"https://dev.molesunderthepitch.org"}, "game-dev.molesunderthepitch.org")) {
			assertTrue(socket.header.startsWith("HTTP/1.1 101"), socket.header);
		}
		for (String origin : new String[] {"http://localhost:5000", "https://molesunderthepitch.org"}) {
			try (RawWebSocket socket = open("/browser/v2", new String[] {origin}, "game-dev.molesunderthepitch.org")) {
				assertTrue(socket.header.startsWith("HTTP/1.1 403"), socket.header);
			}
		}
		assertEquals(403, upgradeStatus("/browser/v2", new String[] {"https://dev.molesunderthepitch.org"}));
	}

	@Test void legacyAndAdministrativeRoutesAreNotMounted() throws Exception {
		assertEquals(404, upgradeStatus("/browser/v1", new String[] {"http://localhost:5000"}));
		for (String path : new String[] {"/browser/v1", "/session/v1", "/admin", "/command", "/gamestate", "/backup", "/replay", "/spectator"}) {
			String response = http(path);
			assertTrue(response.startsWith("HTTP/1.1 404"), path + " was exposed: " + response);
		}
		String v2 = http("/browser/v2");
		assertTrue(v2.startsWith("HTTP/1.1 404") || v2.startsWith("HTTP/1.1 405"), v2);
	}

	@Test void websocketRejectsMissingWrongDuplicateOriginAndQuery() throws Exception {
		assertEquals(403, upgradeStatus("/browser/v2", new String[0]));
		assertEquals(403, upgradeStatus("/browser/v2", new String[] {"https://example.invalid"}));
		assertEquals(403, upgradeStatus("/browser/v2", new String[] {"http://localhost:5001"}));
		assertEquals(403, upgradeStatus("/browser/v2", new String[] {"http://127.0.0.1:5173", "https://example.invalid"}));
		assertEquals(403, upgradeStatus("/browser/v2?bearer=forbidden", new String[] {"http://127.0.0.1:5173"}));
	}

	@Test void websocketAcceptsOnlyConfiguredV2LoopbackOrigins() throws Exception {
		for (String origin : new String[] {"http://127.0.0.1:5173", "http://localhost:5173", "http://127.0.0.1:5000", "http://localhost:5000"}) {
			try (RawWebSocket socket = open("/browser/v2", new String[] {origin})) {
				assertTrue(socket.header.startsWith("HTTP/1.1 101"), origin + ": " + socket.header);
			}
		}
	}

	@Test void foreignHostAndOriginVariantsNeverReachTheProtocol() throws Exception {
		for (String host : new String[] {"foreign.invalid:" + port, "127.0.0.1.evil:" + port, "localhost:1", "user@localhost:" + port}) {
			try (RawWebSocket socket = open("/browser/v2", new String[] {"http://localhost:5000"}, host)) {
				assertTrue(socket.header.startsWith("HTTP/1.1 403") || socket.header.startsWith("HTTP/1.1 400"), socket.header);
			}
		}
		for (String origin : new String[] {"null", "http://localhost:5000/", "https://dev.molesunderthepitch.org", "https://molesunderthepitch.org", "http://localhost:5000.evil"})
			assertEquals(403, upgradeStatus("/browser/v2", new String[] {origin}));
		assertEquals(403, upgradeStatus("/browser/v2?", new String[] {"http://localhost:5000"}));
		org.mockito.Mockito.verifyNoInteractions(adapter);
	}

	@Test void websocketAcceptsVersionTwoPathDeliversAuthenticationAndRejectsBinary() throws Exception {
		CountDownLatch received = new CountDownLatch(1);
		doAnswer(call -> { received.countDown(); return null; }).when(adapter).receive(any(BrowserConnection.class), anyString());
		try (RawWebSocket socket = open("/browser/v2", new String[] {"http://localhost:5173"})) {
			assertTrue(socket.header.startsWith("HTTP/1.1 101"), socket.header);
			socket.send(0x1, "{\"version\":2,\"type\":\"authenticate\",\"requestId\":\"auth\",\"bearer\":\"opaque\"}".getBytes(StandardCharsets.UTF_8));
			assertTrue(received.await(5, TimeUnit.SECONDS));
			socket.send(0x2, new byte[] {1});
			assertEquals(1003, socket.closeCode());
		}
	}

	private String http(String path) throws IOException {
		try (Socket socket = socket()) {
			socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
			socket.getOutputStream().flush(); return header(socket.getInputStream());
		}
	}

	private RawWebSocket open(String path, String[] origins) throws IOException {
		return open(path, origins, "127.0.0.1:" + port);
	}
	private RawWebSocket open(String path, String[] origins, String host) throws IOException {
		Socket socket = socket();
		StringBuilder request = new StringBuilder("GET ").append(path).append(" HTTP/1.1\r\nHost: ").append(host)
			.append("\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: ")
			.append(Base64.getEncoder().encodeToString(new byte[16])).append("\r\n");
		for (String origin : origins) request.append("Origin: ").append(origin).append("\r\n");
		request.append("\r\n"); socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.ISO_8859_1)); socket.getOutputStream().flush();
		return new RawWebSocket(socket, header(socket.getInputStream()));
	}
	private int upgradeStatus(String path, String[] origins) throws IOException {
		try (RawWebSocket socket = open(path, origins)) { return Integer.parseInt(socket.header.substring(9, 12)); }
	}

	private Socket socket() throws IOException { Socket socket = new Socket(InetAddress.getByName("127.0.0.1"), port); socket.setSoTimeout(5000); return socket; }
	private String header(InputStream input) throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream(); int matched = 0; byte[] end = "\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
		while (matched < end.length) { int next = input.read(); if (next < 0) break; output.write(next); matched = next == end[matched] ? matched + 1 : next == end[0] ? 1 : 0; }
		return new String(output.toByteArray(), StandardCharsets.ISO_8859_1);
	}

	private static final class RawWebSocket implements AutoCloseable {
		private final Socket socket; private final InputStream input; private final String header; private final SecureRandom random = new SecureRandom();
		private RawWebSocket(Socket socket, String header) throws IOException { this.socket = socket; this.header = header; this.input = socket.getInputStream(); }
		private void send(int opcode, byte[] payload) throws IOException {
			socket.getOutputStream().write(0x80 | opcode); socket.getOutputStream().write(0x80 | payload.length);
			byte[] mask = new byte[4]; random.nextBytes(mask); socket.getOutputStream().write(mask);
			for (int index = 0; index < payload.length; index++) socket.getOutputStream().write(payload[index] ^ mask[index % 4]); socket.getOutputStream().flush();
		}
		private int closeCode() throws IOException {
			assertEquals(0x8, input.read() & 15); int length = input.read() & 127; assertTrue(length >= 2);
			return (input.read() << 8) | input.read();
		}
		@Override public void close() throws IOException { socket.close(); }
	}
}
