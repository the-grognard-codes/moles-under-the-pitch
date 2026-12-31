package com.fumbbl.ffb.json;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.factory.IFactorySource;
import com.fumbbl.ffb.factory.TemporaryStatModifierFactory;
import com.fumbbl.ffb.modifiers.TemporaryStatModifier;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class JsonTemporaryModifiersMapOption extends JsonAbstractOption {
	public JsonTemporaryModifiersMapOption(String pKey) {
		super(pKey);
	}

	public Map<String, Set<TemporaryStatModifier>> getFrom(IFactorySource source, JsonObject jsonObject) {
		Map<String, Set<TemporaryStatModifier>> map = new HashMap<>();

		if (!isDefinedIn(jsonObject)) return map;
		TemporaryStatModifierFactory factory = source.getFactory(FactoryType.Factory.TEMPORARY_STAT_MODIFIER);
		for (JsonObject.Member entry : getValueFrom(jsonObject).asObject()) {
			Set<TemporaryStatModifier> modifiers = new HashSet<>();
			if (map.putIfAbsent(entry.getName(), modifiers) != null)
				throw new IllegalArgumentException("Duplicate temporary modifier source");
			Set<String> ids = new HashSet<>();
			for (JsonValue value : entry.getValue().asArray()) {
				String id = value.asString();
				if (!ids.add(id)) throw new IllegalArgumentException("Duplicate temporary modifier " + id);
				modifiers.add(factory.forName(id));
			}
		}
		return map;
	}

	public void addTo(JsonObject pJsonObject, Map<String, Set<TemporaryStatModifier>> map) {
		JsonObject jsonObject = new JsonObject();
		for (Map.Entry<String, Set<TemporaryStatModifier>> entry : map.entrySet()) {
			JsonArray array = new JsonArray();
			Set<String> ids = new HashSet<>();
			for (TemporaryStatModifier modifier : entry.getValue()) {
				String id = modifier.getName();
				if (!ids.add(id)) throw new IllegalArgumentException("Duplicate temporary modifier " + id);
				array.add(id);
			}
			jsonObject.add(entry.getKey(), array);
		}

		addValueTo(pJsonObject, jsonObject);
	}
}
