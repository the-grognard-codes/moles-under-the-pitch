package com.fumbbl.ffb.util;

import com.fumbbl.ffb.FantasyFootballException;
import com.fumbbl.ffb.IKeyedItem;
import com.fumbbl.ffb.RulesCollection;
import com.fumbbl.ffb.engine.NativeBindings;
import com.fumbbl.ffb.model.GameOptions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Function;

/** Adapter for native factories. The owning game supplies the sealed family, never the classpath. */
public final class Scanner<T extends IKeyedItem> {
    private final Class<T> family;

    public Scanner(Class<T> family) {
        this.family = family;
    }

    private NativeBindings bindings(GameOptions options) {
        options.getRulesVersion();
        return options.getGame().getRules().getFactoryManager().bindings();
    }

    public Set<T> getEnumValues(GameOptions options) {
        Set<T> result = new LinkedHashSet<>();
        Set<String> names = new LinkedHashSet<>();
        for (Class<?> type : bindings(options).family(family).values()) {
            if (!type.isEnum() || !type.isAnnotationPresent(RulesCollection.class))
                throw new FantasyFootballException("Invalid enum registration " + type);
            for (T value : type.asSubclass(family).getEnumConstants()) {
                if (!names.add(value.getKey())) throw new FantasyFootballException("Duplicate enum key " + value.getKey());
                result.add(value);
            }
        }
        return Collections.unmodifiableSet(result);
    }

    public Collection<T> getSubclassInstances(GameOptions options) {
        return getInstancesImplementing(options);
    }

    public Collection<T> getInstancesImplementing(GameOptions options) {
        return getInstancesImplementing(options, type -> {
            try {
                return type.getConstructor().newInstance();
            } catch (ReflectiveOperationException failure) {
                throw new FantasyFootballException("Cannot construct " + type.getName(), failure);
            }
        });
    }

    public Collection<T> getInstancesImplementing(GameOptions options, Function<Class<? extends T>, T> create) {
        Collection<T> result = new ArrayList<>();
        bindings(options).family(family).forEach((key, type) -> {
            if (!type.isAnnotationPresent(RulesCollection.class))
                throw new FantasyFootballException("Missing rules annotation on " + type);
            T item = create.apply(type.asSubclass(family));
            if (!key.equals(item.getKey())) throw new FantasyFootballException("Wrong native key for " + type + ", expected " + key);
            result.add(item);
        });
        return result;
    }
}
