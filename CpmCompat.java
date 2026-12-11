package com.stormshard.stormmodels;

import com.tom.cpm.api.ICommonAPI;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.Base64;

public class CpmCompat implements com.tom.cpm.api.ICPMPlugin {
    private static ICommonAPI common;
    private static boolean clientSide;

    @Override
    public void initClient(com.tom.cpm.api.IClientAPI api) { clientSide = true; }

    @Override
    public void initCommon(ICommonAPI api) {
        common = api;
        StormModels.LOGGER.info("CPM обнаружен — модели будут видны всем игрокам с CPM");
    }

    @Override
    public String getOwnerModId() { return StormModels.MOD_ID; }

    public static boolean available() { return common != null; }

    /** Отдаёт модель игрока в CPM — дальше CPM сам синхронизирует её со своими клиентами. */
    public static void pushToCpm(ServerPlayerEntity player, byte[] cpmModel) {
        if (common == null) return;
        try {
            String base64 = Base64.getEncoder().encodeToString(cpmModel);
            common.setPlayerModel(PlayerEntity.class, player, base64, false, false);
        } catch (Throwable t) {
            StormModels.LOGGER.error("Не удалось передать модель в CPM", t);
        }
    }

    public static void resetModel(ServerPlayerEntity player) {
        if (common == null) return;
        try { common.resetPlayerModel(PlayerEntity.class, player); } catch (Throwable ignored) {}
    }
}
