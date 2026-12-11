package com.stormshard.stormmodels.client;

import com.google.gson.*;

import java.util.*;

/** Разбирает .bbmodel и .cpmproject (это тоже Blockbench-проект) в модель + анимации. */
public final class BBModelParser {

    public static class Bone {
        public String name;
        public float[] origin;
        public float[] rot; // градусы
        public Bone parent;
        public List<Bone> children = new ArrayList<>();
        public List<JsonObject> cubes = new ArrayList<>();
    }

    public static class Keyframe { public float t; public float[] rot; public float[] pos; }

    public static class Anim {
        public String name;
        public boolean loop;
        public float length;
        public Map<String, List<Keyframe>> bones = new HashMap<>();
    }

    public static class Parsed {
        public Bone root = new Bone();
        public int texW = 256, texH = 256;
        public byte[] texture;
        public List<Anim> anims = new ArrayList<>();
    }

    public static Parsed parse(byte[] data) throws Exception {
        JsonObject m = JsonParser.parseString(new String(data, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        Parsed p = new Parsed();
        p.root.name = "root";
        p.root.origin = new float[]{0, 0, 0};

        // Текстура: первый элемент textures со встроенным data-uri
        JsonObject textures = m.getAsJsonObject("textures");
        if (textures != null) {
            for (Map.Entry<String, JsonElement> e : textures.entrySet()) {
                if (!e.getValue().isJsonObject()) continue;
                JsonObject t = e.getValue().getAsJsonObject();
                String src = t.has("source") ? t.get("source").getAsString() : "";
                if (src.startsWith("data:image/png;base64,")) {
                    p.texture = Base64.getDecoder().decode(src.substring("data:image/png;base64,".length()));
                    p.texW = t.has("width") ? t.get("width").getAsInt() : 256;
                    p.texH = t.has("height") ? t.get("height").getAsInt() : 256;
                    break;
                }
            }
        }
        if (p.texture == null) throw new IllegalArgumentException("В проекте нет встроенной текстуры");

        JsonObject elements = m.getAsJsonObject("elements");
        buildOutliner(m.getAsJsonArray("outliner"), elements, p.root, p);

        // Анимации: могут быть объектом (ключ = имя) или массивом (поле name)
        JsonElement anims = m.get("animations");
        if (anims != null && anims.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : anims.getAsJsonObject().entrySet())
                readAnim(e.getValue(), e.getKey(), p);
        } else if (anims != null && anims.isJsonArray()) {
            for (JsonElement el : anims.getAsJsonArray()) {
                String n = el.isJsonObject() && el.getAsJsonObject().has("name")
                        ? el.getAsJsonObject().get("name").getAsString() : "anim";
                readAnim(el, n, p);
            }
        }
        return p;
    }

    private static void readAnim(JsonElement el, String name, Parsed p) {
        if (!el.isJsonObject()) return;
        JsonObject a = el.getAsJsonObject();
        Anim anim = new Anim();
        anim.name = name;
        String loop = a.has("loop") ? (a.get("loop").isJsonPrimitive() ? a.get("loop").getAsString() : "false") : "once";
        anim.loop = loop.equals("loop") || loop.equals("true");
        anim.length = a.has("length") ? a.get("length").getAsFloat() : 1f;

        JsonObject animators = a.getAsJsonObject("animators");
        if (animators == null) return;
        for (Map.Entry<String, JsonElement> ae : animators.entrySet()) {
            List<Keyframe> frames = new ArrayList<>();
            JsonElement kf = ae.getValue().isJsonObject() ? ae.getValue().getAsJsonObject().get("keyframes") : null;
            if (kf == null) continue;
            if (kf.isJsonArray()) {
                for (JsonElement f : kf.getAsJsonArray())
                    if (f.isJsonObject()) frames.add(readKf(f.getAsJsonObject()));
            } else if (kf.isJsonObject()) {
                TreeMap<Float, Keyframe> sorted = new TreeMap<>();
                for (Map.Entry<String, JsonElement> f : kf.getAsJsonObject().entrySet()) {
                    if (!f.getValue().isJsonObject()) continue;
                    Keyframe k = readKf(f.getValue().getAsJsonObject());
                    try { sorted.put(Float.parseFloat(f.getKey()), k); } catch (NumberFormatException ignored) {}
                }
                frames.addAll(sorted.values());
            }
            if (!frames.isEmpty()) anim.bones.put(ae.getKey(), frames);
        }
        if (!anim.bones.isEmpty()) p.anims.add(anim);
    }

    private static Keyframe readKf(JsonObject k) {
        Keyframe f = new Keyframe();
        f.t = k.has("time") ? k.get("time").getAsFloat() : 0f;
        f.rot = vec(k, "rotation", "rot");
        f.pos = vec(k, "position", "pos");
        return f;
    }

    /** Число или моланг-строка (строки трактуются как 0 — моланг не вычисляется). */
    private static float[] vec(JsonObject k, String longName, String shortName) {
        JsonElement el = k.has(longName) ? k.get(longName) : k.get(shortName);
        if (el == null) return null;
        float[] out = new float[3];
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            for (int i = 0; i < 3 && i < arr.size(); i++) out[i] = num(arr.get(i));
            return out;
        }
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            JsonArray dp = o.has("data_points") ? o.getAsJsonArray("data_points") : null;
            if (dp != null && dp.size() > 0 && dp.get(0).isJsonObject()) {
                JsonObject d = dp.get(0).getAsJsonObject();
                out[0] = num(d.get("x"));
                out[1] = num(d.get("y"));
                out[2] = num(d.get("z"));
                return out;
            }
        }
        return null;
    }

    private static float num(JsonElement e) {
        if (e == null) return 0;
        try { return e.getAsFloat(); } catch (Exception ex) { return 0; } // моланг -> 0
    }

    /** Рекурсивный обход outliner: группы -> кости, элементы-строки -> кубы текущей кости. */
    private static void buildOutliner(JsonArray outliner, JsonObject elements, Bone parent, Parsed p) {
        if (outliner == null) return;
        for (JsonElement el : outliner) {
            if (el.isJsonPrimitive()) {
                JsonObject cube = elements.getAsJsonObject(el.getAsString());
                if (cube != null) parent.cubes.add(cube);
            } else if (el.isJsonObject()) {
                JsonObject group = el.getAsJsonObject();
                Bone bone = new Bone();
                bone.name = group.has("name") ? group.get("name").getAsString() : "bone";
                bone.origin = arr3(group.get("origin"), new float[]{0, 0, 0});
                bone.rot = group.has("rotation") ? arr3(group.get("rotation"), new float[]{0, 0, 0}) : null;
                bone.parent = parent;
                if (group.has("children") && group.get("children").isJsonArray())
                    buildOutliner(group.getAsJsonArray("children"), elements, bone, p);
                parent.children.add(bone);
            }
        }
    }

    private static float[] arr3(JsonElement e, float[] def) {
        if (e == null || !e.isJsonArray()) return def;
        JsonArray a = e.getAsJsonArray();
        return new float[]{
                a.size() > 0 ? a.get(0).getAsFloat() : 0,
                a.size() > 1 ? a.get(1).getAsFloat() : 0,
                a.size() > 2 ? a.get(2).getAsFloat() : 0};
    }
}
