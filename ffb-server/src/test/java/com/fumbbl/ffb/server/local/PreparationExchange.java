package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.match.PreparationResult;
import com.fumbbl.ffb.server.match.V2PreparationService;
import com.fumbbl.ffb.server.match.command.PreparationCommand;

import com.eclipsesource.json.JsonObject;

/** Exercise the production conversion on both sides of the preparation service fixtures. */
public final class PreparationExchange {
	private final BrowserMatchCommands commands = new BrowserMatchCommands();

	public JsonObject send(V2PreparationService service, String account, JsonObject request) {
		if (commands.preparation(request) instanceof PreparationCommand.ForAccount command)
			return reply(service.handle(account, command));
		throw new AssertionError("Expected an account preparation command");
	}

	public JsonObject reply(PreparationResult result) {
		return commands.prepared(result, true).add("version", 2);
	}
}
