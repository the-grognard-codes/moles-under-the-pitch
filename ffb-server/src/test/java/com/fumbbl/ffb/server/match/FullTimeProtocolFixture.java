package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.local.BrowserConnection;
import com.fumbbl.ffb.server.local.BrowserV2Adapter;
import com.fumbbl.ffb.server.local.StateSyncWorker;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Authenticated protocol clients for the format-4 full-time worker measurement. */
final class FullTimeProtocolFixture {
	private static JsonObject request(String type, String name) {
		return new JsonObject().add("version", 2).add("type", type).add("requestId", name);
	}

	private final BrowserV2Adapter adapter;
	private final String id;
	private final Map<String, Recipient> recipients = Map.of("home", new Recipient(), "away", new Recipient(),
		"spectator", new Recipient(), "computer", new Recipient());
	private final String serviceToken;

	FullTimeProtocolFixture(SetupApplication setup, MatchService matches, String id) throws Exception {
		this.id = id;
		Map<String, AuthenticatedPrincipal> principals = new HashMap<>();
		for (String role : List.of("home", "away", "spectator")) {
			ApplicationScope scope = "spectator".equals(role) ? ApplicationScope.SPECTATOR : ApplicationScope.PLAYER;
			principals.put(role, new AuthenticatedPrincipal(UUID.randomUUID().toString(), EnumSet.of(scope), Long.MAX_VALUE));
		}
		MatchMembershipRepository memberships = mock(MatchMembershipRepository.class);
		for (String role : List.of("home", "away")) {
			String account = principals.get(role).accountId();
			when(memberships.find(id, account)).thenReturn(new MatchMembership(id, account, role));
		}
		when(memberships.isActive(id)).thenReturn(true);
		V2PrincipalDirectory directory = mock(V2PrincipalDirectory.class);
		when(directory.reauthorize(any())).thenAnswer(call -> call.getArgument(0));
		when(directory.authorizePublication(eq(id), any(), anyList())).thenAnswer(call -> {
			List<V2PublicationAuthorization.Target> targets = call.getArgument(2);
			Map<Integer, String> roles = new HashMap<>();
			for (int index = 0; index < targets.size(); index++) {
				var target = targets.get(index);
				if (target.audience() == V2PublicationAuthorization.Audience.COMPUTER) roles.put(index, "away");
				for (var principal : principals.entrySet()) {
					if (principal.getValue().equals(target.principal())) roles.put(index, principal.getKey());
				}
			}
			return new V2PublicationAuthorization.Snapshot(roles);
		});
		byte[] token = new byte[32];
		new SecureRandom().nextBytes(token);
		serviceToken = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
		String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(serviceToken.getBytes(StandardCharsets.US_ASCII)));
		V2PreparationService preparation = mock(V2PreparationService.class);
		when(preparation.computerMembershipRole(id)).thenReturn("away");
		adapter = new BrowserV2Adapter(principals::get, new V2MatchAccess(memberships, directory, Clock.systemUTC()),
			setup, matches, preparation, null, new ComputerOpponentService(digest));
	}

	void authenticate(StateSyncWorker worker) throws Exception {
		for (String role : List.of("home", "away", "spectator")) {
			JsonObject reply = send(worker, role, request("authenticate", "auth-" + role).add("bearer", role)
				.add("liveTranscript", true).add("coachChanges", !"spectator".equals(role)));
			assertEquals("ACCEPTED", reply.getString("code", null));
		}
		JsonObject computer = send(worker, "computer", request("authenticateComputer", "auth-computer").add("serviceToken", serviceToken));
		assertEquals("ACCEPTED", computer.getString("code", null));
	}

	void watch(StateSyncWorker worker) throws Exception {
		send(worker, "spectator", request("watch", "watch").add("spectatorChanges", true).add("matchId", id));
	}

	JsonObject load(StateSyncWorker worker, String role, String name) throws Exception {
		return send(worker, role, request("setup", name).add("matchId", id).add("operation", "load"));
	}

	JsonObject send(StateSyncWorker worker, String role, JsonObject request) throws Exception {
		Recipient recipient = recipients.get(role);
		String name = request.getString("requestId", null);
		String message = request.toString();
		return worker.ingress(message, () -> {
			recipient.expectedReply = name;
			recipient.reply = null;
			adapter.receive(recipient, message);
			if (recipient.reply == null) throw new IllegalStateException("No correlated reply for " + name);
			JsonObject reply = recipient.reply;
			recipient.reply = null;
			recipient.expectedReply = null;
			return reply;
		});
	}

	private static final class Recipient implements BrowserConnection {
		private String expectedReply;
		private JsonObject reply;

		@Override public void sendWithOptionalPredecessor(String optional, String mandatory) {
			if (optional != null) send(optional);
			send(mandatory);
		}

		@Override public void send(String message) {
			if (expectedReply == null) return;
			JsonObject value = JsonObject.readFrom(message);
			JsonValue requestId = value.get("requestId");
			if (requestId != null && requestId.isString() && expectedReply.equals(requestId.asString())) reply = value;
		}
	}
}
