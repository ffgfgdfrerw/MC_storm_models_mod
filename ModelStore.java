package com.stormshard.stormmodels.client;

import com.google.gson.JsonObject;
import com.stormshard.stormmodels.StormModels;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.loader.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.model.*;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.texture.DynamicTexture;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class ModelStore {

    // Пороги LOD, в блоках: дальше — крупнее детали остаются видимыми
    public static final float LOD_NEAR = 24f;  // ближе — рисуем всё
    public static final float LOD_MID  = 48f;  // до этого — прячем детали < 0.4 блока
    public static final float LOD_FAR  = 96f;  // до этого — прячем детали < 1 блока

    /** Верхняя ветвь модели: пивот в blockbench-единицах + радиус поддерева. */
    public static class BoneNode {
        public final String name;
        public final float px, py, pz;
        public final float radius; // в blockbench-единицах (16 = 1 блок)
        public final ModelPart part;

        public BoneNode(String name, float[] pivot, float radius, ModelPart part) {
            this.name = name;
            this.px = pivot[0]; this.py = pivot[1]; this.pz = pivot[2];
            this.radius = radius;
            this.part = part;
        }
    }

    public static class Loaded {
        public final Identifier texture;
        public final ModelPart root;
        public final List<BBModelParser.Anim> anims;
        public final List<BoneNode> branches = new ArrayList<>();

        public Loaded(Identifier t, ModelPart r, List<BBModelParser.Anim> a) {
            texture = t; root = r; anims = a;
        }
    }

    private static final Map<UUID, Loaded> MODELS = new HashMap<>();

    public static Loaded get(UUID id) { return MODELS.get(id); }

    /** Blockbench (Y вверх, 16 ед = блок, ступни на y=0) -> модельные координаты (Y вниз, ступни на y=24). */
    public static float toJavaY(float bbY) { return 36f - bbY; }
    /** Знаки вращения Blockbench -> Java. Если анимация крутится не туда — поменяйте константы. */
    public static final boolean FLIP_X = true, FLIP_Y = true, FLIP_Z = false;

    public static Loaded build(BBModelParser.Parsed p, Identifier texId) throws Exception {
        ModelData data = new ModelData();
        ModelPartData root = data.getRoot();
        buildBoneTree(p.root, root);
        ModelPart model = TexturedModelData.of(data, p.texW, p.texH).createModel();

        Loaded loaded = new Loaded(texId, model, p.anims);

        // Предрасчёт ветвей верхнего уровня: пивот + радиус поддерева для culling
        for (BBModelParser.Bone top : p.root.children) {
            ModelPart part = model.getChild(top.name);
            if (part == null) continue;
            loaded.branches.add(new BoneNode(top.name, top.origin, subtreeRadius(top, top.origin), part));
        }
        return loaded;
    }

    private static void buildBoneTree(BBModelParser.Bone bone, ModelPartData parent) {
        float px = bone.origin[0], py = toJavaY(bone.origin[1]), pz = bone.origin[2];
        ModelPartData part = parent.addChild(bone.name,
                ModelPartBuilder.create().uv(0, 0),
                ModelTransform.pivot(px, py, pz));

        for (JsonObject cube : bone.cubes) {
            float[] from = arr3(cube.get("from")), to = arr3(cube.get("to"));
            float w = to[0] - from[0], h = to[1] - from[1], d = to[2] - from[2];
            if (w <= 0 || h <= 0 || d <= 0) continue;
            int[] uv = new int[]{0, 0};
            if (cube.has("uv") && cube.get("uv").isJsonArray()) {
                uv[0] = cube.getAsJsonArray("uv").get(0).getAsInt();
                uv[1] = cube.getAsJsonArray("uv").get(1).getAsInt();
            }
            part.addChild(cube.has("name") ? cube.get("name").getAsString() : "cube_" + UUID.randomUUID(),
                    ModelPartBuilder.create().uv(uv[0], uv[1])
                            .cuboid(from[0] - bone.origin[0],
                                    toJavaY(to[1]) - py,
                                    from[2] - bone.origin[2],
                                    w, h, d),
                    ModelTransform.pivot(0, 0, 0));
        }
        for (BBModelParser.Bone child : bone.children)
            buildBoneTree(child, part);
    }

    /** Радиус поддерева: самая дальняя точка кубов и дочерних пивотов от пивота верхушки. */
    private static float subtreeRadius(BBModelParser.Bone bone, float[] pivot) {
        float max = 0.5f;
        for (JsonObject cube : bone.cubes) {
            float[] from = arr3(cube.get("from")), to = arr3(cube.get("to"));
            for (float[] c : new float[][]{from, to}) {
                float d = dist(c[0] - pivot[0], c[1] - pivot[1], c[2] - pivot[2]);
                if (d > max) max = d;
            }
        }
        for (BBModelParser.Bone child : bone.children) {
            float d = dist(child.origin[0] - pivot[0], child.origin[1] - pivot[1], child.origin[2] - pivot[2]);
            d += subtreeRadius(child, child.origin);
            if (d > max) max = d;
        }
        return max;
    }

    private static float dist(float x, float y, float z) { return MathHelper.sqrt(x * x + y * y + z * z); }

    private static float[] arr3(com.google.gson.JsonElement e) {
        if (e == null || !e.isJsonArray()) return new float[]{0, 0, 0};
        var a = e.getAsJsonArray();
        return new float[]{
                a.size() > 0 ? a.get(0).getAsFloat() : 0,
                a.size() > 1 ? a.get(1).getAsFloat() : 0,
                a.size() > 2 ? a.get(2).getAsFloat() : 0};
    }

    /** Применяет активную анимацию к костям модели. time в секундах. */
    public static void applyAnim(Loaded loaded, float time) {
        for (BBModelParser.Anim anim : loaded.anims) {
            float t = anim.loop && anim.length > 0 ? time % anim.length : Math.min(time, anim.length);
            anim.bones.forEach((boneName, frames) -> {
                ModelPart mp;
                try { mp = loaded.root.getChild(boneName); } catch (Exception ex) { return; }
                if (mp == null) return;
                BBModelParser.Keyframe a = frames.get(0), b = frames.get(frames.size() - 1);
                for (int i = 0; i < frames.size() - 1; i++)
                    if (frames.get(i).t <= t && frames.get(i + 1).t >= t) {
                        a = frames.get(i); b = frames.get(i + 1); break;
                    }
                float k = b.t > a.t ? (t - a.t) / (b.t - a.t) : 0f;
                if (a.rot != null && b.rot != null) {
                    mp.setAngles(
                            rad(FLIP_X ? -MathHelper.lerp(k, a.rot[0], b.rot[0]) : MathHelper.lerp(k, a.rot[0], b.rot[0])),
                            rad(FLIP_Y ? -MathHelper.lerp(k, a.rot[1], b.rot[1]) : MathHelper.lerp(k, a.rot[1], b.rot[1])),
                            rad(FLIP_Z ? -MathHelper.lerp(k, a.rot[2], b.rot[2]) : MathHelper.lerp(k, a.rot[2], b.rot[2])));
                }
                if (a.pos != null && b.pos != null) {
                    mp.pivotX = MathHelper.lerp(k, a.pos[0], b.pos[0]);
                    mp.pivotY = toJavaY(MathHelper.lerp(k, a.pos[1], b.pos[1]));
                    mp.pivotZ = MathHelper.lerp(k, a.pos[2], b.pos[2]);
                }
            });
        }
    }
    private static float rad(float deg) { return (float) Math.toRadians(deg); }

    /** Приём модели от сети: парсим, регистрируем текстуру, строим ветви. */
    public static void put(UUID id, byte[] data) {
        clear(id);
        try {
            BBModelParser.Parsed p = BBModelParser.parse(data);
            NativeImage img = NativeImage.read(new ByteArrayInputStream(p.texture));
            Identifier tex = Identifier.of(StormModels.MOD_ID, "tex_" + id.toString().replace("-", ""));
            MinecraftClient.getInstance().getTextureManager().registerTexture(tex, new DynamicTexture(img));
            Loaded loaded = build(p, tex);
            MODELS.put(id, loaded);
            StormModels.LOGGER.info("Модель {} загружена: {} ветвей для culling", id, loaded.branches.size());
        } catch (Exception e) {
            StormModels.LOGGER.error("Не удалось разобрать модель {}", id, e);
        }
    }

    public static void clear(UUID id) {
        Loaded old = MODELS.remove(id);
        if (old != null)
            MinecraftClient.getInstance().getTextureManager().destroyTexture(old.texture);
    }

    /** Ищет файл модели в config/stormmodels и отправляет на сервер чанками. */
    public static void sendLocalModel(UUID self) {
        try {
            Path dir = FabricLoader.getInstance().getConfigDir().resolve("stormmodels");
            for (String name : new String[]{"mymodel.cpmmodel", "mymodel.bbmodel", "mymodel.cpmproject", "model.json"}) {
                Path f = dir.resolve(name);
                if (!Files.exists(f)) continue;
                byte[] data = Files.readAllBytes(f);
                sendChunked(data, name.endsWith(".cpmmodel"));
                if (!name.endsWith(".cpmmodel")) {
                    // парсим и локально, чтобы модель была видна самому игроку
                    put(self, data);
                }
                StormModels.LOGGER.info("Отправлена модель {} ({} байт)", name, data.length);
                return;
            }
        } catch (Exception e) {
            StormModels.LOGGER.error("Ошибка отправки модели", e);
        }
    }

    private static void sendChunked(byte[] data, boolean isCpmModel) {
        PacketByteBuf b = PacketByteBufs.create();
        b.writeVarInt((data.length + StormModels.CHUNK_SIZE - 1) / StormModels.CHUNK_SIZE);
        b.writeBoolean(isCpmModel);
        ClientPlayNetworking.send(StormModels.C_BEGIN, b);
        for (int i = 0; i < data.length; i += StormModels.CHUNK_SIZE) {
            int end = Math.min(data.length, i + StormModels.CHUNK_SIZE);
            PacketByteBuf c = PacketByteBufs.create();
            c.writeByteArray(Arrays.copyOfRange(data, i, end));
            ClientPlayNetworking.send(StormModels.C_CHUNK, c);
        }
        ClientPlayNetworking.send(StormModels.C_FINISH, PacketByteBufs.create());
    }
}
