package com.fumbbl.ffb.factory;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.RulesCollection;
import com.fumbbl.ffb.mechanics.Mechanic;
import com.fumbbl.ffb.mechanics.StatsMechanic;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.modifiers.TemporaryStatModifier;
import com.fumbbl.ffb.modifiers.TemporaryStatModifierCodec;

@FactoryType(FactoryType.Factory.TEMPORARY_STAT_MODIFIER)
@RulesCollection(RulesCollection.Rules.COMMON)
public class TemporaryStatModifierFactory implements INamedObjectFactory<TemporaryStatModifier> {

	private Game game;

	@Override
	public TemporaryStatModifier forName(String name) {
		StatsMechanic mechanic = (StatsMechanic) game.getFactory(FactoryType.Factory.MECHANIC).forName(Mechanic.Type.STAT.name());
		return TemporaryStatModifierCodec.STANDARD.decode(name, mechanic);
	}

	@Override
	public void initialize(Game game) {
		this.game = game;
	}
}
