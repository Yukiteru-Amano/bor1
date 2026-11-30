package dev.borya;

import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.*;
import java.util.function.Supplier;

/**
 * Очередь реплик. Боря говорит ТОЛЬКО в твой локальный чат (на сервер ничего не уходит).
 */
public final class Speaker {
    private static final class Utt {
        String topic;
        Map<String, String> ctx;
        int prio;
        long notBefore, expires;
    }

    private static final int[] GAP = {240, 160, 110, 70, 40};      // пауза между репликами, тики
    private static final int[] MIN_PRIO = {55, 35, 15, 5, 0};      // что вообще стоит говорить

    private final List<Utt> queue = new ArrayList<>();
    private final Map<String, Long> lastByTopic = new HashMap<>();
    private long now = 0, lastSpoke = -100000;
    public Supplier<Map<String, String>> baseCtx = HashMap::new;
    public interface Voice { void spoke(boolean angry, String eye, int hold); }

    public Voice onSpoke = (a, e, h) -> {};
    private Text current;
    private long showUntil;

    private static final Set<String> ANGRY = new HashSet<>(Arrays.asList(
            "hit_big", "health_critical", "on_fire", "lava_near", "fall_far", "player_rush", "mob_crowd_hostile",
            "mob_creeper_close", "mob_warden", "boom", "fuse", "water_in", "water_out", "drowning", "died_again", "rain_start", "thunder"));

    private boolean angry(String topic) {
        return "scared".equals(BoryaClient.MOOD.dominant()) || ANGRY.contains(topic) || topic.startsWith("died_");
    }

    public long now() { return now; }

    public boolean say(String topic, int prio, int cooldown, Map<String, String> ctx) {
        return sayLater(topic, prio, cooldown, ctx, 0);
    }

    public boolean sayLater(String topic, int prio, int cooldown, Map<String, String> ctx, int delay) {
        Config c = BoryaClient.CONFIG;
        if (c.muted || topic == null) return false;
        if (!BoryaClient.LINES.has(topic)) return false;
        if (prio < MIN_PRIO[c.talkative - 1]) return false;
        Long last = lastByTopic.get(topic);
        if (last != null && now - last < cooldown) return false;
        for (Utt q : queue) if (q.topic.equals(topic)) return false;
        Utt u = new Utt();
        u.topic = topic;
        u.ctx = ctx == null ? new HashMap<>() : ctx;
        u.prio = prio;
        u.notBefore = now + delay;
        u.expires = now + delay + (prio >= 80 ? 900 : 260);
        queue.add(u);
        lastByTopic.put(topic, now);
        if (queue.size() > 6) {
            queue.sort(Comparator.comparingInt((Utt x) -> x.prio));
            queue.remove(0);
        }
        return true;
    }

    /** Сказать немедленно, мимо очереди и кулдаунов (для /borya say). */
    public void force(MinecraftClient mc, String topic, Map<String, String> ctx) {
        Map<String, String> all = new HashMap<>(baseCtx.get());
        if (ctx != null) all.putAll(ctx);
        Lines.Picked pk = BoryaClient.LINES.pick(topic, all, BoryaClient.MOOD.dominant());
        if (pk != null) deliver(mc, topic, pk);
    }

    private void deliver(MinecraftClient mc, String topic, Lines.Picked pk) {
        int dur = Math.max(60, Math.min(220, (int) (40 + pk.text.length() * 1.3)));
        String eye = pk.eye != null ? pk.eye : Eyes.defaultFor(topic, BoryaClient.MOOD.dominant());
        boolean angry = pk.voice != null ? (pk.voice.equals("злой") || pk.voice.equals("урон") || pk.voice.equals("ворчит")) : angry(topic);
        current = Text.literal("<" + BoryaClient.CONFIG.name + "> ").formatted(Formatting.AQUA)
                .append(Text.literal(pk.text).formatted(Formatting.WHITE));
        showUntil = now + dur;
        mc.inGameHud.setOverlayMessage(current, false);
        lastSpoke = showUntil;
        try { onSpoke.spoke(angry, eye, dur + 20); } catch (Throwable ignored) {}
    }

    public boolean quietFor(int ticks) {
        return queue.isEmpty() && now - lastSpoke >= ticks;
    }

    public void clear() { queue.clear(); }

    public void tick(MinecraftClient mc) {
        now++;
        if (mc.world == null || mc.player == null) { queue.clear(); return; }
        if (BoryaClient.CONFIG.muted) { queue.clear(); return; }
        queue.removeIf(u -> u.expires < now);
        // текст над хотбаром живёт ~3 секунды, поэтому подновляем его, пока фраза не дочитана
        if (current != null) {
            if (now >= showUntil) current = null;
            else if (showUntil - now > 30 && now % 30 == 0) mc.inGameHud.setOverlayMessage(current, false);
        }
        if (queue.isEmpty()) return;

        Utt best = null;
        for (Utt u : queue) {
            if (u.notBefore > now) continue;
            if (best == null || u.prio > best.prio) best = u;
        }
        if (best == null) return;
        int gap = GAP[BoryaClient.CONFIG.talkative - 1];
        if (best.prio >= 80) {
            gap /= 3;
            if (now < showUntil) lastSpoke = Math.min(lastSpoke, now - gap);   // срочное перебивает
        }
        if (now - lastSpoke < gap) return;

        queue.remove(best);
        Map<String, String> all = new HashMap<>(baseCtx.get());
        all.putAll(best.ctx);
        Lines.Picked pk = BoryaClient.LINES.pick(best.topic, all, BoryaClient.MOOD.dominant());
        if (pk == null) return;
        deliver(mc, best.topic, pk);
        BoryaClient.MOOD.poke();
    }
}
