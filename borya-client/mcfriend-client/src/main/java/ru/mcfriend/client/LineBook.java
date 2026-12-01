package ru.mcfriend.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Реплики. Формат файла lines.txt:
 *   [тег]            начало группы
 *   текст реплики    одна реплика на строку; можно {server} {n} {days} {player} {meet} {mode}
 *   # комментарий
 * Свои реплики можно положить в config/mcfriend_client_lines.txt: они ДОБАВЯТСЯ к встроенным.
 */
public final class LineBook {
	private final Map<String, List<String>> byTag = new HashMap<>();
	private final Map<String, List<Integer>> recent = new HashMap<>();
	private final Random random = new Random();

	public static LineBook load() {
		LineBook book = new LineBook();
		try (InputStream in = LineBook.class.getResourceAsStream("/assets/mcfriend_client/lines.txt")) {
			if (in != null) {
				book.read(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)));
			}
		} catch (IOException e) {
			BoryaOnServers.LOG.warn("Встроенные реплики не прочитались: {}", e.toString());
		}
		Path extra = FabricLoader.getInstance().getConfigDir().resolve("mcfriend_client_lines.txt");
		if (Files.exists(extra)) {
			try (BufferedReader r = Files.newBufferedReader(extra, StandardCharsets.UTF_8)) {
				book.read(r);
			} catch (IOException e) {
				BoryaOnServers.LOG.warn("Твои реплики не прочитались: {}", e.toString());
			}
		}
		return book;
	}

	private void read(BufferedReader reader) throws IOException {
		String tag = null;
		String line;
		while ((line = reader.readLine()) != null) {
			line = line.strip();
			if (line.isEmpty() || line.startsWith("#")) {
				continue;
			}
			if (line.startsWith("[") && line.endsWith("]")) {
				tag = line.substring(1, line.length() - 1).strip().toLowerCase();
				continue;
			}
			if (tag != null) {
				byTag.computeIfAbsent(tag, t -> new ArrayList<>()).add(line);
			}
		}
	}

	public boolean has(String tag) {
		List<String> list = byTag.get(tag);
		return list != null && !list.isEmpty();
	}

	/** Выбрать реплику по тегу, не повторяя последние несколько. null, если тега нет. */
	public String pick(String tag, Map<String, String> vars) {
		List<String> list = byTag.get(tag);
		if (list == null || list.isEmpty()) {
			return null;
		}
		List<Integer> last = recent.computeIfAbsent(tag, t -> new ArrayList<>());
		int keep = Math.min(list.size() - 1, 4);
		int index = random.nextInt(list.size());
		for (int tries = 0; tries < 8 && last.contains(index); tries++) {
			index = random.nextInt(list.size());
		}
		last.add(index);
		while (last.size() > keep) {
			last.remove(0);
		}
		String text = list.get(index);
		for (Map.Entry<String, String> e : vars.entrySet()) {
			text = text.replace("{" + e.getKey() + "}", e.getValue());
		}
		return text;
	}

	/** Настроение голоса по тегу (какой из голосов мода звучит: спокойно, радость, испуг, вопрос, ворчит, злой). */
	private static final Map<String, String> MOODS = Map.ofEntries(
			Map.entry("join_first", "радость"), Map.entry("join_again", "радость"), Map.entry("join_often", "радость"),
			Map.entry("join_quick", "вопрос"), Map.entry("join_longtime", "радость"),
			Map.entry("player_new", "вопрос"), Map.entry("player_always", "ворчит"), Map.entry("player_often", "вопрос"),
			Map.entry("thunder", "испуг"), Map.entry("low_hp", "испуг"), Map.entry("dim_nether", "испуг"),
			Map.entry("poke_hit", "ворчит"), Map.entry("mob_seen", "испуг"), Map.entry("death_often", "ворчит"), Map.entry("afk", "вопрос"),
			Map.entry("mode_bedwars", "радость"), Map.entry("mode_skywars", "радость"), Map.entry("mode_duels", "радость"));

	public static String moodFor(String tag) {
		return MOODS.getOrDefault(tag, "спокойно");
	}
}
