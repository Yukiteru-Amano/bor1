package ru.mcfriend.client;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import net.donila.friend.entity.BoryaEntity;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.nbt.NbtCompound;

/**
 * Речь Бори. Пузырь над головой в оригинальном моде живёт в синхронизируемом поле SAYS
 * (текст, настроение, номер реплики). На сервере его пишет сервер, здесь мы пишем его сами:
 * оригинальный рендерер, пузырь над инвентарём и «мяу» подхватят это без изменений.
 */
public final class Voice {
	private record Chunk(String text, String mood, int ticks) {
	}

	private static final TrackedData<NbtCompound> SAYS = findSays();

	private final ArrayDeque<Chunk> queue = new ArrayDeque<>();
	private int left;
	private boolean shown;
	private int number;
	private long nextAllowed;

	@SuppressWarnings("unchecked")
	private static TrackedData<NbtCompound> findSays() {
		try {
			Field f = BoryaEntity.class.getDeclaredField("SAYS");
			f.setAccessible(true);
			return (TrackedData<NbtCompound>) f.get(null);
		} catch (Throwable t) {
			BoryaOnServers.LOG.error("Не нашёл поле SAYS у Бори (версия мода другая?). Реплики показываться не будут.", t);
			return null;
		}
	}

	public boolean busy() {
		return shown || !queue.isEmpty();
	}

	/**
	 * priority: 0 — «от нечего делать» (пропускается, если занято), 1 — обычная, 2 — важная (ждёт очереди, паузу игнорирует).
	 */
	public boolean say(String text, String mood, int priority, long now, int gapTicks) {
		if (SAYS == null || text == null || text.isBlank()) {
			return false;
		}
		if (priority < 2 && now < nextAllowed) {
			return false;
		}
		if (busy() && (priority == 0 || (priority == 1 && queue.size() >= 2))) {
			return false;
		}
		// очередь не должна расти без конца даже у важных реплик (иначе он говорит давно прошедшее)
		if (queue.size() >= 4) {
			return false;
		}
		for (String part : split(text)) {
			int ticks = Math.max(24, Math.min(240, 10 + Math.round(part.length() * 3.2f)));
			queue.add(new Chunk(part, mood, ticks));
		}
		nextAllowed = now + gapTicks;
		return true;
	}

	public void clear(BoryaEntity b) {
		queue.clear();
		left = 0;
		if (shown) {
			put(b, "", "спокойно");
			shown = false;
		}
	}

	public void tick(BoryaEntity b, long now, int gapTicks) {
		if (b == null || SAYS == null) {
			return;
		}
		if (shown) {
			if (--left > 0) {
				return;
			}
			put(b, "", "спокойно");
			shown = false;
			left = 8; // короткая пауза между кусками
			nextAllowed = Math.max(nextAllowed, now + gapTicks);
			return;
		}
		if (left > 0) {
			left--;
			return;
		}
		Chunk next = queue.poll();
		if (next != null) {
			put(b, next.text, next.mood);
			shown = true;
			left = next.ticks;
		}
	}

	private void put(BoryaEntity b, String text, String mood) {
		NbtCompound c = new NbtCompound();
		c.putString("т", text);
		c.putString("как", mood);
		c.putInt("н", ++number);
		b.getDataTracker().set(SAYS, c);
	}

	/** Режем реплику на предложения, как это делает сам мод, чтобы в пузыре влезало. */
	static java.util.List<String> split(String phrase) {
		java.util.List<String> parts = new java.util.ArrayList<>();
		StringBuilder cur = new StringBuilder();
		for (int i = 0; i < phrase.length(); i++) {
			char ch = phrase.charAt(i);
			cur.append(ch);
			if (ch == '.' || ch == '!' || ch == '?' || ch == '…') {
				while (i + 1 < phrase.length() && ".!?…".indexOf(phrase.charAt(i + 1)) >= 0) {
					cur.append(phrase.charAt(++i));
				}
				flush(parts, cur);
			}
		}
		flush(parts, cur);
		return parts;
	}

	private static void flush(java.util.List<String> parts, StringBuilder cur) {
		String done = cur.toString().trim();
		if (!done.isEmpty() && done.chars().anyMatch(Character::isLetterOrDigit)) {
			parts.add(done);
		}
		cur.setLength(0);
	}
}
