package ru.mcfriend.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.donila.friend.entity.BoryaEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.mob.EndermanEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.mob.ZombifiedPiglinEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/**
 * Повадки оригинального Бори, которые на сервере делают его «живым»:
 * 1) видит врага: становится ЗА тобой (с другой стороны от врага) и присаживается на шифт;
 * 2) ты ставишь или ломаешь блоки: смотрит на них, отходит чуть в сторону и присаживается, пока ты работаешь.
 * В оригинале это задачи Foe и Следит, они завязаны на серверные данные, поэтому здесь они повторены по смыслу
 * по обычным данным клиента. Ничего на сервер не отправляется.
 */
public final class Reflexes {
	public enum Mode {
		FOLLOW, HIDE, WATCH
	}

	/** Что Боря должен делать сейчас. */
	public static final class Plan {
		public Mode mode = Mode.FOLLOW;
		/** Куда встать (null: обычное следование за тобой). */
		public Vec3d spot;
		public boolean run;
		public boolean crouch;
	}

	private static final long WORK_RECENT_MS = 4000;
	private static final long WORK_WINDOW_MS = 10000;
	private static final long BORED_AFTER_MS = 14000;
	private static final long BORED_FOR_MS = 12000;
	private static final int THREAT_MEMORY_TICKS = 80;
	private static final double THREAT_RANGE = 16.0;
	private static final double HIDE_BEHIND = 1.9;
	private static final double WATCH_SIDE = 3.2;

	// события «игрок ставит/ломает блок»: приходят из событий Fabric (BoryaOnServers)
	private static final List<Long> WORK = new ArrayList<>();
	private static Vec3d lastWorkPos;
	private static long lastWorkMs;

	public static void noteWork(Vec3d pos) {
		long now = System.currentTimeMillis();
		WORK.add(now);
		lastWorkPos = pos;
		lastWorkMs = now;
		while (!WORK.isEmpty() && now - WORK.get(0) > WORK_WINDOW_MS) {
			WORK.remove(0);
		}
	}

	private final Plan plan = new Plan();
	private MobEntity threat;
	private int threatSeenAge = -1000;
	private int scanAt;
	private boolean hidSaid;
	private Vec3d watchSpot;
	private long watchSince;
	private long boredUntil;
	private Mode last = Mode.FOLLOW;
	private int lookAt;

	public Plan tick(MinecraftClient mc, BoryaEntity b, ClientPlayerEntity p, boolean walking) {
		ClientWorld world = mc.world;
		int age = b.age;
		long nowMs = System.currentTimeMillis();
		Plan plan = this.plan;
		plan.mode = Mode.FOLLOW;
		plan.spot = null;
		plan.run = false;
		plan.crouch = false;

		// ---- враги ----
		if (age >= scanAt) {
			scanAt = age + 10;
			MobEntity best = null;
			double bestD = Double.MAX_VALUE;
			Box box = p.getBoundingBox().expand(THREAT_RANGE);
			for (MobEntity e : world.getEntitiesByClass(MobEntity.class, box, m -> m instanceof Monster && m.isAlive())) {
				if ((e instanceof EndermanEntity || e instanceof ZombifiedPiglinEntity) && e.getTarget() == null) {
					continue; // нейтральные, пока не злые
				}
				double d = e.squaredDistanceTo(p);
				if (d < bestD && (b.canSee(e) || p.canSee(e))) {
					best = e;
					bestD = d;
				}
			}
			if (best != null) {
				threat = best;
				threatSeenAge = age;
			}
		}
		boolean threatened = threat != null && threat.isAlive() && !threat.isRemoved() && age - threatSeenAge < THREAT_MEMORY_TICKS;

		// ---- ты строишь ----
		boolean fresh = nowMs - lastWorkMs < WORK_RECENT_MS && lastWorkPos != null;
		boolean working = fresh && (last == Mode.WATCH || WORK.size() >= 3) && nowMs >= boredUntil;
		if (working && last != Mode.WATCH) {
			watchSince = nowMs;
		}
		if (working && nowMs - watchSince > BORED_AFTER_MS) {
			boredUntil = nowMs + BORED_FOR_MS; // насмотрелся: занимается своим
			working = false;
		}

		if (threatened) {
			plan.mode = Mode.HIDE;
			plan.run = true;
			Vec3d pp = p.getPos();
			Vec3d away = new Vec3d(pp.x - threat.getX(), 0, pp.z - threat.getZ());
			if (away.lengthSquared() < 0.01) {
				away = Vec3d.fromPolar(0, p.getYaw() + 180f).multiply(1, 0, 1); // враг прямо на тебе: просто за спину
			}
			plan.spot = pp.add(away.normalize().multiply(HIDE_BEHIND));
			boolean there = b.getPos().distanceTo(plan.spot) <= 1.8;
			plan.crouch = there && !walking;
		} else if (working) {
			plan.mode = Mode.WATCH;
			if (watchSpot == null || last != Mode.WATCH) {
				Vec3d pp = p.getPos();
				Vec3d toBlock = new Vec3d(lastWorkPos.x - pp.x, 0, lastWorkPos.z - pp.z);
				if (toBlock.lengthSquared() < 0.01) {
					toBlock = Vec3d.fromPolar(0, p.getYaw());
				}
				Vec3d perp = new Vec3d(-toBlock.z, 0, toBlock.x).normalize();
				Vec3d mine = b.getPos().subtract(pp);
				if (mine.x * perp.x + mine.z * perp.z < 0) {
					perp = perp.multiply(-1); // отходим в ту сторону, где он уже стоит
				}
				watchSpot = pp.add(perp.multiply(WATCH_SIDE));
			}
			plan.spot = watchSpot;
			plan.crouch = b.getPos().distanceTo(watchSpot) <= 1.6 && !walking;
		} else {
			watchSpot = null;
		}

		// ---- взгляд и реплики при смене состояния ----
		if (plan.mode != last) {
			Session s = BoryaOnServers.session();
			if (plan.mode == Mode.HIDE && s != null && !hidSaid) {
				hidSaid = true;
				s.speak("mob_seen", 1, Map.of());
			} else if (plan.mode == Mode.WATCH && s != null && b.getRandom().nextInt(2) == 0) {
				s.speak("watch_build", 0, Map.of());
			} else if (last == Mode.HIDE && plan.mode == Mode.FOLLOW && s != null) {
				hidSaid = false;
				s.speak("mob_gone", 0, Map.of());
			}
			if (plan.mode == Mode.FOLLOW) {
				b.eyes().отпустить();
			}
			last = plan.mode;
		}
		if (plan.mode != Mode.FOLLOW && age >= lookAt) {
			lookAt = age + 5;
			if (plan.mode == Mode.HIDE && threat != null) {
				b.eyes().смотреть(threat);
			} else if (plan.mode == Mode.WATCH && lastWorkPos != null) {
				b.eyes().смотреть(lastWorkPos, false);
			}
		}
		return plan;
	}

	public void reset(BoryaEntity b) {
		threat = null;
		watchSpot = null;
		last = Mode.FOLLOW;
		hidSaid = false;
		if (b != null) {
			try {
				b.eyes().отпустить();
			} catch (RuntimeException ignored) {
			}
		}
	}
}
