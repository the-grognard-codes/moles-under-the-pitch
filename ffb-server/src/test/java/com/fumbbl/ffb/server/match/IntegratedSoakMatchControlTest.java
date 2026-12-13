package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IntegratedSoakMatchControlTest {
	private static final String MATCH = "12345678-1234-1234-1234-123456789abc";

	@Test void acceptsAnExactRevisionAndDefaultsToEviction() {
		assertEquals(new IntegratedSoakMatchControl.Command("soak-restore-1-24", MATCH, 24, "evict"),
			IntegratedSoakMatchControl.Command.parse(command(24).toString()));
	}

	@Test void permitsExpiryOnlyForTheDisposableInitialRevision() {
		assertEquals("expire", IntegratedSoakMatchControl.Command.parse(command(0).add("operation", "expire").toString()).operation());
		assertThrows(IllegalArgumentException.class,
			() -> IntegratedSoakMatchControl.Command.parse(command(24).add("operation", "expire").toString()));
	}

	@Test void rejectsMalformedIdentitiesUnexpectedFieldsAndUnknownCommands() {
		var malformed = new JsonObject[] { command(24).set("matchId", "../unknown"),
			command(24).set("requestId", "line\nbreak"), command(24).add("debug", true), command(24).add("operation", "restore"),
			command(-1) };
		for (JsonObject request : malformed) {
			assertThrows(IllegalArgumentException.class, () -> IntegratedSoakMatchControl.Command.parse(request.toString()));
		}
	}

	private JsonObject command(int revision) {
		return new JsonObject().add("requestId", "soak-restore-1-24").add("matchId", MATCH).add("expectedRevision", revision);
	}
}
