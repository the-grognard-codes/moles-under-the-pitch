package com.fumbbl.ffb.server.step;

import com.fumbbl.ffb.INamedObject;

public enum DeferredCommandId implements INamedObject {
	ANIMAL_SAVAGERY_CANCEL_ACTION("ANIMAL_SAVAGERY_CANCEL_ACTION"),
	ANIMAL_SAVAGERY_CONTROL("ANIMAL_SAVAGERY_CONTROL"),
	DROP_PLAYER("DROP_PLAYER"),
	DROP_PLAYER_FROM_BOMB("DROP_PLAYER_FROM_BOMB"),
	HIT_PLAYER("HIT_PLAYER"),
	RIGHT_STUFF("RIGHT_STUFF"),
	STAND_UP("STAND_UP");

	private final String id;

	DeferredCommandId(String id) {
		this.id = id;
	}

	@Override
	public String getName() {
		return id;
	}
}
