package dev.minecp;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;

import java.util.Objects;

/** Before the server loads its data packs: adds the plugin's own (src/main/resources/datapack), so its advancements, diseases and enchantment are always there. */
@SuppressWarnings("UnstableApiUsage")
public final class Bootstrap implements PluginBootstrap {
    @Override
    public void bootstrap(BootstrapContext context) {
        context.getLifecycleManager().registerEventHandler(LifecycleEvents.DATAPACK_DISCOVERY.newHandler(event -> {
            try {
                event.registrar().discoverPack(Objects.requireNonNull(getClass().getResource("/datapack")).toURI(), "minecp");
            } catch (java.net.URISyntaxException | java.io.IOException e) {
                throw new IllegalStateException("Couldn't add the plugin's data pack", e);
            }
        }));
    }
}
