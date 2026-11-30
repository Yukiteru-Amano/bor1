package dev.borya;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * Живые глаза Бори. Скин у него в 8-кратном разрешении; на лицо каждый раз заново
 * рисуются глаза: жёлтые, с зрачком, бликом, веками (верхние/нижние, с наклоном),
 * морганием и 18 выражениями, как в оригинальном моде.
 * Это своя реализация: параметры и пропорции взяты из оригинала, но геометрия не пиксель-в-пиксель.
 */
public final class Eyes {
    public static final Identifier DYNAMIC = Identifier.of("borya", "dynamic_skin");
    public static final Identifier STATIC = Identifier.of("borya", "textures/entity/borya.png");

    private static final int FX = 64, FY = 64, FS = 64;        // лицо (8x8 текселей) в HD-текстуре 512x512
    private static final double EW = 20, EH = 27, EYE_CY = 38, LCX = 15, RCX = 49, R = 6;
    private static final int RIM = 0xFF000000 | (24 << 16) | (21 << 8) | 33;      // обод глаза
    private static final int PUPIL = 0xFF000000 | (15 << 16) | (15 << 8) | 15;
    private static final int GLINT = 0xFF000000 | (242 << 16) | (253 << 8) | 255;

    // [левый: верх, наклон, низ, наклон | правый: верх, наклон, низ, наклон | размер зрачка | сдвиг зрачка | щель]
    private static final Map<String, float[]> P = new HashMap<>();

    static {
        float[] calm = {6, 0, 4, 0, 6, 0, 4, 0, 1f, 0, 0};
        P.put("—", calm);
        P.put("обычный", calm);
        P.put("радость", new float[]{4, 0, 29, -1, 4, 0, 29, 1, .917f, 6, 0});
        P.put("вопрос", new float[]{8.7f, 0, 14, -1.1f, 22, -10, 12, 4, 1f, 0, 0});
        P.put("не испугался", new float[]{12, 0, 18, 0, 12, 0, 18, 0, 1f, 0, 0});
        P.put("злость", new float[]{44, 24, 12, -6, 44, -24, 12, 6, .742f, -17, 0});
        P.put("грусть", new float[]{18.8f, -8.2f, 10, 0, 18.8f, 8.2f, 10, 0, .945f, -35, 0});
        P.put("обида", new float[]{34, 14, 28, -6, 34, -14, 28, 6, .84f, -10, 0});
        P.put("недовольный", new float[]{28, 10, 12, -3, 28, -10, 12, 3, .95f, -5, 0});
        P.put("настороженный", new float[]{44.3f, 8.4f, 14, -2, 13, -9, 11, 1.5f, .9f, 0, 0});
        P.put("прищур", new float[]{20, 0, 20, 0, 20, 0, 20, 0, 1f, 0, 0});
        P.put("прищуриться", P.get("прищур"));
        P.put("сильный прищур", new float[]{40, 0, 40, 0, 40, 0, 40, 0, 1f, 0, 0});
        P.put("удивление", new float[]{-6, 0, -3, 0, -6, 0, -3, 0, .9f, 0, 0});
        P.put("испуг", new float[]{-2, 1.2f, -2, 0, -2, -1.2f, -2, 0, .759f, -1.1f, 0});
        P.put("испуг от удара", new float[]{-2, 1.2f, -2, 0, -2, -1.2f, -2, 0, .628f, -1.1f, 0});
        P.put("страх", new float[]{-2, 1.2f, -2, 0, -2, -1.2f, -2, 0, .628f, -1.1f, 0});
        P.put("охотничий", new float[]{-10, 0, -2, 0, -10, 0, -2, 0, 1.3f, 1, 0});
        P.put("кошачий взгляд", new float[]{10, 0, 6, 0, 10, 0, 6, 0, 1f, 0, 1f});
        P.put("опустить взгляд", new float[]{18, 0, 2, 0, 18, 0, 2, 0, 1f, -40, 0});
        P.put("стрельнуть глазами", calm);
        P.put("сонный", new float[]{32, 0, 0, 0, 32, 0, 0, 0, 1f, -20, 0});
    }

    private NativeImage image;
    private NativeImageBackedTexture texture;
    private final int[] baseFace = new int[FS * FS];
    private boolean ready, failed;

    private final float[] cur = P.get("обычный").clone();
    private float[] tgt = P.get("обычный");
    private float[] base = P.get("обычный");
    private float gazeX, gazeY, targetGX, targetGY, biasX, biasY, blink;
    private int holdLeft, blinkTick = -1, nextBlink = 60, lastSig;
    private boolean sleeping;
    private final Random rnd = new Random();

    // ------------------------------------------------------------------ подготовка

    public Identifier skinId() { return ready ? DYNAMIC : STATIC; }

    public void init(MinecraftClient mc) {
        if (ready || failed) return;
        try (InputStream in = Eyes.class.getResourceAsStream("/assets/borya/textures/entity/borya.png")) {
            NativeImage src = NativeImage.read(in);
            image = new NativeImage(NativeImage.Format.RGBA, src.getWidth(), src.getHeight(), false);
            image.copyFrom(src);
            for (int j = 0; j < FS; j++) for (int i = 0; i < FS; i++) baseFace[j * FS + i] = src.getColor(FX + i, FY + j);
            src.close();
            texture = new NativeImageBackedTexture(image);
            mc.getTextureManager().registerTexture(DYNAMIC, texture);
            ready = true;
            paint();
        } catch (Throwable t) {
            failed = true;
            BoryaClient.LOG.warn("Глаза: не смог создать динамический скин, будет статичный: {}", t.toString());
        }
    }

    // ------------------------------------------------------------------ управление

    /** Выражение на holdTicks тиков, потом возвращаемся к базовому (зависит от настроения). */
    public void express(String name, int holdTicks) {
        if (name == null) return;
        float[] p = P.get(name.trim());
        if (p == null) return;
        tgt = p;
        holdLeft = holdTicks;
        biasX = name.equals("стрельнуть глазами") ? (rnd.nextBoolean() ? 1f : -1f) : 0f;
        biasY = name.equals("опустить взгляд") ? 0.9f : 0f;
        if (name.startsWith("испуг") && !sleeping) blinkTick = -1;
    }

    public void setGaze(float gx, float gy) { targetGX = gx; targetGY = gy; }

    public void setState(String mood, boolean asleep) {
        sleeping = asleep;
        String b = "обычный";
        if ("scared".equals(mood)) b = "настороженный";
        else if ("tired".equals(mood)) b = "сонный";
        else if ("bored".equals(mood)) b = "прищур";
        base = P.get(b);
    }

    public void tick() {
        if (holdLeft > 0) holdLeft--;
        else { tgt = base; biasX = 0; biasY = 0; }

        for (int i = 0; i < cur.length; i++) cur[i] += (tgt[i] - cur[i]) * 0.55f;
        gazeX += (Math.max(-1f, Math.min(1f, targetGX + biasX)) - gazeX) * 0.5f;
        gazeY += (Math.max(-1f, Math.min(1f, targetGY + biasY)) - gazeY) * 0.5f;

        if (sleeping) {
            blink += (1f - blink) * 0.25f;
        } else if (blinkTick >= 0) {
            blinkTick++;
            float t = blinkTick / 5f;          // моргание ~233 мс
            blink = Math.max(0f, 1f - Math.abs(2f * t - 1f));
            if (blinkTick >= 5) {
                blinkTick = -1;
                blink = 0f;
                nextBlink = rnd.nextInt(7) == 0 ? 3 : 50 + rnd.nextInt(110);   // иногда моргает дважды
            }
        } else {
            blink *= 0.5f;
            if (--nextBlink <= 0) blinkTick = 0;
        }

        if (!ready) return;
        int[] sig = new int[cur.length + 3];
        for (int i = 0; i < cur.length; i++) sig[i] = Math.round(cur[i] * 4f);
        sig[cur.length] = Math.round(gazeX * 20f);
        sig[cur.length + 1] = Math.round(gazeY * 20f);
        sig[cur.length + 2] = Math.round(blink * 20f);
        int h = Arrays.hashCode(sig);
        if (h != lastSig) {
            lastSig = h;
            paint();
        }
    }

    // ------------------------------------------------------------------ рисование

    private void paint() {
        for (int j = 0; j < FS; j++) {
            for (int i = 0; i < FS; i++) {
                int r = 0, g = 0, b = 0;
                for (int sy = 0; sy < 2; sy++) {
                    for (int sx = 0; sx < 2; sx++) {
                        int c = sample(i + (sx + 0.5) / 2.0, j + (sy + 0.5) / 2.0);
                        if (c == 0) c = baseFace[j * FS + i];
                        r += c & 0xFF;
                        g += (c >> 8) & 0xFF;
                        b += (c >> 16) & 0xFF;
                    }
                }
                image.setColor(FX + i, FY + j, 0xFF000000 | ((b / 4) << 16) | ((g / 4) << 8) | (r / 4));
            }
        }
        texture.upload();
    }

    private static int rgb(double r, double g, double b) {
        return 0xFF000000 | ((int) b << 16) | ((int) g << 8) | (int) r;
    }

    /** Цвет глаза в точке лица (px,py) или 0, если там глаза нет. Формат ABGR, как у NativeImage. */
    private int sample(double px, double py) {
        for (int e = 0; e < 2; e++) {
            double cx = e == 0 ? LCX : RCX;
            int o = e == 0 ? 0 : 4;
            double up = cur[o], upT = cur[o + 1], dn = cur[o + 2], dnT = cur[o + 3];
            double grow = 1.0 + (Math.max(0, -up) + Math.max(0, -dn)) / 200.0;   // отрицательные веки: глаз шире
            double hw = EW / 2.0, hh = EH * grow / 2.0;
            double dx = px - cx, dy = py - EYE_CY;
            if (Math.abs(dx) > hw || Math.abs(dy) > hh) continue;
            double qx = Math.max(0, Math.abs(dx) - (hw - R)), qy = Math.max(0, Math.abs(dy) - (hh - R));
            if (qx * qx + qy * qy > R * R) continue;

            double topY = EYE_CY - hh + Math.max(0, up) / 100.0 * EH + dx * Math.tan(Math.toRadians(upT));
            double botY = EYE_CY + hh - Math.max(0, dn) / 100.0 * EH + dx * Math.tan(Math.toRadians(dnT));
            double bl = blink * 0.96;
            double mid = (topY + botY) / 2.0;
            topY += (mid - 0.4 - topY) * bl;
            botY += (mid + 0.4 - botY) * bl;
            if (py < topY || py > botY) continue;

            double hw2 = hw - 1.1, hh2 = hh - 1.1, r2 = R - 1.0;
            double qx2 = Math.max(0, Math.abs(dx) - (hw2 - r2)), qy2 = Math.max(0, Math.abs(dy) - (hh2 - r2));
            if (Math.abs(dx) > hw2 || Math.abs(dy) > hh2 || qx2 * qx2 + qy2 * qy2 > r2 * r2) return RIM;

            // зрачок
            double ps = cur[8], slit = cur[10];
            double pw = EW * 0.72 * ps * (1.0 - 0.58 * slit), ph = EH * 0.49 * ps * (1.0 + slit);
            double pcx = cx + gazeX * Math.max(0, hw - pw / 2 - 0.8) * 0.9;
            double pcy = EYE_CY + gazeY * Math.max(0, hh - ph / 2) * 0.8 - cur[9] / 100.0 * EH * 0.5;
            double pdx = Math.abs(px - pcx), pdy = Math.abs(py - pcy);
            double pr = Math.min(pw, ph) * 0.38;
            double rx = Math.max(0, pdx - (pw / 2 - pr)), ry = Math.max(0, pdy - (ph / 2 - pr));
            if (pdx <= pw / 2 && pdy <= ph / 2 && rx * rx + ry * ry <= pr * pr) {
                double gs = Math.max(2.0, pw * 0.16);
                double gcx = pcx - 0.45 * pw / 2, gcy = pcy - 0.45 * ph / 2;
                if (Math.abs(px - gcx) <= gs / 2 && Math.abs(py - gcy) <= gs / 2) return GLINT;
                return PUPIL;
            }
            double t = Math.max(0, Math.min(1, (py - (EYE_CY - hh)) / (2 * hh)));
            return rgb(255 - 2 * t, 253 - 24 * t, 112 - 109 * t);
        }
        return 0;
    }

    // ------------------------------------------------------------------ выражение по умолчанию для темы

    public static String defaultFor(String t, String mood) {
        if (t.equals("hit_big") || t.equals("boom") || t.equals("fall_far") || t.equals("fuse")) return "испуг";
        if (t.equals("mob_creeper_close") || t.equals("health_critical") || t.equals("on_fire") || t.equals("lava_near")
                || t.equals("drowning") || t.equals("mob_warden") || t.equals("mob_crowd_hostile") || t.equals("player_rush")
                || t.equals("died_again")) return "страх";
        if (t.startsWith("died_") || t.equals("lose") || t.equals("deaths_milestone")) return "грусть";
        if (t.equals("loot_diamond") || t.equals("loot_netherite_ingot") || t.equals("loot_elytra")) return "охотничий";
        if (t.equals("win") || t.startsWith("loot_") || t.equals("level_up") || t.startsWith("flower_") || t.equals("bond_hours")
                || t.equals("respawn") || t.equals("afk_back") || t.equals("join_first_ever") || t.equals("healed_up")
                || t.equals("morning") || t.equals("follow_me") || t.equals("idle_happy")) return "радость";
        if (t.equals("mob_hostile_generic") || t.equals("night_fall") || t.equals("dark_cave") || t.equals("deep_underground")
                || t.equals("evening") || t.equals("idle_scared") || t.equals("mode_calm_to_tense") || t.equals("health_low")
                || t.equals("bw_bed_destroyed")) return "настороженный";
        if (t.equals("mob_new") || t.startsWith("mode_from_") || t.equals("mode_switch") || t.equals("join_hop")
                || t.equals("join_network_switch")) return "удивление";
        if (t.equals("water_in") || t.equals("rain_start") || t.equals("thunder") || t.equals("idle_bored")
                || t.equals("chat_ads") || t.equals("hungry")) return "недовольный";
        if (t.equals("water_out") || t.equals("teleport_back") || t.equals("starving")) return "обида";
        if (t.equals("afk_start")) return "опустить взгляд";
        if (t.equals("idle_tired") || t.equals("clock_late") || t.startsWith("session_") || t.equals("clock_early")) return "прищур";
        if (t.startsWith("obs_") || t.equals("chat_mention") || t.equals("player_follows") || t.startsWith("player_")) return "вопрос";
        if (t.equals("idle_deep")) return "стрельнуть глазами";
        if ("scared".equals(mood)) return "настороженный";
        if ("happy".equals(mood)) return "радость";
        if ("tired".equals(mood)) return "прищур";
        return "обычный";
    }
}
