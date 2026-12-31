package com.fumbbl.ffb.server.step;

import java.util.Map;
import java.util.stream.Collectors;

/** Only parameters carried by a suspended continuation have storage IDs. */
public enum StoredStepParameters {
	CONSUMED(Map.of(
		"BLOCK_ROLL", StepParameterKey.BLOCK_ROLL,
		"BLOCK_RESULT", StepParameterKey.BLOCK_RESULT,
		"DICE_INDEX", StepParameterKey.DICE_INDEX,
		"NR_OF_DICE", StepParameterKey.NR_OF_DICE,
		"STARTING_PUSHBACK_SQUARE", StepParameterKey.STARTING_PUSHBACK_SQUARE,
		"DEFENDER_PUSHED", StepParameterKey.DEFENDER_PUSHED,
		"FOLLOWUP_CHOICE", StepParameterKey.FOLLOWUP_CHOICE,
		"OLD_DEFENDER_STATE", StepParameterKey.OLD_DEFENDER_STATE,
		"INJURY_RESULT", StepParameterKey.INJURY_RESULT)),
	VICTIM_STATE(Map.of(
		"THROWN_PLAYER_STATE", StepParameterKey.THROWN_PLAYER_STATE,
		"OLD_DEFENDER_STATE", StepParameterKey.OLD_DEFENDER_STATE));

	private final Map<String, StepParameterKey> readers;
	private final Map<StepParameterKey, String> writers;

	StoredStepParameters(Map<String, StepParameterKey> readers) {
		this.readers = readers;
		writers = readers.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getValue, Map.Entry::getKey));
	}

	public String encode(StepParameterKey key) {
		String id = writers.get(key);
		if (id == null) throw new IllegalArgumentException("Unregistered " + this + " parameter " + key);
		return id;
	}

	public StepParameterKey decode(String id) {
		StepParameterKey key = readers.get(id);
		if (key == null) throw new IllegalArgumentException("Unknown " + this + " parameter " + id);
		return key;
	}
}
