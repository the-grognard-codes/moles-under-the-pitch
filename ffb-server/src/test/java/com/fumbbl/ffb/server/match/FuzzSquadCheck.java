package com.fumbbl.ffb.server.match;

import com.fumbbl.ffb.server.team.bb2025.RosterCatalog;

import com.eclipsesource.json.JsonObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** Validate the Node generator's actual output without starting a game for every squad. */
public final class FuzzSquadCheck {
	public static void main(String[] args) throws Exception {
		var human = new RosterCatalog("human");
		var orc = new RosterCatalog("orc");
		int count = 0;
		try (var lines = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
			String line;
			while ((line = lines.readLine()) != null) {
				var squads = JsonObject.readFrom(line);
				BogrukEngineFixture.validateSquad(human, "home", squads.get("home").asArray());
				BogrukEngineFixture.validateSquad(orc, "away", squads.get("away").asArray());
				count++;
			}
		}
		System.out.println(count);
	}
}
