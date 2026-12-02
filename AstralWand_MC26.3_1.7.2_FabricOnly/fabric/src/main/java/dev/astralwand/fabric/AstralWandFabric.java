package dev.astralwand.fabric;

import dev.astralwand.common.ScanManager;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

public final class AstralWandFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        // Force the item registry class to initialize before registries are frozen.
        ModItems.bootstrap();
        ModCreativeTabs.register();
        FabricCommands.register();

        ServerTickEvents.END_SERVER_TICK.register(ScanManager::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                ScanManager.onPlayerDisconnect(handler.player));
    }
}
