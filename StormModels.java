package com.stormshard.stormmodels;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.util.*;

public class StormModels implements ModInitializer {
    public static final String MOD_ID = "stormmodels";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    public static final Identifier C_BEGIN  = Identifier.of(MOD_ID, "begin");
    public static final Identifier C_CHUNK  = Identifier.of(MOD_ID, "chunk");
    public static final Identifier C_FINISH = Identifier.of(MOD_ID, "finish");
    public static final Identifier S_MODEL  = Identifier.of(MOD_ID, "model");

    public static final int MAX_SIZE   = 20 * 1024 * 1024; // 20 МБ
    public static final int CHUNK_SIZE = 30_000;

    private static class Upload {
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        final boolean cpmModel;
        Upload(boolean cpmModel) { this.cpmModel = cpmModel; }
    }
    private static final Map<UUID, Upload> UPLOADS = new HashMap<>();
    private static final Map<UUID, byte[]> SERVER_MODELS = new HashMap<>();

    @Override
    public void onInitialize() {
        ServerPlayNetworking.registerGlobalReceiver(C_BEGIN, (server, player, handler, buf, rs) -> {
            int total = buf.readVarInt();
            boolean isCpmModel = buf.readBoolean();
            if (total < 1 || total > (MAX_SIZE / CHUNK_SIZE) + 1) {
                LOGGER.warn("{} пытается загрузить модель объёмом {} чанков — лимит 20 МБ",
                        player.getName().getString(), total);
                return;
            }
            synchronized (UPLOADS) { UPLOADS.put(player.getUuid(), new Upload(isCpmModel)); }
        });

        ServerPlayNetworking.registerGlobalReceiver(C_CHUNK, (server, player, handler, buf, rs) -> {
            byte[] data = buf.readByteArray();
            Upload up;
            synchronized (UPLOADS) { up = UPLOADS.get(player.getUuid()); }
            if (up == null) return;
            synchronized (up.buf) {
                if (up.buf.size() + data.length > MAX_SIZE) return;
                up.buf.writeBytes(data);
            }
        });

        ServerPlayNetworking.registerGlobalReceiver(C_FINISH, (server, player, handler, buf, rs) -> {
            Upload up;
            byte[] full;
            synchronized (UPLOADS) {
                up = UPLOADS.remove(player.getUuid());
                if (up == null) return;
                full = up.buf.toByteArray();
            }
            if (full.length == 0 || full.length > MAX_SIZE) return;
            LOGGER.info("Модель от {} принята: {} байт", player.getName().getString(), full.length);

            server.execute(() -> {
                SERVER_MODELS.put(player.getUuid(), full);
                boolean viaCpm = up.cpmModel && CpmCompat.available();
                if (viaCpm) {
                    CpmCompat.pushToCpm(player, full);
                } else {
                    // рассылаем всем, включая отправителя — чтобы модель была видна и ему самому
                    PacketByteBuf b = PacketByteBufs.create();
                    b.writeUuid(player.getUuid());
                    b.writeByteArray(full);
                    for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList())
                        ServerPlayNetworking.send(other, S_MODEL, b);
                }
            });
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            UUID joined = handler.player.getUuid();
            SERVER_MODELS.forEach((id, data) -> {
                if (id.equals(joined)) return;
                PacketByteBuf b = PacketByteBufs.create();
                b.writeUuid(id);
                b.writeByteArray(data);
                ServerPlayNetworking.send(handler.player, S_MODEL, b);
            });
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            SERVER_MODELS.remove(handler.player.getUuid());
            synchronized (UPLOADS) { UPLOADS.remove(handler.player.getUuid()); }
            CpmCompat.resetModel(handler.player);
        });

        LOGGER.info("Storm Models 1.2.0 запущен (Minecraft 1.21.11)");
    }
}
