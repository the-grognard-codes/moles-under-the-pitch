package com.fumbbl.ffb.server.db;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ContractDatabaseTest {
	@Test void acceptsOnlyTheProvisionedLoopbackTarget() {
		String run = "0123456789abcdef01234567";
		String schema = "mutp_ci_" + run + "_recovery";
		String url = "jdbc:mariadb://127.0.0.1:3306/" + schema;
		var settings = Map.of("CONTRACT_RUN", run, "CONTRACT_SCHEMA", schema,
			"CONTRACT_USER", "mutp_ci", "CONTRACT_PORT", "3306");
		assertEquals(url, ContractDatabase.validate(url, settings));
		assertThrows(IllegalArgumentException.class, () -> ContractDatabase.validate(url + "_other", settings));
		assertThrows(IllegalArgumentException.class, () -> ContractDatabase.validate(url.replace("127.0.0.1", "remote"), settings));
		assertThrows(IllegalArgumentException.class, () -> ContractDatabase.validate(null, settings));
		for (String key : settings.keySet()) {
			var incomplete = new HashMap<>(settings);
			incomplete.remove(key);
			assertThrows(IllegalArgumentException.class, () -> ContractDatabase.validate(url, incomplete));
		}
		assertThrows(IllegalArgumentException.class, () -> ContractDatabase.validate(url, Map.of()));
		assertThrows(IllegalArgumentException.class, () -> ContractDatabase.validate(
			"jdbc:mariadb://127.0.0.1:3306/ffb_local", Map.of("PERSISTENCE_CONTRACTS_REQUIRED", "true")));
	}
}
