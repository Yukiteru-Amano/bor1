package dev.borya;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** config/borya/config.json */
public final class Config {
    public String name = "Боря";       // как зовут напарника
    public String nick = "";           // как он зовёт тебя; пусто = твой игровой ник
    public int talkative = 3;          // 1 (тихий) .. 5 (болтун)
    public boolean muted = false;      // не говорить
    public boolean visible = true;     // показывать модельку
    public boolean meow = true;        // мяукать вместе с репликами
    public double farTeleport = 48.0;  // аварийный телепорт, если он очень далеко и давно не может дойти

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    static Path dir() {
        return FabricLoader.getInstance().getConfigDir().resolve("borya");
    }

    public static Config load() {
        Path f = dir().resolve("config.json");
        try {
            if (Files.exists(f)) {
                Config c = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Config.class);
                if (c != null) {
                    c.clamp();
                    return c;
                }
            }
        } catch (Exception e) {
            BoryaClient.LOG.warn("Не смог прочитать config.json, беру настройки по умолчанию", e);
        }
        Config c = new Config();
        c.save();
        return c;
    }

    public void clamp() {
        talkative = Math.max(1, Math.min(5, talkative));
        if (name == null || name.isBlank()) name = "Боря";
        if (nick == null) nick = "";
        if (farTeleport < 24) farTeleport = 24;
    }

    public void save() {
        try {
            Files.createDirectories(dir());
            Files.writeString(dir().resolve("config.json"), GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (Exception e) {
            BoryaClient.LOG.warn("Не смог сохранить config.json", e);
        }
    }
}
