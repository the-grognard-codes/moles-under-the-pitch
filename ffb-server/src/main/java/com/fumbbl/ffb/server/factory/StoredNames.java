package com.fumbbl.ffb.server.factory;

import com.fumbbl.ffb.INamedObject;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Exact, unique wire names. A case variant is not an implicit alias. */
public final class StoredNames<T extends INamedObject> {
	private final Map<String, T> ids;

	public StoredNames(T[] values) {
		ids = Arrays.stream(values).collect(Collectors.toUnmodifiableMap(INamedObject::getName, Function.identity()));
	}

	public T require(String name) {
		T value = ids.get(name);
		if (value == null) throw new IllegalArgumentException("Unknown stored ID " + name);
		return value;
	}
}
