package dev.astralwand.fabric;

import dev.astralwand.common.ClientMorphSupport;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/** Client-only support for the visual creature body. */
public final class AstralWandFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientTickEvents.START_CLIENT_TICK.register(ClientMorphSupport::tickBeforeWorld);
        ClientTickEvents.END_CLIENT_TICK.register(ClientMorphSupport::tickAfterWorld);
    }
}
