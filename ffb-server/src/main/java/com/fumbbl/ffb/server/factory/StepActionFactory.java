package com.fumbbl.ffb.server.factory;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.RulesCollection;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.server.step.StepAction;

/**
 * 
 * @author Kalimar
 */
@FactoryType(FactoryType.Factory.STEP_ACTION)
@RulesCollection(RulesCollection.Rules.COMMON)
public class StepActionFactory implements INamedObjectFactory<StepAction> {
	private static final StoredNames<StepAction> IDS = new StoredNames<>(StepAction.values());

	@Override
	public StepAction forName(String name) {
		return IDS.require(name);
	}

	@Override
	public void initialize(Game game) {
	}

}
