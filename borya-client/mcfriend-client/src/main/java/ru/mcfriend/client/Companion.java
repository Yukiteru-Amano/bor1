package ru.mcfriend.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.donila.friend.entity.BoryaEntity;
import net.donila.friend.entity.ModEntities;
import net.donila.friend.entity.WalkerEntity;
import net.donila.friend.move.Route;
import net.donila.friend.move.Terrain;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.math.BlockPos;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.entity.MovementType;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Клиентский Боря: настоящая сущность мода, но живёт только в твоём клиентском мире.
 * Сервер о нём не знает, ничего на сервер не отправляется.
 * Двигаем его сами: идёт за тобой, иногда бродит рядом, смотрит на тебя. Он ничего не ломает,
 * не ставит, не бьёт и не берёт: это только компания и болтовня.
 */
public final class Companion {
	private static final double FOLLOW_NEAR = 3.2;
	private static final double FOLLOW_FAR = 5.5;
	private static final double SPRINT_FROM = 6.0;
	private static final double TELEPORT_FROM = 26.0;

	private static BoryaEntity current;

	/**
	 * Оригинальный движок ходьбы мода (поиск пути, прыжки, вода, двери и т. д.) живёт в WalkerEntity.mobTick
	 * и на сервере вызывается самим Minecraft. На клиенте его никто не вызывает, поэтому зовём сами.
	 * Берём именно версию из WalkerEntity (invokespecial), а не из BoryaEntity: в Боре поверх ходьбы
	 * лежат задачи (шахта, стройка, бой), а нам нужна только ходьба.
	 */
	private static final MethodHandle WALKER_TICK = findWalkerTick();
	/** Если оригинальный движок один раз упал, до конца сессии игры ходим по упрощённой схеме. */
	private static boolean useOriginal = WALKER_TICK != null;

	private static MethodHandle findWalkerTick() {
		try {
			String name = FabricLoader.getInstance().getMappingResolver()
					.mapMethodName("intermediary", "net.minecraft.class_1308", "method_5958", "()V");
			MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(BoryaEntity.class, MethodHandles.lookup());
			return lookup.findSpecial(WalkerEntity.class, name, MethodType.methodType(void.class), BoryaEntity.class);
		} catch (Throwable t) {
			BoryaOnServers.LOG.error("Не нашёл оригинальный движок ходьбы, буду ходить упрощённо", t);
			return null;
		}
	}

	private BoryaEntity borya;
	private ClientWorld world;
	private double vy;
	private Vec3d wander;
	private int wanderLeft;
	private int calm;
	private int stuck;
	private Vec3d lastPos = Vec3d.ZERO;
	private int lastOrder = -1000;
	private BlockPos lastGoal;
	private int noRoute;
	private Vec3d watchPos = Vec3d.ZERO;
	private int watchAge;
	private int idleStreak;
	private final Reflexes reflexes = new Reflexes();
	private boolean crouchNow;
	private Vec3d lastTickPos = Vec3d.ZERO;
	private int diagLines;
	private boolean helpedSaid;

	/** Это наш клиентский Боря? (нужно, чтобы не дать игроку «ударить» его через сервер) */
	public static boolean isOurs(Entity e) {
		return e != null && e == current;
	}

	public BoryaEntity entity() {
		return borya;
	}

	public boolean present() {
		return borya != null && !borya.isRemoved() && borya.getWorld() == world;
	}

	public void spawn(MinecraftClient mc) {
		ClientWorld w = mc.world;
		ClientPlayerEntity p = mc.player;
		if (w == null || p == null) {
			return;
		}
		despawn();
		BoryaEntity b = new BoryaEntity(ModEntities.BORYA, w);
		placeNear(b, p, 2.5);
		w.addEntity(b);
		borya = b;
		world = w;
		current = b;
		vy = 0;
		wander = null;
		stuck = 0;
		lastPos = b.getPos();
	}

	public void despawn() {
		reflexes.reset(borya);
		crouchNow = false;
		if (borya != null) {
			try {
				if (!borya.isRemoved() && world != null) {
					world.removeEntity(borya.getId(), Entity.RemovalReason.DISCARDED);
				}
			} catch (RuntimeException ignored) {
				// мир мог уже закрыться
			}
		}
		if (current == borya) {
			current = null;
		}
		borya = null;
		world = null;
	}

	private void placeNear(BoryaEntity b, ClientPlayerEntity p, double dist) {
		double yaw = Math.toRadians(p.getYaw());
		double x = p.getX() + Math.sin(yaw) * dist;
		double z = p.getZ() - Math.cos(yaw) * dist;
		b.refreshPositionAndAngles(x, p.getY(), z, p.getYaw(), 0.0f);
		if (!b.getWorld().isSpaceEmpty(b)) {
			b.refreshPositionAndAngles(p.getX(), p.getY(), p.getZ(), p.getYaw(), 0.0f);
		}
	}

	public void tick(MinecraftClient mc) {
		ClientPlayerEntity p = mc.player;
		if (!present() || p == null) {
			return;
		}
		BoryaEntity b = borya;
		Vec3d me = b.getPos();
		Vec3d you = p.getPos();
		double dist = Math.hypot(you.x - me.x, you.z - me.z);

		if (dist > TELEPORT_FROM || Math.abs(you.y - me.y) > 14 || me.y < mc.world.getBottomY() - 8) {
			resetEngine(b);
			placeNear(b, p, 2.5);
			vy = 0;
			return;
		}

		if (useOriginal) {
			try {
				originalTick(mc, p, dist);
				return;
			} catch (Throwable t) {
				useOriginal = false;
				BoryaOnServers.LOG.error("Оригинальная ходьба упала на клиенте. Дальше иду упрощённо (до перезапуска игры).", t);
				resetEngine(b);
			}
		}
		simpleTick(mc, p);
	}

	private static void resetEngine(BoryaEntity b) {
		try {
			b.stop();
		} catch (Throwable ignored) {
		}
	}

	// ---------- оригинальная ходьба ----------

	private void originalTick(MinecraftClient mc, ClientPlayerEntity p, double dist) throws Throwable {
		BoryaEntity b = borya;
		int age = b.age;
		boolean walking = walkingNow(b);

		Reflexes.Plan plan = reflexes.tick(mc, b, p, walking);
		BlockPos foot = p.getBlockPos();
		if (plan.mode != Reflexes.Mode.FOLLOW) {
			// прячется от врага или смотрит, как ты строишь: идём в нужную точку и приседаем
			b.догоняет(plan.run);
			calm = 0;
			if (plan.spot != null) {
				BlockPos cell = BlockPos.ofFloored(plan.spot);
				double toSpot = b.getPos().distanceTo(plan.spot);
				boolean farFromGoal = lastGoal == null || lastGoal.getSquaredDistance(cell) > 2.25;
				if (toSpot > 1.2 && farFromGoal && age - lastOrder > 10) {
					order(b, mc, cell);
				} else if (toSpot <= 1.2 && walking) {
					resetEngine(b);
					lastGoal = null;
				}
			}
		} else {
			// «догоняет»: тот же флаг, по которому оригинальный Боря бежит за хозяином (и подпрыгивает на бегу)
			b.догоняет(dist > SPRINT_FROM);

			if (dist > FOLLOW_FAR) {
				calm = 0;
				boolean stale = lastGoal == null || lastGoal.getSquaredDistance(foot) > 36.0;
				if ((!walking && age - lastOrder > 10) || (stale && age - lastOrder > 30)) {
					order(b, mc, foot);
				}
			} else if (dist < FOLLOW_NEAR && walking && lastGoal != null && lastGoal.getSquaredDistance(foot) <= 36.0) {
				// подошли достаточно близко: хватит идти
				resetEngine(b);
				lastGoal = null;
			} else if (!walking) {
				calm++;
				if (calm > 80 + b.getRandom().nextInt(160)) {
					calm = 0;
					double a = b.getRandom().nextDouble() * Math.PI * 2;
					double r = 2.0 + b.getRandom().nextDouble() * 2.5;
					order(b, mc, BlockPos.ofFloored(p.getX() + Math.cos(a) * r, p.getY(), p.getZ() + Math.sin(a) * r));
				}
			}
		}
		applyCrouch(b, plan.crouch);

		// сам движок ходьбы (поиск пути, выбор хода, прыжки, вода)
		WALKER_TICK.invoke(b);

		// то, что на сервере делает ванильный Mob вокруг этого вызова. Сам шаг (гравитация, ходьба, прыжок, вода)
		// выполняет ваниль в тике сущности: для неё включён EntityAuthority.
		b.getMoveControl().tick();
		b.getLookControl().tick();
		b.getJumpControl().tick();
		b.fallDistance = 0;

		// если ты далеко, а он стоит на месте больше 2 секунд, подключаем простой ходок (хотя бы пойдёт и с анимацией)
		Vec3d now = b.getPos();
		if (dist > FOLLOW_FAR && now.squaredDistanceTo(lastTickPos) < 0.0001) {
			idleStreak++;
		} else {
			idleStreak = 0;
		}
		lastTickPos = now;
		if (idleStreak > 40) {
			if (!helpedSaid) {
				helpedSaid = true;
				BoryaOnServers.LOG.warn("Оригинальный движок не двигает Борю, помогаю простым ходом (см. диагностику выше)");
			}
			simpleTick(mc, p);
		}
		// диагностика: раз в 5 секунд, пока он далеко (не больше 40 строк за запуск)
		if (dist > FOLLOW_FAR && b.age % 100 == 0 && diagLines < 40) {
			diagLines++;
			Route r = b.getRoute();
			BoryaOnServers.LOG.info(
					"диагностика: далеко {} бл; цель {}; идёт={}; маршрут {}/{}; думает={}; на земле={}; скорость атрибута={}; вперёд={}; скорость тела={}; ИИ выкл={}",
					(int) dist, lastGoal == null ? "нет" : lastGoal.toShortString(), walkingNow(b),
					b.getStep(), r == null ? -1 : r.size(), b.pondering(), b.isOnGround(),
					String.format("%.3f", b.getMovementSpeed()), String.format("%.3f", b.forwardSpeed),
					String.format("%.3f", b.getVelocity().horizontalLength()), b.isAiDisabled());
		}

		// сторожок: ты далеко, а он почти не двигается (яма, вода, дерево): движок застрял, ставим его рядом с тобой
		Vec3d pos = b.getPos();
		if (dist <= FOLLOW_FAR || pos.squaredDistanceTo(watchPos) > 1.0) {
			watchPos = pos;
			watchAge = b.age;
		} else if (b.age - watchAge > 120) {
			BoryaOnServers.LOG.warn("Боря застрял в {} (ты в {} блоках), ставлю рядом с тобой", b.getBlockPos().toShortString(), (int) dist);
			resetEngine(b);
			lastGoal = null;
			placeNear(b, p, 3.0);
			vy = 0;
			watchPos = b.getPos();
			watchAge = b.age;
			return;
		}

		// дороги нет слишком долго: подтянемся простым способом, чтобы не бросать тебя
		if (dist > FOLLOW_FAR && !walkingNow(b) && !b.pondering()) {
			if (++noRoute > 80) {
				simpleTick(mc, p);
			}
		} else {
			noRoute = 0;
		}
	}

	/** Присесть/встать. Позу на сервере ставит WalkerEntity, на клиенте этого не происходит, поэтому ставим сами. */
	private void applyCrouch(BoryaEntity b, boolean want) {
		if (want != crouchNow) {
			crouchNow = want;
			b.присесть(want);
		}
		EntityPose now = b.getPose();
		if (now == EntityPose.STANDING || now == EntityPose.CROUCHING) {
			EntityPose target = want ? EntityPose.CROUCHING : EntityPose.STANDING;
			if (now != target) {
				b.setPose(target);
			}
		}
	}

	private void order(BoryaEntity b, MinecraftClient mc, BlockPos target) {
		BlockPos spot = Terrain.footing(mc.world, target, b.body().height());
		lastOrder = b.age;
		lastGoal = spot;
		b.sendTo(spot);
	}

	private static boolean walkingNow(BoryaEntity b) {
		Route route = b.getRoute();
		return route != null && !route.isEmpty() && b.getStep() < route.size();
	}

	// ---------- запасной простой ходок ----------

	private void simpleTick(MinecraftClient mc, ClientPlayerEntity p) {
		BoryaEntity b = borya;
		Vec3d me = b.getPos();
		Vec3d you = p.getPos();
		double dx = you.x - me.x;
		double dz = you.z - me.z;
		double dist = Math.hypot(dx, dz);

		double speed = 0;
		double tx = 0;
		double tz = 0;
		if (dist > FOLLOW_FAR || (wander == null && dist > FOLLOW_NEAR && calm <= 0)) {
			tx = dx / dist;
			tz = dz / dist;
			speed = dist > SPRINT_FROM ? 0.27 : 0.2;
			wander = null;
			calm = 0;
		} else {
			calm++;
			if (wander == null && calm > 60 + b.getRandom().nextInt(140)) {
				double a = b.getRandom().nextDouble() * Math.PI * 2;
				double r = 1.5 + b.getRandom().nextDouble() * 2.5;
				wander = new Vec3d(you.x + Math.cos(a) * r, you.y, you.z + Math.sin(a) * r);
				wanderLeft = 80;
			}
			if (wander != null) {
				double wx = wander.x - me.x;
				double wz = wander.z - me.z;
				double wd = Math.hypot(wx, wz);
				if (wd < 0.5 || --wanderLeft <= 0) {
					wander = null;
					calm = 0;
				} else {
					tx = wx / wd;
					tz = wz / wd;
					speed = 0.11;
				}
			}
		}

		// прыжок, если упёрся в блок
		boolean onGround = b.isOnGround();
		if (onGround && b.horizontalCollision && speed > 0) {
			vy = 0.42;
		}
		if (b.isTouchingWater()) {
			vy = Math.min(0.1, vy + 0.04);
		} else {
			vy = (vy - 0.08) * 0.98;
			if (onGround && vy < 0) {
				vy = -0.0784;
			}
		}
		b.move(MovementType.SELF, new Vec3d(tx * speed, vy, tz * speed));
		b.fallDistance = 0;

		// поворот: по ходу движения, а на месте смотрим на тебя
		float want;
		float pitch = 0;
		if (speed > 0) {
			want = (float) (MathHelper.atan2(tz, tx) * 180.0 / Math.PI) - 90.0f;
		} else {
			want = (float) (MathHelper.atan2(dz, dx) * 180.0 / Math.PI) - 90.0f;
			double eye = p.getEyeY() - b.getEyeY();
			pitch = (float) -(MathHelper.atan2(eye, Math.max(0.1, dist)) * 180.0 / Math.PI);
		}
		float yaw = b.getYaw() + MathHelper.wrapDegrees(want - b.getYaw()) * 0.3f;
		b.setYaw(yaw);
		b.setHeadYaw(yaw);
		b.setPitch(MathHelper.clamp(pitch, -35f, 35f));

		// застрял? просто подойдём
		if (speed > 0 && b.getPos().squaredDistanceTo(lastPos) < 0.0004) {
			if (++stuck > 50 && dist > 6) {
				placeNear(b, p, 2.5);
				stuck = 0;
				vy = 0;
			}
		} else {
			stuck = 0;
		}
		lastPos = b.getPos();
	}
}
