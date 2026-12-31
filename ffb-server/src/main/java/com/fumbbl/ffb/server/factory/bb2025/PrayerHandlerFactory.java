package com.fumbbl.ffb.server.factory.bb2025;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.RulesCollection;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.inducement.Prayer;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.server.inducements.bb2025.prayers.PrayerHandler;
import com.fumbbl.ffb.util.Scanner;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

@FactoryType(FactoryType.Factory.PRAYER_HANDLER)
@RulesCollection(RulesCollection.Rules.BB2025)
public class PrayerHandlerFactory implements INamedObjectFactory<PrayerHandler> {

	private final Set<PrayerHandler> handlers = new LinkedHashSet<>();

	@Override
	public PrayerHandler forName(String pName) {
		return handlers.stream().filter(handler -> handler.getName().equalsIgnoreCase(pName)).findFirst().orElse(null);
	}

	public Optional<PrayerHandler> forPrayer(Prayer prayer) {
		return handlers.stream().filter(handler -> handler.handles(prayer)).findFirst();
	}

	@Override
	public void initialize(Game game) {
		for (var handler : new Scanner<>(PrayerHandler.class).getSubclassInstances(game.getOptions())) {
			if (handler.handledPrayer() == null || forPrayer(handler.handledPrayer()).isPresent())
				throw new IllegalStateException("Invalid prayer handler " + handler.getName());
			handlers.add(handler);
		}
	}
}
