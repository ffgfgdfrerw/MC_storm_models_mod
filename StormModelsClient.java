package com.stormshard.stormmodels.client;

import com.stormshard.stormmodels.StormModels;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRendererRegistrationCallback;
import net.minecraft.client.render.entity.PlayerEntityRenderer;

public class StormModelsClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(StormModels.S_MODEL, (client, handler, buf, rs) -> {
            var id = buf.readUuid();
            byte[] data = buf.readByteArray();
            client.execute(() -> ModelStore.put(id, data));
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                ModelStore.sendLocalModel(handler.getPlayer().getUuid()));

        LivingEntityFeatureRendererRegistrationCallback.EVENT.register((entityType, renderer, addFeatures, ctx) -> {
            if (renderer instanceof PlayerEntityRenderer playerRenderer) {
                addFeatures.accept(new StormModelFeatureRenderer(playerRenderer));
            }
        });
    }
}
