package dev.borya;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Реплики. Основной файл лежит в jar (assets/borya/lines.txt),
 * свои можно дописывать в config/borya/my_lines.txt — тот же формат.
 */
public final class Lines {
    private static final class Line {
        final String text, mood, eye, voice;
        Line(String text, String mood, String eye, String voice) { this.text = text; this.mood = mood; this.eye = eye; this.voice = voice; }
    }

    /** Выбранная реплика: текст, выражение глаз (может быть null) и тон голоса (может быть null). */
    public static final class Picked {
        public final String text, eye, voice;
        Picked(String text, String eye, String voice) { this.text = text; this.eye = eye; this.voice = voice; }
    }

    private static final Pattern PH = Pattern.compile("\\{(\\w+)}");
    private static final Pattern HEAD = Pattern.compile("^\\[([A-Za-z0-9_]+)]$");
    private static final Pattern MOOD = Pattern.compile("^\\((scared|happy|bored|tired)\\)\\s*(.+)$");
    private static final Pattern TAG = Pattern.compile("^<([^|>]*)\\|?([^>]*)>\\s*(.+)$");

    private final Map<String, List<Line>> map = new HashMap<>();
    private final ArrayDeque<String> recent = new ArrayDeque<>();
    private final Random rnd = new Random();

    public void load() {
        map.clear();
        try (InputStream in = Lines.class.getResourceAsStream("/assets/borya/lines.txt")) {
            if (in != null) parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            BoryaClient.LOG.error("Не смог прочитать lines.txt из мода", e);
        }
        Path my = Config.dir().resolve("my_lines.txt");
        try {
            if (Files.exists(my)) {
                parse(Files.readString(my, StandardCharsets.UTF_8));
            } else {
                Files.createDirectories(Config.dir());
                Files.writeString(my, TEMPLATE, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            BoryaClient.LOG.warn("my_lines.txt: {}", e.toString());
        }
    }

    private void parse(String text) {
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String topic = null;
        for (String raw : text.split("\\R")) {
            String s = raw.trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            Matcher h = HEAD.matcher(s);
            if (h.matches()) { topic = h.group(1); continue; }
            if (topic == null) continue;
            String mood = null, eye = null, voice = null;
            Matcher m = MOOD.matcher(s);
            Matcher tg = TAG.matcher(s);
            if (m.matches()) { mood = m.group(1); s = m.group(2); }
            else if (tg.matches()) {
                eye = tg.group(1).trim().isEmpty() ? null : tg.group(1).trim();
                voice = tg.group(2).trim().isEmpty() ? null : tg.group(2).trim();
                s = tg.group(3);
            }
            map.computeIfAbsent(topic, k -> new ArrayList<>()).add(new Line(s, mood, eye, voice));
        }
    }

    public boolean has(String topic) {
        List<Line> l = map.get(topic);
        return l != null && !l.isEmpty();
    }

    public int topicCount() { return map.size(); }

    public int lineCount() {
        int n = 0;
        for (List<Line> l : map.values()) n += l.size();
        return n;
    }

    public Set<String> topics() { return map.keySet(); }

    /** Выбирает реплику: не повторяется недавно, подходит по настроению, все {подстановки} известны. */
    public Picked pick(String topic, Map<String, String> ctx, String mood) {
        List<Line> all = map.get(topic);
        if (all == null || all.isEmpty()) return null;
        List<Line> lines = new ArrayList<>(), freshL = new ArrayList<>();
        List<String> texts = new ArrayList<>(), freshT = new ArrayList<>();
        List<Double> weights = new ArrayList<>(), freshW = new ArrayList<>();
        for (Line l : all) {
            String filled = fill(l.text, ctx);
            if (filled == null) continue;
            double w = 1.0;
            if (l.mood != null) w = l.mood.equals(mood) ? 4.0 : 0.15;
            lines.add(l); texts.add(filled); weights.add(w);
            if (!recent.contains(l.text)) { freshL.add(l); freshT.add(filled); freshW.add(w); }
        }
        if (lines.isEmpty()) return null;
        List<Line> useL = freshL.isEmpty() ? lines : freshL;
        List<String> useT = freshL.isEmpty() ? texts : freshT;
        List<Double> useW = freshL.isEmpty() ? weights : freshW;
        double sum = 0;
        for (double d : useW) sum += d;
        double r = rnd.nextDouble() * sum;
        int idx = useL.size() - 1;
        for (int i = 0; i < useL.size(); i++) {
            r -= useW.get(i);
            if (r <= 0) { idx = i; break; }
        }
        Line chosen = useL.get(idx);
        recent.addLast(chosen.text);
        while (recent.size() > 80) recent.pollFirst();
        return new Picked(useT.get(idx), chosen.eye, chosen.voice);
    }

    private static String fill(String t, Map<String, String> ctx) {
        Matcher m = PH.matcher(t);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = ctx.get(m.group(1));
            if (v == null || v.isEmpty()) return null;
            m.appendReplacement(sb, Matcher.quoteReplacement(v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static final String TEMPLATE = """
            # Сюда можно дописывать СВОИ реплики для Бори. Файл подхватывается при запуске игры
            # или командой /borya reload.
            #
            # Формат:
            #   [тема]            - заголовок (список тем: /borya topics)
            #   любая строка      - одна реплика
            #   (scared) текст    - реплика только для настроения: scared / happy / bored / tired
            #   {player} {name} {server} {mode_name} {hours} {deaths} {item} {biome} {block} {y} - подстановки;
            #   если значения нет, строка просто пропускается.
            #
            # Пример (раскомментируй, убрав решётку):
            # [idle_neutral]
            # Я тут подумал, что стол крафта - это маленький бог.
            # [mob_creeper]
            # (scared) Крипер! Я не готов, я в тапках!
            """;
}
