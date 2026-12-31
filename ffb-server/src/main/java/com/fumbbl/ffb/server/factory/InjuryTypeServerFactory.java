package com.fumbbl.ffb.server.factory;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FantasyFootballException;
import com.fumbbl.ffb.RulesCollection;
import com.fumbbl.ffb.RulesCollection.Rules;
import com.fumbbl.ffb.factory.IFactorySource;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.injury.InjuryType;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.InjuryTypeConstants;
import com.fumbbl.ffb.server.IServerJsonOption;
import com.fumbbl.ffb.server.injury.injuryType.InjuryTypeServer;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * @author Kalimar
 */
@FactoryType(FactoryType.Factory.INJURY_TYPE_SERVER)
@RulesCollection(Rules.COMMON)
public class InjuryTypeServerFactory implements INamedObjectFactory {

	private final Map<String, InjuryType> injuryTypes;
	private final Map<Class<? extends InjuryType>, InjuryType> injuryTypeMap;

	private final Map<Class<?>, Constructor<? extends InjuryTypeServer>> constructors = new HashMap<>();

	public InjuryTypeServerFactory() {
		injuryTypes = new HashMap<>();
		injuryTypeMap = new HashMap<>();

		try {
			Field[] fields = InjuryTypeConstants.class.getFields();
			for (Field field : fields) {
				int modifiers = field.getModifiers();
				if (Modifier.isStatic(modifiers) && InjuryType.class.isAssignableFrom(field.getType())) {
					addInjuryType((InjuryType) field.get(null));
				}
			}
		} catch (IllegalArgumentException | IllegalAccessException e) {
			throw new FantasyFootballException("Could not initialize injury type factory", e);
		}
	}

	private void addInjuryType(InjuryType injuryType) {
		if (injuryTypes.putIfAbsent(injuryType.getName().toLowerCase(Locale.ROOT), injuryType) != null
			|| injuryTypeMap.putIfAbsent(injuryType.getClass(), injuryType) != null)
			throw new FantasyFootballException("Duplicate injury type " + injuryType.getName());
	}

	public InjuryTypeServer<?> forName(String name) {
		return serverType(namedType(name), null);
	}

	public InjuryTypeServer<?> forClass(Class<? extends InjuryType> c) {
		return serverType(injuryTypeMap.get(c), null);
	}

	public static InjuryTypeServer<?> restore(IFactorySource source, JsonObject saved) {
		JsonValue name = saved.get("injuryType");
		if (name == null || name.isNull()) return null;
		FactoryType.Factory type = FactoryType.Factory.INJURY_TYPE_SERVER;
		InjuryTypeServerFactory factory = source.forContext(type.context).getFactory(type);
		InjuryType typeId = factory.namedType(name.asString());
		if (!typeId.getName().equals(name.asString())) throw new IllegalArgumentException("Noncanonical injury ID");
		return factory.serverType(typeId, IServerJsonOption.INJURY_TYPE_PLAYER_ID.getFrom(source, saved));
	}

	public static void write(JsonObject target, InjuryTypeServer<?> injury) {
		IServerJsonOption.INJURY_TYPE_SERVER.addTo(target, injury);
		if (injury != null && injury.continuationPlayerId() != null) {
			IServerJsonOption.INJURY_TYPE_PLAYER_ID.addTo(target, injury.continuationPlayerId());
		}
	}

	private InjuryType namedType(String name) {
		InjuryType type = name == null ? null : injuryTypes.get(name.toLowerCase(Locale.ROOT));
		if (type == null) throw new IllegalArgumentException("Unknown injury type: " + name);
		return type;
	}

	private InjuryTypeServer<?> serverType(InjuryType injuryType, String playerId) {
		if (injuryType == null) return null;
		var constructor = constructors.get(injuryType.getClass());
		if (constructor == null) throw new IllegalArgumentException("Missing server injury type: " + injuryType.getName());
		try {
			if (constructor.getParameterCount() == 1) return constructor.newInstance(playerId);
			if (playerId != null) throw new IllegalArgumentException("Unexpected injury player");
			return constructor.newInstance();
		} catch (ReflectiveOperationException failure) {
			throw new FantasyFootballException(failure);
		}
	}

	@Override
	public void initialize(Game game) {
		game.getRules().getFactoryManager().bindings().family(InjuryTypeServer.class).forEach((name, type) -> {
			var implementation = type.asSubclass(InjuryTypeServer.class);
			var parent = (ParameterizedType) type.getGenericSuperclass();
			var injury = (Class<?>) parent.getActualTypeArguments()[0];
			if (!injury.getSimpleName().equals(name) || !injuryTypeMap.containsKey(injury))
				throw new FantasyFootballException("Invalid injury registration " + name);
			try {
				boolean player = injury == InjuryTypeConstants.DROP_DODGE_FOR_SPP.getClass()
					|| injury == InjuryTypeConstants.DROP_JUMP.getClass();
				constructors.put(injury, player ? implementation.getConstructor(String.class) : implementation.getConstructor());
			} catch (NoSuchMethodException failure) {
				throw new FantasyFootballException("Missing injury constructor " + name, failure);
			}
		});
	}
}
