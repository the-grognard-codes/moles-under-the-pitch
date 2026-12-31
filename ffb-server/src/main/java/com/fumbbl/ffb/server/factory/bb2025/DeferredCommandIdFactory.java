package com.fumbbl.ffb.server.factory.bb2025;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.RulesCollection;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.server.factory.StoredNames;
import com.fumbbl.ffb.server.step.DeferredCommandId;

@FactoryType(FactoryType.Factory.DEFERRED_COMMAND_ID)
@RulesCollection(RulesCollection.Rules.BB2025)
public class DeferredCommandIdFactory implements INamedObjectFactory<DeferredCommandId> {
	private static final StoredNames<DeferredCommandId> IDS = new StoredNames<>(DeferredCommandId.values());

	@Override
	public DeferredCommandId forName(String name) {
		return IDS.require(name);
	}

	@Override
	public void initialize(Game game) {
	}

}
