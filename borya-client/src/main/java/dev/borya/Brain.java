package dev.borya;

import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.util.UseAction;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.LightType;

import java.time.LocalTime;
import java.util.*;
import java.util.regex.Pattern;

import static dev.borya.U.m;
import static dev.borya.U.n;

/**
 * «Мозг» Бори: смотрит на мир и на тебя, замечает события и решает, что сказать.
 * Ничего не отправляет на сервер: только читает то, что и так видит твой клиент.
 */
public final class Brain {
    private static final Pattern NAME = Pattern.compile("^\\.?[A-Za-z0-9_]{3,16}$");
    private static final Set<String> TRACK = new HashSet<>(Arrays.asList(
            "diamond", "emerald", "gold_ingot", "iron_ingot", "netherite_ingot", "golden_apple",
            "enchanted_golden_apple", "ender_pearl", "tnt", "totem_of_undying", "elytra", "obsidian"));
    private static final String[][] TRIGGERS = {
            // топик, приоритет, кулдаун, ключевые слова (нижний регистр)
            {"bw_bed_destroyed", "60", "400", "bed was destroyed", "bed destroyed", "кровать разрушена", "кровать уничтожена", "кровать была сломана", "разрушил кровать"},
            {"chat_final_kill", "55", "400", "final kill", "финальное убийство", "финальный килл"},
            {"win", "70", "600", "victory", "you won", "you win", "победа", "вы победили", "вы выиграли"},
            {"lose", "70", "600", "defeat", "game over", "you lost", "поражение", "вы проиграли", "игра окончена"},
            {"chat_ads", "35", "3600", "донат", "/buy", "магазин", "скидк", "discord.gg", "t.me/", "store.", "акция"},
    };

    private final Random rnd = new Random();
    private long tick;
    private long nextIdle = 600;
    private final long sessionStartMs = System.currentTimeMillis();
    private int sessionMilestone;

    // подключение
    private boolean connected;
    private String serverKey = "singleplayer", serverName = "";
    private String pendingPrevMode = "";

    // здоровье и прочее
    private float prevHealth = -1;
    private int prevFood = -1, prevLevel = -1;
    private boolean deadScreen, fallSaid, wasRain, wasThunder, wasFly, wasSwim, wasEat, wasFire, wasVehicle, wasSneak, wasOnGround = true, sprintSaid, afk;
    private long lastDeathTick = -999999, lastActive, sprintStart = -1;
    private final ArrayDeque<Long> sneakT = new ArrayDeque<>(), jumpT = new ArrayDeque<>(), chatT = new ArrayDeque<>();
    private Vec3d lastPos;
    private float lastYaw, lastPitch;
    private GameMode lastGm;

    // окружение
    private String lastDim, lastBiome, biomeCand = "";
    private int biomeCandN, phase = -1;

    // режим
    private String mode = "", modeCand = "";
    private int modeCandN;
    private final ArrayDeque<String> recentChat = new ArrayDeque<>();

    // инвентарь
    private final Map<String, Integer> invSnap = new HashMap<>();
    private boolean invReady;
    private String heldLast = "";
    private long heldSince;
    private boolean heldSaid;

    // люди и мобы
    private final Map<String, Long> seenAt = new HashMap<>(), lastDistTick = new HashMap<>(), nearSince = new HashMap<>();
    private final Map<String, Double> lastDist = new HashMap<>();
    private final Set<String> followSaid = new HashSet<>();
    private boolean crowd;
    private Entity lastMob;
    private int tntPrev;
    private boolean wasWater;
    private long waterSince;
    private String nearestPlayer;
    private Vec3d nearestPlayerPos;
    private boolean wasSleeping;
    private Class<?> lastScreen;
    private boolean clockLateSaid, clockEarlySaid;

    // ------------------------------------------------------------------ контекст

    public Map<String, String> baseCtx() {
        MinecraftClient mc = MinecraftClient.getInstance();
        Map<String, String> c = new HashMap<>();
        c.put("player", callName(mc));
        if (!"singleplayer".equals(serverKey) && !serverName.isEmpty()) c.put("server", serverName);
        if (!mode.isEmpty()) c.put("mode_name", Modes.ru(mode));
        Memory mem = BoryaClient.MEMORY;
        long h = mem.totalSeconds / 3600;
        if (h >= 1) c.put("hours", String.valueOf(h));
        if (mem.deaths > 0) c.put("deaths", String.valueOf(mem.deaths));
        if (mem.servers.size() >= 2) c.put("servers_n", String.valueOf(mem.servers.size()));
        if (mem.players.size() >= 5) c.put("known", String.valueOf(mem.players.size()));
        c.put("time_hm", String.format("%02d:%02d", LocalTime.now().getHour(), LocalTime.now().getMinute()));
        if (mc.player != null && mc.world != null) {
            c.put("y", n(mc.player.getY()));
            String b = biomeName(mc.world, mc.player.getBlockPos());
            if (b != null) c.put("biome", b);
        }
        return c;
    }

    private String callName(MinecraftClient mc) {
        String nick = BoryaClient.CONFIG.nick;
        if (nick != null && !nick.isBlank()) return nick;
        if (mc.player != null) return mc.player.getName().getString();
        return "друг";
    }

    private boolean say(String topic, int prio, int cd) { return BoryaClient.SPEAKER.say(topic, prio, cd, null); }

    private boolean say(String topic, int prio, int cd, Map<String, String> ctx) { return BoryaClient.SPEAKER.say(topic, prio, cd, ctx); }

    private void later(String topic, int prio, Map<String, String> ctx, int delay) { BoryaClient.SPEAKER.sayLater(topic, prio, 0, ctx, delay); }

    private static String path(Entity e) { return Registries.ENTITY_TYPE.getId(e.getType()).getPath(); }

    private static String itemPath(ItemStack s) { return Registries.ITEM.getId(s.getItem()).getPath(); }

    private String biomePath(ClientWorld w, BlockPos pos) {
        try {
            var k = w.getBiome(pos).getKey();
            if (k.isPresent()) return k.get().getValue().getPath();
        } catch (Throwable ignored) {}
        return null;
    }

    private String biomeName(ClientWorld w, BlockPos pos) {
        try {
            var k = w.getBiome(pos).getKey();
            if (k.isPresent()) {
                var id = k.get().getValue();
                String key = "biome." + id.getNamespace() + "." + id.getPath();
                if (I18n.hasTranslation(key)) return I18n.translate(key);
                return id.getPath().replace('_', ' ');
            }
        } catch (Throwable ignored) {}
        return null;
    }

    // ------------------------------------------------------------------ подключение

    public void onJoin(MinecraftClient mc) {
        Memory mem = BoryaClient.MEMORY;
        long now = System.currentTimeMillis();
        boolean networkSwitch = connected; // JOIN без DISCONNECT = переключение между серверами внутри прокси
        String prevKey = serverKey;

        resetWorldState();
        serverKey = mc.isInSingleplayer() ? "singleplayer" : keyOf(mc);
        serverName = "singleplayer".equals(serverKey) ? "" : nameOf(mc);
        connected = true;

        Memory.ServerRec sr = mem.servers.computeIfAbsent(serverKey, k -> new Memory.ServerRec());
        boolean firstTime = sr.visits == 0;
        if (firstTime) sr.first = now;
        sr.visits++;
        sr.last = now;

        long gapMin = mem.lastEnd == 0 ? Long.MAX_VALUE : (now - mem.lastEnd) / 60000L;
        long days = gapMin == Long.MAX_VALUE ? 0 : gapMin / 1440L;
        boolean recent = gapMin < 90;

        if (networkSwitch) pendingPrevMode = mode;
        else pendingPrevMode = recent ? mem.lastMode : "";
        mode = "";
        if ("singleplayer".equals(serverKey)) { mode = "singleplayer"; pendingPrevMode = ""; }

        String topic;
        Map<String, String> ctx = m("count", String.valueOf(sr.visits), "days", String.valueOf(days), "prev_server", mem.lastServerName);
        if (mem.sessions == 0) topic = "join_first_ever";
        else if (networkSwitch && !serverKey.equals(prevKey)) topic = "join_hop";
        else if (networkSwitch) topic = "join_network_switch";
        else if ("singleplayer".equals(serverKey)) topic = "join_singleplayer";
        else if (firstTime) topic = "join_new_server";
        else if (days >= 3) topic = "join_known_long_gap";
        else if (serverKey.equals(mem.lastServer) && gapMin < 15) topic = "join_rejoin_fast";
        else if (!mem.lastServer.isEmpty() && !serverKey.equals(mem.lastServer) && gapMin < 120) topic = "join_hop";
        else topic = "join_known_server";
        mem.sessions++;
        later(topic, 95, ctx, 90);
        BoryaClient.MOOD.cheer(0.4f);
        mem.save();
    }

    public void onLeave() {
        if (!connected) return;
        connected = false;
        Memory mem = BoryaClient.MEMORY;
        mem.lastEnd = System.currentTimeMillis();
        mem.lastServer = serverKey;
        mem.lastServerName = serverName;
        mem.lastMode = mode;
        Memory.ServerRec sr = mem.servers.get(serverKey);
        if (sr != null) sr.lastMode = mode;
        mem.save();
    }

    public void onCatchUp() {
        say("teleport_back", 30, 3000);
    }

    public void onPlayerTeleport() {
        say("tp_with_you", 70, 1200);
    }

    public void onSkyLook() {
        say("sky_look", 25, 1800);
    }

    /** Что может заинтересовать Борю (куда он иногда смотрит): ближайший моб или игрок. */
    public Vec3d interest() {
        if (lastMob != null && !lastMob.isRemoved()) return lastMob.getEyePos();
        return nearestPlayerPos;
    }

    private void resetWorldState() {
        prevHealth = -1; prevFood = -1; prevLevel = -1;
        deadScreen = false; fallSaid = false; wasRain = false; wasThunder = false;
        wasFly = false; wasSwim = false; wasWater = false; tntPrev = 0; wasEat = false; wasFire = false; wasVehicle = false; sprintStart = -1; sprintSaid = false;
        lastDim = null; lastBiome = null; biomeCand = ""; biomeCandN = 0; phase = -1; lastGm = null;
        modeCand = ""; modeCandN = 0; recentChat.clear();
        invSnap.clear(); invReady = false; heldLast = ""; heldSaid = false;
        seenAt.clear(); lastDist.clear(); lastDistTick.clear(); nearSince.clear(); followSaid.clear(); crowd = false;
        lastMob = null; nearestPlayer = null; lastPos = null; afk = false; lastActive = tick;
        BoryaClient.SPEAKER.clear();
    }

    private String keyOf(MinecraftClient mc) {
        ServerInfo si = mc.getCurrentServerEntry();
        if (si == null || si.address == null) return "unknown";
        return si.address.toLowerCase(Locale.ROOT);
    }

    private String nameOf(MinecraftClient mc) {
        ServerInfo si = mc.getCurrentServerEntry();
        if (si == null) return "";
        String nm = si.name == null ? "" : si.name.trim();
        if (nm.isEmpty() || nm.equalsIgnoreCase("Minecraft Server")) return si.address == null ? "" : si.address;
        return nm;
    }

    // ------------------------------------------------------------------ чат

    public void onChat(String text, String sender) {
        if (text == null || text.isEmpty() || !connected) return;
        String low = text.toLowerCase(Locale.ROOT);
        recentChat.addLast(low.length() > 200 ? low.substring(0, 200) : low);
        while (recentChat.size() > 12) recentChat.pollFirst();
        chatT.addLast(tick);
        while (!chatT.isEmpty() && tick - chatT.peekFirst() > 100) chatT.pollFirst();
        if (chatT.size() >= 14) { say("chat_busy", 30, 3600); chatT.clear(); }

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;
        String me = mc.player.getName().getString();
        String meLow = me.toLowerCase(Locale.ROOT);

        boolean mine = sender != null && sender.equalsIgnoreCase(me);
        if (!mine && sender == null) {
            int i = low.indexOf(meLow);
            if (i >= 0 && i < 40) {
                String after = low.substring(Math.min(low.length(), i + meLow.length())).trim();
                if (after.startsWith(":") || after.startsWith("»") || after.startsWith(">") || after.startsWith("›")) mine = true;
            }
        }
        if (mine) { say("you_chat", 20, 7200); return; }

        if (low.contains(meLow) && sender != null && !sender.isEmpty()) {
            say("chat_mention", 60, 600, m("name", sender));
            return;
        }
        for (String[] t : TRIGGERS) {
            for (int i = 3; i < t.length; i++) {
                if (low.contains(t[i])) {
                    say(t[0], Integer.parseInt(t[1]), Integer.parseInt(t[2]));
                    return;
                }
            }
        }
    }

    // ------------------------------------------------------------------ главный тик

    public void tick(MinecraftClient mc) {
        tick++;
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (p == null || w == null || !connected) return;

        deathWatch(mc);
        if (mc.currentScreen instanceof DeathScreen) return;

        if (tick % 5 == 0) vitals(p);
        if (tick % 4 == 0) activity(mc, p);
        if (tick % 10 == 0) { mobs(p, w); people(p, w); }
        if (tick % 20 == 0) {
            env(p, w);
            inventory(mc, p);
            modeWatch(mc, w);
            session(mc);
            BoryaClient.MEMORY.totalSeconds++;
            Memory.ServerRec sr = BoryaClient.MEMORY.servers.get(serverKey);
            if (sr != null) sr.seconds++;
            long sessMin = (System.currentTimeMillis() - sessionStartMs) / 60000L;
            BoryaClient.MOOD.second(sessMin, LocalTime.now().getHour());
        }
        if (tick % 200 == 0) armor(p);
        if (tick % 1200 == 0) BoryaClient.MEMORY.save();
        idle(mc, p, w);
    }

    // ------------------------------------------------------------------ смерть

    private void deathWatch(MinecraftClient mc) {
        boolean dead = mc.currentScreen instanceof DeathScreen;
        if (dead && !deadScreen) {
            Memory mem = BoryaClient.MEMORY;
            mem.deaths++;
            String t;
            if (tick - lastDeathTick < 3600) t = "died_again";
            else {
                t = "died_" + mode;
                if (!BoryaClient.LINES.has(t)) t = "died_generic";
            }
            lastDeathTick = tick;
            say(t, 95, 0);
            BoryaClient.MOOD.scare(0.3f);
            if (mem.deaths % 10 == 0) later("deaths_milestone", 70, m("deaths", String.valueOf(mem.deaths)), 120);
        }
        if (!dead && deadScreen) {
            later("respawn", 80, null, 40);
            prevHealth = -1;
        }
        deadScreen = dead;
    }

    // ------------------------------------------------------------------ здоровье, еда, опыт

    private void vitals(ClientPlayerEntity p) {
        float hp = p.getHealth(), max = p.getMaxHealth();
        if (prevHealth >= 0) {
            float drop = prevHealth - hp;
            if (drop >= 6f) { say("hit_big", 70, 200, m("hp", n(hp / 2))); BoryaClient.MOOD.scare(0.35f); }
            if (hp <= 4f && prevHealth > 4f) say("health_critical", 85, 400, m("hp", n(hp / 2)));
            else if (hp <= 8f && prevHealth > 8f) say("health_low", 75, 400, m("hp", n(hp / 2)));
            if (hp >= max - 0.5f && prevHealth < max * 0.5f) say("healed_up", 40, 600);
        }
        prevHealth = hp;

        int food = p.getHungerManager().getFoodLevel();
        if (prevFood >= 0) {
            if (food <= 2 && prevFood > 2) say("starving", 60, 1200);
            else if (food <= 6 && prevFood > 6) say("hungry", 45, 2400);
        }
        prevFood = food;

        int lvl = p.experienceLevel;
        if (prevLevel >= 0 && lvl > prevLevel) {
            say("level_up", 40, 200, m("level", String.valueOf(lvl)));
            BoryaClient.MOOD.cheer(0.2f);
        }
        prevLevel = lvl;

        if (p.isSubmergedInWater() && p.getAir() < 80) say("drowning", 80, 600);

        // падение
        boolean ground = p.isOnGround();
        if (!ground && p.fallDistance >= 12f && !fallSaid && !p.isFallFlying() && !p.isTouchingWater()) {
            fallSaid = true;
            say("fall_far", 85, 200);
            BoryaClient.MOOD.scare(0.3f);
        }
        if (ground || p.isTouchingWater()) {
            if (fallSaid && hp >= max * 0.6f) say("fall_survived", 50, 600);
            fallSaid = false;
        }
    }

    // ------------------------------------------------------------------ активность игрока

    private void activity(MinecraftClient mc, ClientPlayerEntity p) {
        Vec3d pos = p.getPos();
        boolean moved = lastPos == null || pos.squaredDistanceTo(lastPos) > 0.0004
                || Math.abs(p.getYaw() - lastYaw) > 1 || Math.abs(p.getPitch() - lastPitch) > 1;
        if (moved) {
            lastActive = tick;
            if (afk) { afk = false; say("afk_back", 50, 1200); }
        }
        lastPos = pos; lastYaw = p.getYaw(); lastPitch = p.getPitch();
        if (!afk && tick - lastActive > 1800) { afk = true; say("afk_start", 40, 2400); }

        boolean sn = p.isSneaking();
        if (sn != wasSneak) { wasSneak = sn; sneakT.addLast(tick); }
        while (!sneakT.isEmpty() && tick - sneakT.peekFirst() > 60) sneakT.pollFirst();
        if (sneakT.size() >= 8) { say("sneak_spam", 55, 1200); sneakT.clear(); }

        boolean og = p.isOnGround();
        if (wasOnGround && !og && p.getVelocity().y > 0.2) jumpT.addLast(tick);
        wasOnGround = og;
        while (!jumpT.isEmpty() && tick - jumpT.peekFirst() > 100) jumpT.pollFirst();
        if (jumpT.size() >= 9) { say("jump_spam", 45, 1800); jumpT.clear(); }

        if (p.isSprinting()) {
            if (sprintStart < 0) { sprintStart = tick; sprintSaid = false; }
            else if (!sprintSaid && tick - sprintStart > 500) { sprintSaid = true; say("sprint_long", 30, 3600); }
        } else sprintStart = -1;

        boolean sleeping = p.isSleeping();
        if (sleeping && !wasSleeping) say("sleep_start", 60, 1200);
        if (!sleeping && wasSleeping) say("sleep_end", 50, 1200);
        wasSleeping = sleeping;

        Class<?> sc = mc.currentScreen == null ? null : mc.currentScreen.getClass();
        if (sc != lastScreen) {
            if (mc.currentScreen instanceof InventoryScreen) say("screen_inventory", 20, 6000);
            else if (mc.currentScreen instanceof GenericContainerScreen) say("screen_chest", 25, 4800);
            lastScreen = sc;
        }

        boolean fly = p.isFallFlying();
        if (fly && !wasFly) say("elytra", 45, 2400);
        wasFly = fly;

        boolean wet = p.isTouchingWater();
        if (wet && !wasWater) { waterSince = tick; say("water_in", 35, 2400); }
        if (!wet && wasWater && tick - waterSince > 60) say("water_out", 35, 2400);
        wasWater = wet;

        boolean swim = p.isSwimming();
        if (swim && !wasSwim) say("swimming", 30, 2400);
        wasSwim = swim;

        boolean fire = p.isOnFire();
        if (fire && !wasFire) { say("on_fire", 80, 400); BoryaClient.MOOD.scare(0.25f); }
        wasFire = fire;

        boolean eat = p.isUsingItem() && p.getActiveItem().getUseAction() == UseAction.EAT;
        if (eat && !wasEat) say("eating", 25, 3000);
        wasEat = eat;

        Entity v = p.getVehicle();
        boolean inV = v != null;
        if (inV && !wasVehicle) {
            String vp = path(v);
            String t = "vehicle_generic";
            if (vp.contains("boat") || vp.contains("raft")) t = "vehicle_boat";
            else if (vp.contains("horse") || vp.contains("donkey") || vp.contains("mule") || vp.contains("camel") || vp.contains("llama")) t = "vehicle_horse";
            else if (vp.contains("minecart")) t = "vehicle_minecart";
            say(t, 35, 3600);
        }
        wasVehicle = inV;

        if (mc.interactionManager != null) {
            GameMode gm = mc.interactionManager.getCurrentGameMode();
            if (lastGm != null && gm != lastGm) {
                String t = null;
                if (gm == GameMode.SPECTATOR) t = "gm_spectator";
                else if (gm == GameMode.CREATIVE) t = "gm_creative";
                else if (gm == GameMode.ADVENTURE) t = "gm_adventure";
                else if (gm == GameMode.SURVIVAL) t = "gm_survival";
                if (t != null) say(t, 55, 1200);
            }
            lastGm = gm;
        }
    }

    // ------------------------------------------------------------------ мобы

    private void mobs(ClientPlayerEntity p, ClientWorld w) {
        List<Entity> list = w.getOtherEntities(p, p.getBoundingBox().expand(20, 10, 20), e ->
                e instanceof LivingEntity && !(e instanceof BoryaEntity) && !(e instanceof PlayerEntity) && !(e instanceof ArmorStandEntity)
                        && e.getType().getSpawnGroup() != SpawnGroup.MISC);
        Entity hostile = null, other = null;
        double dh = 1e9, dof = 1e9;
        int hostiles = 0;
        for (Entity e : list) {
            double d = e.distanceTo(p);
            if (e.getType().getSpawnGroup() == SpawnGroup.MONSTER) {
                hostiles++;
                if (d < dh) { dh = d; hostile = e; }
            } else if (d < dof) { dof = d; other = e; }
        }
        lastMob = hostile != null ? hostile : other;

        int tnt = w.getOtherEntities(p, p.getBoundingBox().expand(14, 8, 14), e -> e instanceof TntEntity).size();
        if (tnt > 0 && tntPrev == 0) { say("fuse", 85, 400); BoryaClient.MOOD.scare(0.2f); }
        if (tnt == 0 && tntPrev > 0) { say("boom", 85, 300); BoryaClient.MOOD.scare(0.3f); }
        tntPrev = tnt;

        if (hostile != null && dh < 8) BoryaClient.MOOD.scare(0.03f);
        if (hostile != null) {
            String id = path(hostile);
            String nm = hostile.getType().getName().getString();
            if (id.equals("creeper") && dh < 6) {
                if (say("mob_creeper_close", 90, 600, m("name", nm))) glance(hostile);
            } else if (hostiles >= 5 && dh < 14) {
                say("mob_crowd_hostile", 70, 1800, m("count", String.valueOf(hostiles)));
            } else if (dh < 16) {
                String t = "mob_" + id;
                boolean specific = BoryaClient.LINES.has(t);
                if (!specific) t = "mob_hostile_generic";
                if (say(t, 60, specific ? 6000 : 1800, m("name", nm))) glance(hostile);
            }
        } else if (other != null && dof < 10) {
            String id = path(other);
            String nm = other.getType().getName().getString();
            Memory mem = BoryaClient.MEMORY;
            if (mem.mobsSeen.add(id) && mem.mobsSeen.size() > 3) {
                if (say("mob_new", 38, 1800, m("name", nm))) glance(other);
                return;
            }
            String t = "mob_" + id;
            boolean specific = BoryaClient.LINES.has(t);
            if (!specific) t = "mob_animal_generic";
            if (say(t, 35, specific ? 6000 : 2400, m("name", nm))) glance(other);
        }
    }

    private void glance(Entity e) {
        BoryaClient.COMPANION.glance(e.getEyePos(), 60);
    }

    // ------------------------------------------------------------------ другие игроки

    private void people(ClientPlayerEntity p, ClientWorld w) {
        Memory mem = BoryaClient.MEMORY;
        long nowMs = System.currentTimeMillis();
        int near = 0;
        double nearest = 1e9;
        String nearestName = null;
        boolean sec = tick % 20 == 0;
        boolean pvp = Modes.isTense(mode);
        for (AbstractClientPlayerEntity o : w.getPlayers()) {
            if (o == p || o instanceof BoryaEntity) continue;
            String nm = o.getName().getString();
            if (!NAME.matcher(nm).matches()) continue;
            double d = o.distanceTo(p);
            if (d > 48) continue;
            if (d <= 24) near++;
            if (d < nearest) { nearest = d; nearestName = nm; nearestPlayerPos = o.getEyePos(); }

            Long last = seenAt.get(nm);
            if (last == null || tick - last > 2400) encounter(nm, nowMs, near, o);
            seenAt.put(nm, tick);

            if (sec && d <= 24) {
                Memory.PlayerRec r = mem.players.get(nm);
                if (r != null) r.seconds++;
            }

            Long lt = lastDistTick.get(nm);
            Double ld = lastDist.get(nm);
            if (lt == null || tick - lt > 60) {
                lastDistTick.put(nm, tick); lastDist.put(nm, d);
            } else if (tick - lt >= 20) {
                if (pvp && ld != null && ld > 14 && d < 7) {
                    if (say("player_rush", 75, 600, m("name", nm))) glance(o);
                }
                lastDistTick.put(nm, tick); lastDist.put(nm, d);
            }

            if (d < 8) {
                Long since = nearSince.get(nm);
                if (since == null) nearSince.put(nm, tick);
                else if (tick - since > 1200 && !followSaid.contains(nm) && near <= 3) {
                    followSaid.add(nm);
                    if (say("player_follows", 45, 3000, m("name", nm))) glance(o);
                }
            } else nearSince.remove(nm);
        }
        nearestPlayer = nearestName;
        if (nearestName == null) nearestPlayerPos = null;

        if (near >= 8 && !crowd) { crowd = true; say("player_crowd", 50, 6000, m("count", String.valueOf(near))); }
        else if (near <= 1 && crowd) { crowd = false; say("player_alone", 40, 6000); }
    }

    private void encounter(String nm, long nowMs, int nearNow, AbstractClientPlayerEntity o) {
        Memory mem = BoryaClient.MEMORY;
        Memory.PlayerRec r = mem.players.computeIfAbsent(nm, k -> new Memory.PlayerRec());
        boolean firstEver = r.encounters == 0;
        boolean newHere = r.servers.add(serverKey);
        long gapDays = r.last == 0 ? 0 : (nowMs - r.last) / 86400000L;
        r.encounters++;
        if (r.first == 0) r.first = nowMs;
        r.last = nowMs;

        Map<String, String> ctx = m("name", nm, "count", String.valueOf(r.encounters), "days", String.valueOf(gapDays));
        String t = null;
        int prio = 40;
        if (firstEver) {
            if (nearNow <= 4) t = "player_new";
        } else if (newHere && r.servers.size() > 1 && !"singleplayer".equals(serverKey)) {
            t = "player_other_server"; prio = 55;
        } else if (gapDays >= 5) {
            t = "player_long_gap";
        } else {
            switch (r.encounters) {
                case 2: t = "player_seen_2"; break;
                case 3: t = "player_seen_3"; break;
                case 5: t = "player_seen_5"; break;
                case 10: t = "player_seen_10"; break;
                case 20: case 50: case 100: t = "player_seen_many"; break;
                default: break;
            }
        }
        if (t != null && say(t, prio, 900, ctx)) glance(o);
    }

    // ------------------------------------------------------------------ окружение

    private void env(ClientPlayerEntity p, ClientWorld w) {
        BlockPos bp = p.getBlockPos();
        String dim = w.getRegistryKey().getValue().getPath();
        boolean overworld = dim.equals("overworld");
        if (lastDim != null && !dim.equals(lastDim)) {
            if (dim.equals("the_nether")) say("dim_nether", 80, 600);
            else if (dim.equals("the_end")) say("dim_end", 80, 600);
            else if (dim.equals("overworld")) say("dim_overworld", 70, 600);
        }
        lastDim = dim;

        // время суток
        if (overworld && !w.getDimension().hasFixedTime()) {
            long t = w.getTimeOfDay() % 24000L;
            int ph = t < 12000 ? 0 : t < 13000 ? 1 : t < 23000 ? 2 : 3;
            if (phase >= 0 && ph != phase) {
                if (ph == 1) say("evening", 45, 3000);
                else if (ph == 2) { say("night_fall", 55, 3000); BoryaClient.MOOD.scare(0.1f); }
                else if (ph == 3 || (ph == 0 && phase == 2)) { say("morning", 55, 3000); BoryaClient.MOOD.cheer(0.15f); }
            }
            phase = ph;
        }

        // погода
        boolean rain = w.isRaining(), thunder = w.isThundering();
        if (overworld) {
            if (thunder && !wasThunder) say("thunder", 55, 1800);
            else if (rain && !wasRain) say("rain_start", 40, 1800);
            else if (!rain && wasRain) say("rain_stop", 35, 1800);
        }
        wasRain = rain; wasThunder = thunder;

        // биом
        String bio = biomePath(w, bp);
        if (bio != null) {
            if (lastBiome == null) { lastBiome = bio; biomeCand = bio; }
            else if (!bio.equals(lastBiome)) {
                if (bio.equals(biomeCand)) biomeCandN++; else { biomeCand = bio; biomeCandN = 1; }
                if (biomeCandN >= 2) {
                    lastBiome = bio;
                    String t = "biome_" + bio;
                    String nm = biomeName(w, bp);
                    if (!BoryaClient.LINES.has(t)) t = "biome_generic";
                    say(t, 30, 1800, m("biome", nm));
                }
            }
        }

        // пещеры, глубина, высота
        if (overworld) {
            int sky = w.getLightLevel(LightType.SKY, bp), blk = w.getLightLevel(LightType.BLOCK, bp);
            if (sky == 0 && blk <= 3 && p.getY() < 50 && p.getY() > 0) { say("dark_cave", 45, 3600); BoryaClient.MOOD.scare(0.05f); }
            if (p.getY() < 0) say("deep_underground", 40, 4800);
            if (p.getY() > 180) say("high_up", 35, 4800);
        }

        // лава рядом
        boolean lava = false;
        for (BlockPos q : BlockPos.iterate(bp.add(-2, -1, -2), bp.add(2, 1, 2))) {
            if (w.getBlockState(q).isOf(Blocks.LAVA)) { lava = true; break; }
        }
        if (lava) { say("lava_near", 70, 600); BoryaClient.MOOD.scare(0.1f); }
    }

    // ------------------------------------------------------------------ вещи

    private void inventory(MinecraftClient mc, ClientPlayerEntity p) {
        var inv = p.getInventory();
        Map<String, Integer> now = new HashMap<>();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack s = inv.getStack(i);
            if (s.isEmpty()) continue;
            String id = itemPath(s);
            if (TRACK.contains(id)) now.merge(id, s.getCount(), Integer::sum);
        }
        if (invReady && mc.currentScreen == null) {
            for (Map.Entry<String, Integer> e : now.entrySet()) {
                int before = invSnap.getOrDefault(e.getKey(), 0);
                if (e.getValue() > before) {
                    String id = e.getKey();
                    boolean farm = (id.equals("iron_ingot") || id.equals("gold_ingot")) && (mode.equals("bedwars") || mode.equals("skywars"));
                    if (farm) continue;
                    if (id.equals("enchanted_golden_apple")) id = "golden_apple";
                    String itemName = Registries.ITEM.get(net.minecraft.util.Identifier.of("minecraft", e.getKey())).getName().getString();
                    if (say("loot_" + id, 45, 1200, m("item", itemName))) BoryaClient.MOOD.cheer(0.2f);
                }
            }
        }
        invSnap.clear();
        invSnap.putAll(now);
        invReady = true;

        if (inv.getEmptySlot() == -1) say("inv_full", 40, 3600);

        // что в руке
        ItemStack held = p.getMainHandStack();
        String hp = held.isEmpty() ? "" : itemPath(held);
        if (!hp.equals(heldLast)) { heldLast = hp; heldSince = tick; heldSaid = false; }
        else if (!heldSaid && !hp.isEmpty() && tick - heldSince >= 60) {
            heldSaid = true;
            String t = heldTopic(held, hp);
            if (t != null) say(t, 25, 2400, m("item", held.getName().getString()));
        }
    }

    private String heldTopic(ItemStack s, String id) {
        if (BoryaClient.LINES.has("flower_" + id)) return "flower_" + id;
        if (id.endsWith("_sword")) return "held_sword";
        if (id.endsWith("_pickaxe")) return "held_pickaxe";
        if (id.endsWith("_axe")) return "held_axe";
        if (id.endsWith("_bed")) return "held_bed";
        if (id.endsWith("_wool")) return "held_wool";
        switch (id) {
            case "bow": return "held_bow";
            case "crossbow": return "held_crossbow";
            case "trident": return "held_trident";
            case "fishing_rod": return "held_fishing_rod";
            case "shield": return "held_shield";
            case "water_bucket": return "held_water_bucket";
            case "lava_bucket": return "held_lava_bucket";
            case "ender_pearl": return "held_ender_pearl";
            case "tnt": return "held_tnt";
            case "fire_charge": return "held_fire_charge";
            case "golden_apple": case "enchanted_golden_apple": return "held_golden_apple";
            case "compass": case "recovery_compass": return "held_compass";
            case "filled_map": case "map": return "held_map";
            case "totem_of_undying": return "held_totem";
            default: break;
        }
        if (s.getUseAction() == UseAction.EAT) return "held_food";
        return null;
    }

    private void armor(ClientPlayerEntity p) {
        int pieces = 0;
        String mat = null;
        boolean same = true;
        for (EquipmentSlot sl : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack st = p.getEquippedStack(sl);
            if (st.isEmpty()) continue;
            pieces++;
            String id = itemPath(st);
            String mt = id.contains("_") ? id.substring(0, id.indexOf('_')) : id;
            if (mat == null) mat = mt; else if (!mat.equals(mt)) same = false;
        }
        if (pieces == 0 && (Modes.isTense(mode) || mode.equals("survival"))) say("armor_none", 30, 4800);
        else if (pieces == 4 && same && mat != null) say("armor_full_" + mat, 35, 12000);
    }

    // ------------------------------------------------------------------ режим сервера

    private void modeWatch(MinecraftClient mc, ClientWorld w) {
        if ("singleplayer".equals(serverKey)) { mode = "singleplayer"; return; }
        ServerInfo si = mc.getCurrentServerEntry();
        String addr = si == null ? "" : (si.address + " " + si.name);
        String cand = Modes.detect(Modes.sidebarTitle(w), addr, recentChat);
        if (cand == null) return;
        if (cand.equals(modeCand)) modeCandN++; else { modeCand = cand; modeCandN = 1; }
        if (modeCandN >= 3 && !cand.equals(mode)) {
            String from = !mode.isEmpty() ? mode : pendingPrevMode;
            mode = cand;
            pendingPrevMode = "";
            onModeChange(from, cand);
        }
    }

    private void onModeChange(String from, String to) {
        Memory mem = BoryaClient.MEMORY;
        mem.lastMode = to;
        Memory.ServerRec sr = mem.servers.get(serverKey);
        if (sr != null) sr.lastMode = to;
        Map<String, String> ctx = m("from_name", Modes.ru(from), "to_name", Modes.ru(to));
        if (from != null && !from.isEmpty() && !from.equals(to)) {
            String t = "mode_from_" + from + "_to_" + to;
            if (!BoryaClient.LINES.has(t) && from.equals("singleplayer")) t = "mode_from_singleplayer";
            if (!BoryaClient.LINES.has(t)) t = "mode_switch";
            later(t, 92, ctx, 20);
            if (!Modes.isTense(from) && Modes.isTense(to)) { later("mode_calm_to_tense", 60, ctx, 180); BoryaClient.MOOD.scare(0.25f); }
            else if (Modes.isTense(from) && !Modes.isTense(to)) { later("mode_tense_to_calm", 60, ctx, 180); BoryaClient.MOOD.cheer(0.2f); }
        } else {
            later("mode_enter_" + to, 85, ctx, 20);
        }
    }

    // ------------------------------------------------------------------ сессия и время

    private void session(MinecraftClient mc) {
        long min = (System.currentTimeMillis() - sessionStartMs) / 60000L;
        int[] marks = {30, 60, 120, 180, 300, 480};
        String[] topics = {"session_30m", "session_1h", "session_2h", "session_3h", "session_5h", "session_8h"};
        if (sessionMilestone < marks.length && min >= marks[sessionMilestone]) {
            say(topics[sessionMilestone], 35, 0, m("mins", String.valueOf(min)));
            sessionMilestone++;
        }
        int hour = LocalTime.now().getHour();
        if (hour >= 1 && hour < 5 && !clockLateSaid && min >= 5) { clockLateSaid = true; say("clock_late", 45, 0); }
        if (hour >= 5 && hour < 8 && !clockEarlySaid && min >= 5) { clockEarlySaid = true; say("clock_early", 40, 0); }

        long h = BoryaClient.MEMORY.totalSeconds / 3600;
        int[] bond = {1, 5, 10, 25, 50, 100, 250, 500};
        Memory mem = BoryaClient.MEMORY;
        if (mem.bondMilestone < bond.length && h >= bond[mem.bondMilestone]) {
            mem.bondMilestone++;
            say("bond_hours", 50, 0, m("hours", String.valueOf(h)));
        }
    }

    // ------------------------------------------------------------------ болтовня «ни о чём»

    private void idle(MinecraftClient mc, ClientPlayerEntity p, ClientWorld w) {
        if (tick < nextIdle) return;
        if (!BoryaClient.SPEAKER.quietFor(100)) return;
        int talk = BoryaClient.CONFIG.talkative;
        int[] lo = {90, 60, 35, 22, 12}, hi = {180, 120, 80, 50, 30};
        int secs = lo[talk - 1] + rnd.nextInt(hi[talk - 1] - lo[talk - 1] + 1);
        if ("bored".equals(BoryaClient.MOOD.dominant())) secs = Math.max(8, secs * 2 / 3);
        nextIdle = tick + secs * 20L;

        int r = rnd.nextInt(100);
        boolean ok = false;
        if (r < 45) ok = observe(mc, p, w);
        else if (r < 70) ok = say("idle_" + BoryaClient.MOOD.dominant(), 12, 400);
        else if (r < 82 && !mode.isEmpty()) ok = say("idle_mode_" + mode, 12, 1200);
        else if (r < 92) ok = say("idle_memory", 12, 3000);
        else ok = say("idle_deep", 12, 3000);
        if (!ok) say("idle_neutral", 12, 200);
    }

    private boolean observe(MinecraftClient mc, ClientPlayerEntity p, ClientWorld w) {
        List<String> topics = new ArrayList<>();
        List<Map<String, String>> ctxs = new ArrayList<>();

        HitResult h = mc.crosshairTarget;
        if (h instanceof BlockHitResult bh && h.getType() == HitResult.Type.BLOCK) {
            var st = w.getBlockState(bh.getBlockPos());
            if (!st.isAir()) { topics.add("obs_block"); ctxs.add(m("block", st.getBlock().getName().getString())); }
        } else if (h instanceof EntityHitResult eh && h.getType() == HitResult.Type.ENTITY) {
            topics.add("obs_entity"); ctxs.add(m("name", eh.getEntity().getName().getString()));
        }
        var below = w.getBlockState(p.getBlockPos().down());
        if (!below.isAir()) { topics.add("obs_floor"); ctxs.add(m("block", below.getBlock().getName().getString())); }

        ItemStack held = p.getMainHandStack();
        if (held.isEmpty()) { topics.add("obs_hand_empty"); ctxs.add(m()); }
        else { topics.add("obs_held"); ctxs.add(m("item", held.getName().getString())); }

        if (lastMob != null && !lastMob.isRemoved() && lastMob.distanceTo(p) < 16) {
            topics.add("obs_mob"); ctxs.add(m("name", lastMob.getType().getName().getString(), "dist", n(lastMob.distanceTo(p))));
        }
        if (nearestPlayer != null) { topics.add("obs_player"); ctxs.add(m("name", nearestPlayer)); }

        String bn = biomeName(w, p.getBlockPos());
        if (bn != null) { topics.add("obs_biome"); ctxs.add(m("biome", bn)); }
        topics.add("obs_height"); ctxs.add(m("y", n(p.getY())));
        topics.add("obs_coords"); ctxs.add(m("x", n(p.getX()), "y", n(p.getY()), "z", n(p.getZ())));

        int light = w.getLightLevel(p.getBlockPos());
        if (light <= 4) { topics.add("obs_dark"); ctxs.add(m("light", String.valueOf(light))); }
        else if (light >= 14) { topics.add("obs_bright"); ctxs.add(m("light", String.valueOf(light))); }

        if (w.isRaining()) { topics.add("obs_rain"); ctxs.add(m()); }
        if (w.getRegistryKey().getValue().getPath().equals("overworld") && !w.getDimension().hasFixedTime()) {
            long t = w.getTimeOfDay() % 24000L;
            topics.add(t < 13000 ? "obs_time_day" : "obs_time_night"); ctxs.add(m());
        }
        if (p.getHealth() < p.getMaxHealth() - 4f) { topics.add("obs_health"); ctxs.add(m("hp", n(p.getHealth() / 2))); }
        if (tick - lastActive > 400) { topics.add("obs_standing"); ctxs.add(m()); }
        if (!mode.isEmpty() && !"singleplayer".equals(mode)) { topics.add("obs_mode"); ctxs.add(m()); }

        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < topics.size(); i++) order.add(i);
        Collections.shuffle(order, rnd);
        for (int i : order) {
            if (say(topics.get(i), 15, 2400, ctxs.get(i))) return true;
        }
        return false;
    }
}
