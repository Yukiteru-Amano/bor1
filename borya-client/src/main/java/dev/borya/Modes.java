package dev.borya;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.scoreboard.ScoreboardDisplaySlot;
import net.minecraft.scoreboard.ScoreboardObjective;

import java.util.*;

/** Пытается понять, что за режим игры сейчас: выживание, бедварс, лобби и т.д. */
public final class Modes {
    private Modes() {}

    private static final Map<String, String[]> KEYS = new LinkedHashMap<>();
    private static final Map<String, String> RU = new HashMap<>();

    static {
        KEYS.put("bedwars", new String[]{"bed wars", "bedwars", "bed war", "бедварс", "бед варс", "бедвар"});
        KEYS.put("skywars", new String[]{"skywars", "sky wars", "скайварс", "скай варс", "скайвар"});
        KEYS.put("duels", new String[]{"duels", "дуэл", "kitpvp", "kit pvp", "1v1", "pvp"});
        KEYS.put("minigame", new String[]{"minigame", "mini game", "мини-игр", "миниигр", "murder", "мардер", "прятки", "hide and seek", "build battle", "tnt run", "tntrun", "spleef"});
        KEYS.put("skyblock", new String[]{"skyblock", "sky block", "скайблок", "скай блок"});
        KEYS.put("anarchy", new String[]{"anarchy", "анархия", "анархи", "2b2t"});
        KEYS.put("lobby", new String[]{"lobby", "лобби", "hub", "хаб"});
        KEYS.put("creative", new String[]{"creative", "креатив", "plots", "плоты"});
        KEYS.put("survival", new String[]{"survival", "выжив", "сурвайв", "smp", "vanilla", "ванил", "баланс", "balance", "экономик"});

        RU.put("survival", "выживание");
        RU.put("bedwars", "бедварс");
        RU.put("skywars", "скайварс");
        RU.put("lobby", "лобби");
        RU.put("duels", "дуэли");
        RU.put("minigame", "мини-игры");
        RU.put("skyblock", "скайблок");
        RU.put("creative", "креатив");
        RU.put("anarchy", "анархия");
        RU.put("singleplayer", "одиночка");
    }

    public static String ru(String mode) {
        return mode == null ? "" : RU.getOrDefault(mode, mode);
    }

    public static boolean isTense(String mode) {
        return "bedwars".equals(mode) || "skywars".equals(mode) || "duels".equals(mode) || "minigame".equals(mode) || "anarchy".equals(mode);
    }

    public static String sidebarTitle(ClientWorld w) {
        try {
            ScoreboardObjective o = w.getScoreboard().getObjectiveForSlot(ScoreboardDisplaySlot.SIDEBAR);
            if (o != null) return o.getDisplayName().getString();
        } catch (Throwable ignored) {}
        return "";
    }

    /** null — не удалось понять (значит, оставляем как было). */
    public static String detect(String sidebar, String addr, Collection<String> recentChat) {
        String sb = sidebar == null ? "" : sidebar.toLowerCase(Locale.ROOT);
        String ad = addr == null ? "" : addr.toLowerCase(Locale.ROOT);
        String best = null;
        int bestScore = 0;
        for (Map.Entry<String, String[]> e : KEYS.entrySet()) {
            int score = 0, chat = 0;
            for (String k : e.getValue()) {
                if (!sb.isEmpty() && sb.contains(k)) score += 3;
                if (!ad.isEmpty() && ad.contains(k.trim())) score += 1;
                for (String line : recentChat) if (line.contains(k)) chat++;
            }
            score += Math.min(2, chat);   // чат только подкрепляет, но не решает в одиночку
            if (score > bestScore) { bestScore = score; best = e.getKey(); }
        }
        return bestScore >= 3 ? best : null;
    }
}
