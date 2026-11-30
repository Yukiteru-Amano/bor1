package dev.borya;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Долгая память Бори: config/borya/memory.json. Лежит только у тебя на компе. */
public final class Memory {
    public static final class PlayerRec {
        public long first, last, seconds;
        public int encounters;
        public Set<String> servers = new LinkedHashSet<>();
    }

    public static final class ServerRec {
        public int visits;
        public long first, last, seconds;
        public String lastMode = "";
    }

    public Map<String, PlayerRec> players = new HashMap<>();
    public Map<String, ServerRec> servers = new HashMap<>();
    public Set<String> mobsSeen = new HashSet<>();
    public int sessions, deaths, bondMilestone;
    public long totalSeconds, lastEnd, firstRun;
    public String lastServer = "", lastServerName = "", lastMode = "";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static Path file() {
        return Config.dir().resolve("memory.json");
    }

    public static Memory load() {
        try {
            Path f = file();
            if (Files.exists(f)) {
                Memory m = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Memory.class);
                if (m != null) {
                    if (m.players == null) m.players = new HashMap<>();
                    if (m.servers == null) m.servers = new HashMap<>();
                    if (m.mobsSeen == null) m.mobsSeen = new HashSet<>();
                    return m;
                }
            }
        } catch (Exception e) {
            BoryaClient.LOG.warn("Не смог прочитать memory.json, начинаю с чистой памяти", e);
        }
        Memory m = new Memory();
        m.firstRun = System.currentTimeMillis();
        return m;
    }

    public void save() {
        try {
            prune();
            Files.createDirectories(Config.dir());
            Files.writeString(file(), GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (Exception e) {
            BoryaClient.LOG.warn("Не смог сохранить memory.json", e);
        }
    }

    /** На больших серверах знакомых набегает тысячи — выбрасываем самых случайных. */
    private void prune() {
        if (players.size() <= 4000) return;
        List<Map.Entry<String, PlayerRec>> list = new ArrayList<>(players.entrySet());
        list.sort(Comparator.comparingInt((Map.Entry<String, PlayerRec> e) -> e.getValue().encounters)
                .thenComparingLong(e -> e.getValue().last));
        for (int i = 0; i < list.size() - 3500; i++) players.remove(list.get(i).getKey());
    }
}
