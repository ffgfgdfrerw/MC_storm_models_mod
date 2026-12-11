package com.stormshard.stormmodels.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public class StormModelFeatureRenderer extends FeatureRenderer<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> {

    public StormModelFeatureRenderer(PlayerEntityRenderer renderer) {
        super(renderer);
    }

    @Override
    public void render(MatrixStack matrices, VertexConsumerProvider vcp, int light,
                       AbstractClientPlayerEntity e, float limbAngle, float limbDistance,
                       float tickDelta, float animProgress, float headYaw, float headPitch) {
        ModelStore.Loaded lm = ModelStore.get(e.getUuid());
        if (lm == null) return;

        float time = (e.age + tickDelta) / 20f;
        ModelStore.applyAnim(lm, time);

        Camera cam = MinecraftClient.getInstance().gameRenderer.getCamera();
        Vec3d camPos = cam.getPos();
        double camYaw = Math.toRadians(cam.getYaw());
        double camPitch = Math.toRadians(cam.getPitch());
        // направление взгляда камеры
        double dirX = -Math.sin(camYaw) * Math.cos(camPitch);
        double dirY = -Math.sin(camPitch);
        double dirZ =  Math.cos(camYaw) * Math.cos(camPitch);

        int fov = MinecraftClient.getInstance().options.getFov().getValue();
        double halfFov = Math.toRadians(fov / 2.0 + 15.0); // +15° запас на FOV-эффекты и качание

        float yaw = e.getYaw();
        float cosYaw = MathHelper.cos(-yaw * MathHelper.RADIANS_PER_DEGREE);
        float sinYaw = MathHelper.sin(-yaw * MathHelper.RADIANS_PER_DEGREE);

        VertexConsumer vc = vcp.getBuffer(RenderLayers.getEntityTranslucent(lm.texture));

        matrices.push();
        matrices.translate(0, 1.5, 0);

        for (ModelStore.BoneNode b : lm.branches) {
            // центр ветви в мире: модельные единицы (1/16 блока) + поворот по yaw игрока
            double localX = b.px / 16.0, localZ = b.pz / 16.0;
            double wx = e.getX() + localX * cosYaw - localZ * sinYaw;
            double wz = e.getZ() + localX * sinYaw + localZ * cosYaw;
            double wy = e.getY() + 1.5 - b.py / 16.0;
            double worldRadius = b.radius / 16.0 + 0.25; // запас на анимацию

            double dx = wx - camPos.x, dy = wy - camPos.y, dz = wz - camPos.z;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

            // LOD: на дистанции прячем мелкие ветви
            if (dist > ModelStore.LOD_FAR && b.radius < 16f) continue;   // < 1 блока
            if (dist > ModelStore.LOD_MID && b.radius < 6.4f) continue;  // < 0.4 блока
            if (dist > ModelStore.LOD_NEAR && b.radius < 1.6f) continue; // < 0.1 блока

            // Frustum: конус обзора камеры
            boolean visible;
            if (dist <= worldRadius + 1.0) {
                visible = true; // камера внутри ветви — рисуем всегда
            } else {
                double dot = (dx * dirX + dy * dirY + dz * dirZ) / dist;
                double margin = Math.atan2(worldRadius, dist);
                visible = dot > Math.cos(halfFov + margin);
            }
            if (!visible) continue;

            matrices.push();
            b.part.render(matrices, vc, light, OverlayTexture.DEFAULT_UV);
            matrices.pop();
        }
        matrices.pop();
    }
}
