package com.fumbbl.ffb.modifiers;

import com.fumbbl.ffb.FantasyFootballException;
import com.fumbbl.ffb.mechanics.StatsMechanic;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

/** The persisted ID selects one exact operation and stat, never a class supplied by a save. */
public final class TemporaryStatModifierCodec {
	public record Binding(String operation, Class<? extends TemporaryStatModifier> type,
	                      BiFunction<PlayerStatKey, StatsMechanic, TemporaryStatModifier> create) {
		public Binding {
			if (!operation.matches("[a-z]+")) throw new IllegalArgumentException("Invalid modifier operation");
			Objects.requireNonNull(type);
			Objects.requireNonNull(create);
		}
	}

	private record Effect(Binding binding, PlayerStatKey stat) { }

	private static final Map<PlayerStatKey, String> STATS = Map.of(
		PlayerStatKey.MA, "ma", PlayerStatKey.ST, "st", PlayerStatKey.AG, "ag",
		PlayerStatKey.PA, "pa", PlayerStatKey.AV, "av");

	public static final TemporaryStatModifierCodec STANDARD = new TemporaryStatModifierCodec(
		new Binding("increase", TemporaryStatIncrementer.class, TemporaryStatIncrementer::new),
		new Binding("decrease", TemporaryStatDecrementer.class, TemporaryStatDecrementer::new));

	private final Map<Class<? extends TemporaryStatModifier>, Binding> writers = new HashMap<>();
	private final Map<String, Effect> readers = new HashMap<>();

	public TemporaryStatModifierCodec(Binding... bindings) {
		for (Binding binding : bindings) {
			if (writers.putIfAbsent(binding.type(), binding) != null)
				throw new IllegalArgumentException("Ambiguous modifier implementation");
			STATS.forEach((stat, key) -> {
				String id = binding.operation() + ":" + key;
				if (readers.putIfAbsent(id, new Effect(binding, stat)) != null)
					throw new IllegalArgumentException("Ambiguous modifier ID " + id);
			});
		}
	}

	public String encode(TemporaryStatModifier modifier) {
		Binding binding = writers.get(modifier.getClass());
		String stat = STATS.get(modifier.key);
		if (binding == null || stat == null) throw new IllegalArgumentException("Unregistered stat modifier");
		return binding.operation() + ":" + stat;
	}

	public TemporaryStatModifier decode(String id, StatsMechanic mechanic) {
		Effect effect = readers.get(id);
		if (effect == null) throw new FantasyFootballException("Unknown temporary stat modifier " + id);
		var modifier = effect.binding().create().apply(effect.stat(), mechanic);
		if (!id.equals(encode(modifier))) throw new IllegalStateException("Mismatched modifier binding " + id);
		return modifier;
	}
}
