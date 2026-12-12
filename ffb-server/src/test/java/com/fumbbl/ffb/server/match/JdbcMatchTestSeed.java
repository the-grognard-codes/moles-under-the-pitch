package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

import java.nio.charset.StandardCharsets;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Starts persistence-backed measurement matches through their first regular turn. */
final class JdbcMatchTestSeed {
    void initialize(Statement sql, boolean accounts) throws Exception {
        sql.execute("CREATE TABLE ffb_local_schema(version INT PRIMARY KEY)");
        sql.execute("INSERT INTO ffb_local_schema VALUES (14)");
        migration(sql, "003-prepared-matches");
        migration(sql, "004-completed-matches");
        if (accounts) {
            migration(sql, "006-v2-membership");
            migration(sql, "008-skill-use-preferences");
            migration(sql, "011-expired-match-acknowledgement");
        }
        migration(sql, "012-compact-match");
        migration(sql, "013-compact-playable-until");
    }

    void advanceToTurn(CompactMatchStore store, SetupSession session, String id) {
        long now = System.currentTimeMillis();
        long generation = 1;
        for (int index = 0; index < 100; index++) {
            JsonObject view = session.reply("seed-load", "ACCEPTED", false, "home").get("state").asObject();
            String actor = view.getString("actor", null);
            view = session.reply("seed-load", "ACCEPTED", false, actor).get("state").asObject();
            var actions = view.get("actions").asArray();
            if ("REGULAR".equals(view.getString("turnMode", null))
                && actions.values().stream().anyMatch(action -> "endTurn".equals(action.asObject().getString("kind", null)))) {
                return;
            }
            var request = BogrukEngineFixture.recordedDecision(id, view, "seed-" + index, true);
            JsonObject result = session.apply(actor, request, now);
            assertEquals("ACCEPTED", result.getString("code", null), result::toString);
            assertEquals(CompactMatchWrite.Result.DURABLE, store.commit(id, generation++, session, null, () -> {}));
        }
        throw new AssertionError("Did not reach a regular turn at revision " + session.revision());
    }

    private void migration(Statement sql, String name) throws Exception {
        try (var input = getClass().getResourceAsStream("/local-schema/" + name + ".sql")) {
            assertNotNull(input, name);
            String resource = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            // Give the generated size check a known name for the completion migration.
            if ("003-prepared-matches".equals(name)) resource = resource.replace("CHECK (OCTET_LENGTH(document_json)",
                "CONSTRAINT fixture_prepared_size CHECK (OCTET_LENGTH(document_json)");
            if ("004-completed-matches".equals(name)) resource = resource.replace("${sizeConstraint}", "fixture_prepared_size");
            for (String statement : resource.replaceAll("(?m)^[\\t ]*--[^\\r\\n]*", "").split(";")) {
                if (!statement.isBlank()) sql.execute(statement);
            }
        }
    }
}
