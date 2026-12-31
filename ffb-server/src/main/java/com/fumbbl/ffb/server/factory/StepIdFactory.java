package com.fumbbl.ffb.server.factory;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.RulesCollection;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.server.step.StepId;

/**
 * 
 * @author Kalimar
 */
@FactoryType(FactoryType.Factory.STEP_ID)
@RulesCollection(RulesCollection.Rules.COMMON)
public class StepIdFactory implements INamedObjectFactory<StepId> {
	private static final StoredNames<StepId> IDS = new StoredNames<>(StepId.values());

	@Override
	public StepId forName(String name) {
		return IDS.require(name);
	}

	@Override
	public void initialize(Game game) {
	}

}
