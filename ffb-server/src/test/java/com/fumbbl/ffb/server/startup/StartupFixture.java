package com.fumbbl.ffb.server.startup;

import com.fumbbl.ffb.FactoryManager;
import com.fumbbl.ffb.engine.NativeBindings;
import com.fumbbl.ffb.server.FantasyFootballServer;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

public final class StartupFixture {
    public FactoryManager factories() {
        var inventory = new Bb2025Inventory();
        return new FactoryManager(new NativeBindings(inventory.contract(), inventory.entries()));
    }

    public void install(FantasyFootballServer server) {
        install(server, false);
    }

    public void install(FantasyFootballServer server, boolean reversed) {
        when(server.getFactorySource()).thenReturn(server);
        when(server.forContext(any())).thenReturn(server);
        var startup = new EngineStartup();
        var services = reversed
            ? startup.seal(server, new Bb2025Inventory().entries().reversed(), List.of(startup.standardDefinition()))
            : startup.production(server);
        when(server.getFactoryManager()).thenReturn(services.factories());
        when(server.getFactory(any())).thenAnswer(invocation -> services.application().get(invocation.getArgument(0)));
        when(server.rulesResolver()).thenReturn(services.resolver());
        when(server.presentation()).thenReturn(services.presentation());
        when(server.teamCatalogs()).thenReturn(services.catalogs());
    }
}
