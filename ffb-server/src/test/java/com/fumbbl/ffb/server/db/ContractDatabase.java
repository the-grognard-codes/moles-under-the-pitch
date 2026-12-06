package com.fumbbl.ffb.server.db;

import java.util.Map;

/** Checks the exact provisioned target before a contract opens any JDBC connection. */
public final class ContractDatabase {
	private ContractDatabase() { }

	public static String url(String variable) {
		return validate(System.getenv(variable), System.getenv());
	}

	static String validate(String url, Map<String, String> env) {
		boolean managed = env.containsKey("PERSISTENCE_CONTRACTS_REQUIRED") || env.containsKey("CONTRACT_RUN") || env.containsKey("CONTRACT_SCHEMA")
			|| env.containsKey("CONTRACT_USER") || env.containsKey("CONTRACT_PORT")
			|| (url != null && url.contains("/mutp_ci_"));
		if (!managed) return url;
		String run = env.getOrDefault("CONTRACT_RUN", "");
		String schema = env.getOrDefault("CONTRACT_SCHEMA", "");
		String port = env.getOrDefault("CONTRACT_PORT", "");
		if (!run.matches("[a-f0-9]{24}") || !schema.matches("mutp_ci_" + run + "_[a-z0-9]{1,31}")
			|| !port.matches("[0-9]{1,5}") || !"mutp_ci".equals(env.get("CONTRACT_USER"))
			|| !("jdbc:mariadb://127.0.0.1:" + port + "/" + schema).equals(url)) {
			throw new IllegalArgumentException("Contract requires its provisioned loopback schema and account");
		}
		return url;
	}

	public static boolean provisioned() {
		return System.getenv("CONTRACT_RUN") != null;
	}

	public static String user() {
		return provisioned() ? System.getenv("CONTRACT_USER") : "root";
	}
}
