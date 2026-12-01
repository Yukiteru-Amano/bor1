package ru.mcfriend.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/** Настройки: config/mcfriend_client.json. Правятся руками, перезапуск игры нужен. */
public final class Config {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/** Выключатель всего аддона. */
	public boolean enabled = true;
	/** Показывать клиентского Борю и в одиночной игре (там и так живёт настоящий, по умолчанию нет). */
	public boolean inSingleplayer = false;
	/** Запоминать игроков, которых видишь (только ники и счётчики встреч, в файле у тебя на компьютере). */
	public boolean rememberPlayers = true;
	/** Не говорить чаще, чем раз в столько секунд (кроме важного). */
	public int minSecondsBetweenLines = 10;
	/** Случайные реплики «от нечего делать»: не реже и не чаще, чем раз в столько секунд. */
	public int idleMinSeconds = 100;
	public int idleMaxSeconds = 260;
	/** Радиус, в котором считаем игрока «увиденным». */
	public int seeRadius = 40;

	public static Config load() {
		Path file = FabricLoader.getInstance().getConfigDir().resolve("mcfriend_client.json");
		Config config = new Config();
		try {
			if (Files.exists(file)) {
				Config read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Config.class);
				if (read != null) {
					config = read;
				}
			}
			Files.writeString(file, GSON.toJson(config), StandardCharsets.UTF_8);
		} catch (IOException | RuntimeException e) {
			BoryaOnServers.LOG.warn("Не удалось прочитать/записать {}: {}", file, e.toString());
		}
		return config;
	}
}
