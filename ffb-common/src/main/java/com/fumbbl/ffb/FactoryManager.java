package com.fumbbl.ffb;

import com.fumbbl.ffb.FactoryType.Factory;
import com.fumbbl.ffb.FactoryType.FactoryContext;
import com.fumbbl.ffb.engine.NativeBindings;
import com.fumbbl.ffb.factory.INamedObjectFactory;
import com.fumbbl.ffb.model.GameOptions;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

public final class FactoryManager {
    private final NativeBindings bindings;

    public FactoryManager(NativeBindings bindings) {
        this.bindings = bindings;
    }

    public NativeBindings bindings() {
        return bindings;
    }

    public Map<Factory, INamedObjectFactory<?>> applicationFactories() {
        return create(FactoryContext.APPLICATION);
    }

    public Map<Factory, INamedObjectFactory<?>> gameFactories(GameOptions options) {
        options.getRulesVersion();
        return create(FactoryContext.GAME);
    }

    private Map<Factory, INamedObjectFactory<?>> create(FactoryContext context) {
        Map<Factory, INamedObjectFactory<?>> factories = new EnumMap<>(Factory.class);
        bindings.family(INamedObjectFactory.class).forEach((name, type) -> {
            Factory key = Factory.valueOf(name);
            if (key.context != context) return;
            var rules = type.getAnnotation(RulesCollection.class);
            var annotation = type.getAnnotation(FactoryType.class);
            if (annotation == null || annotation.value() != key || rules == null
                || (context == FactoryContext.APPLICATION && rules.value() != RulesCollection.Rules.COMMON)) {
                throw new FantasyFootballException("Invalid factory for " + key + ": " + type);
            }
            try {
                factories.put(key, (INamedObjectFactory<?>) type.getConstructor().newInstance());
            } catch (ReflectiveOperationException failure) {
                throw new FantasyFootballException("Cannot construct factory " + name, failure);
            }
        });
        return Collections.unmodifiableMap(factories);
    }
}
