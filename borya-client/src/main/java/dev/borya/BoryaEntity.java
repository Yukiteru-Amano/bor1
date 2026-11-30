package dev.borya;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.util.SkinTextures;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.MovementType;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Боря: гуманоид-кот на модели игрока. Клиентская «фейковая» сущность: существует ТОЛЬКО в твоём
 * ClientWorld. Сервер о нём не знает, в пакеты он не попадает, ударить его или выбрать прицелом нельзя.
 */
public class BoryaEntity extends OtherClientPlayerEntity {
    private static final double CLOSE = 4.5, RUN_FROM = 6.0, WALK = 0.216, RUN = 0.28;

    private final Random r = new Random();
    private Vec3d lastPlayerPos, glancePos, probe, lookTarget, focusPos;
    private int glanceTicks;
    private List<BlockPos> path = new ArrayList<>();
    private int idx, replanCd, fruitless, noPath, farTicks, hopTimer, probeT, teleportWait = -1;
    private int idleTicks, idleStill, pauseLeft, lookLeft, nextLook = 120, skyCd = 600;
    private boolean wandering;
    private BlockPos goal;

    public BoryaEntity(ClientWorld world, GameProfile profile) {
        super(world, profile);
        // включаем внешние слои скина (шапка, куртка, рукава, штаны): на них нарисованы уши, хвост и лапки
        getDataTracker().set(PLAYER_MODEL_PARTS, (byte) 127);
    }

    // ---- внешний вид ----
    public SkinTextures getSkinTextures() {
        return new SkinTextures(BoryaClient.COMPANION.eyes().skinId(), null, null, null, SkinTextures.Model.WIDE, false);
    }

    public Text getDisplayName() {
        return Text.literal(BoryaClient.CONFIG.name).formatted(Formatting.AQUA);
    }

    // ---- он «призрак»: не бьётся, не толкается, не цепляется прицелом ----
    public boolean canHit() { return false; }
    public boolean isPushable() { return false; }
    public boolean isAttackable() { return false; }

    // ---- жесты ----
    public void glance(Vec3d pos, int ticks) {
        glancePos = pos;
        glanceTicks = ticks;
    }

    public void wave() {
        swingHand(Hand.MAIN_HAND);
    }

    public void hop() {
        if (isOnGround()) {
            Vec3d v = getVelocity();
            setVelocity(v.x, 0.42, v.z);
        }
    }

    // ---- жизнь ----
    @Override
    public void tick() {
        try {
            think();
        } catch (Throwable t) {
            BoryaClient.LOG.debug("think: {}", t.toString());
        }
        super.tick();
        try {
            BoryaClient.COMPANION.eyes().tick();
        } catch (Throwable t) {
            BoryaClient.LOG.debug("eyes: {}", t.toString());
        }
    }

    private void resetNav() {
        path = new ArrayList<>();
        idx = 0;
        goal = null;
        wandering = false;
        fruitless = 0;
        noPath = 0;
        farTicks = 0;
        replanCd = 0;
        probe = null;
    }

    private void think() {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (p == null || w != getWorld()) return;
        Vec3d pp = p.getPos();
        String mood = BoryaClient.MOOD.dominant();
        Eyes eyes = BoryaClient.COMPANION.eyes();

        // Телепорт только тогда, когда телепортировали ТЕБЯ (резкий скачок позиции), либо в аварийных случаях
        double pSpeed = 0;
        if (lastPlayerPos != null) {
            pSpeed = Math.hypot(pp.x - lastPlayerPos.x, pp.z - lastPlayerPos.z);
            if (pp.distanceTo(lastPlayerPos) > 10 && !p.isFallFlying() && p.getVehicle() == null && teleportWait < 0) {
                teleportWait = 15 + r.nextInt(25);
                if (BoryaClient.BRAIN != null) BoryaClient.BRAIN.onPlayerTeleport();
            }
        }
        lastPlayerPos = pp;
        if (teleportWait >= 0) {
            teleportWait--;
            if (teleportWait < 0) {
                teleportNear(p);
                resetNav();
                return;
            }
        }

        double dist = getPos().distanceTo(pp);
        double dy = pp.y - getY();
        if (dist > BoryaClient.CONFIG.farTeleport) farTicks++; else farTicks = 0;
        if (farTicks > 600 || (noPath > 900 && dist > 20) || getY() < pp.y - 40 || isInLava()) {
            teleportNear(p);
            resetNav();
            if (BoryaClient.BRAIN != null) BoryaClient.BRAIN.onCatchUp();
            return;
        }

        if (pSpeed > 0.08) wandering = false;
        double leash = (wandering && pSpeed < 0.03) ? 12.0 : CLOSE;
        boolean close = dist <= leash && Math.abs(dy) < 3.5;

        focusPos = p.getEyePos();
        if (glanceTicks > 0 && glancePos != null) {
            focusPos = glancePos;
            glanceTicks--;
        }

        double speedH = close ? idleStep(w, p, pp, pSpeed, mood) : followStep(w, p, pp, dist);

        // повороты
        if (speedH > 0.03) {
            idleTicks = 0;
            Vec3d v = getVelocity();
            float yaw = (float) (Math.toDegrees(MathHelper.atan2(v.z, v.x)) - 90.0);
            setYaw(approach(getYaw(), yaw, 35f));
            setPitch(approach(getPitch(), 0f, 8f));
            setHeadYaw(getYaw());
        } else {
            idleTicks++;
            lookToward(focusPos, glanceTicks > 0 ? 20f : 14f);
        }

        // глаза: зрачки смотрят на цель независимо от головы
        Vec3d eye = getEyePos();
        double ex = focusPos.x - eye.x, ey = focusPos.y - eye.y, ez = focusPos.z - eye.z;
        double eh = Math.sqrt(ex * ex + ez * ez);
        float ty = (float) (MathHelper.atan2(ez, ex) * 57.29577951308232) - 90f;
        float tp = (float) -(MathHelper.atan2(ey, eh) * 57.29577951308232);
        eyes.setGaze(-MathHelper.clamp(MathHelper.wrapDegrees(ty - getHeadYaw()) / 35f, -1f, 1f),
                MathHelper.clamp((tp - getPitch()) / 25f, -1f, 1f));
        eyes.setState(mood, idleTicks > 1200);

        setSprinting(speedH > 0.25);
        setSneaking(p.isSneaking());

        if (idleTicks > 100 && isOnGround() && r.nextInt(420) == 0) hop();
        if (idleTicks > 60 && r.nextInt(600) == 0) wave();
        if ("happy".equals(mood) && idleTicks > 40 && isOnGround() && r.nextInt(150) == 0) hop();
    }

    // ------------------------------------------------------------------ следование (как у автора: кольцо 2-4 блока)

    private double followStep(ClientWorld w, ClientPlayerEntity p, Vec3d pp, double dist) {
        wandering = false;
        idleStill = 0;
        lookLeft = 0;
        if (--replanCd <= 0) {
            replanCd = 10;
            boolean stale = goal == null || idx >= path.size()
                    || goal.getSquaredDistance(pp.x, pp.y, pp.z) > 4.5 * 4.5;
            if (stale) plan(w, ringGoal(w, pp), true);
        }
        return walkPath(dist > RUN_FROM ? RUN : WALK, pp, dist);
    }

    /** Точка на кольце 2-4 блока вокруг тебя, ближайшая к Боре. */
    private BlockPos ringGoal(ClientWorld w, Vec3d pp) {
        BlockPos best = null;
        double bd = 1e18;
        for (int i = 0; i < 14; i++) {
            double a = r.nextDouble() * Math.PI * 2;
            double rad = 2.0 + r.nextDouble() * 2.0;
            BlockPos g = Router.ground(w, MathHelper.floor(pp.x + Math.cos(a) * rad), MathHelper.floor(pp.y) + 1,
                    MathHelper.floor(pp.z + Math.sin(a) * rad));
            if (g == null) continue;
            double d = g.getSquaredDistance(getX(), getY(), getZ());
            if (d < bd) { bd = d; best = g; }
        }
        return best;
    }

    private void plan(ClientWorld w, BlockPos g, boolean countFails) {
        if (g == null) {
            if (countFails) { fruitless++; noPath += 10; }
            path = new ArrayList<>();
            return;
        }
        goal = g;
        if (getBlockPos().equals(g)) {
            path = new ArrayList<>();
            idx = 0;
            noPath = 0;
            return;
        }
        List<BlockPos> found = Router.find(w, getBlockPos(), g);
        if (found == null || found.isEmpty()) {
            if (countFails) { fruitless++; noPath += 10; }
            path = new ArrayList<>();
        } else {
            path = found;
            idx = 0;
            fruitless = 0;
            noPath = 0;
        }
    }

    /** Идёт по маршруту; если маршрута нет, то напрямик к тебе. Возвращает горизонтальную скорость. */
    private double walkPath(double speedBase, Vec3d pp, double dist) {
        double vx = 0, vz = 0;
        boolean jump = false, up = false;

        while (idx < path.size()) {
            BlockPos b = path.get(idx);
            double ddx = b.getX() + 0.5 - getX(), ddz = b.getZ() + 0.5 - getZ();
            if (Math.hypot(ddx, ddz) < 0.4 && Math.abs(b.getY() - getY()) < 1.3) idx++; else break;
        }
        if (idx < path.size()) {
            BlockPos b = path.get(idx);
            double ddx = b.getX() + 0.5 - getX(), ddz = b.getZ() + 0.5 - getZ();
            double hw = Math.hypot(ddx, ddz);
            double speed = speedBase;
            if (idx == path.size() - 1 && hw < 0.9) speed *= Math.max(0.3, hw / 0.9);
            if (hw > 1e-4) { vx = ddx / hw * speed; vz = ddz / hw * speed; }
            if (b.getY() > getY() + 0.5) { up = true; if (hw < 1.4) jump = true; }
        } else if ((goal == null || fruitless >= 3) && dist > CLOSE) {
            // пути нет: идёт напрямик (как запасной вариант)
            double ddx = pp.x - getX(), ddz = pp.z - getZ();
            double hw = Math.hypot(ddx, ddz);
            if (hw > 1e-4) { vx = ddx / hw * speedBase; vz = ddz / hw * speedBase; }
        }

        // застрял? (40 тиков, как у автора) -> пересчитать маршрут
        if (++probeT >= 40) {
            probeT = 0;
            if (probe != null && idx < path.size() && probe.squaredDistanceTo(getPos()) < 0.09) {
                fruitless++;
                path = new ArrayList<>();
                goal = null;
                replanCd = 0;
            }
            probe = getPos();
        }
        return physics(vx, vz, jump, up);
    }

    // ------------------------------------------------------------------ рядом с тобой: стоит, смотрит, бродит

    private double idleStep(ClientWorld w, ClientPlayerEntity p, Vec3d pp, double pSpeed, String mood) {
        idleStill = pSpeed < 0.02 ? idleStill + 1 : 0;
        if (skyCd > 0) skyCd--;
        double moved = 0;

        if (wandering) {
            if (idx >= path.size()) {
                wandering = false;
                pauseLeft = 40 + r.nextInt(260);
                moved = physics(0, 0, false, false);
            } else {
                moved = walkPath(WALK * 0.8, pp, 0);
            }
        } else {
            if (pauseLeft > 0) pauseLeft--;
            else if (idleStill > 80 && !"scared".equals(mood) && r.nextInt(150) == 0) startWander(w, pp);
            moved = physics(0, 0, false, false);
        }

        // осматривается: на тебя, вокруг, на что-то интересное, иногда в небо
        if (moved < 0.03) {
            if (lookLeft > 0) {
                lookLeft--;
                if (lookTarget != null && glanceTicks <= 0) focusPos = lookTarget;
                if (lookLeft == 0) nextLook = 100 + r.nextInt(140);
            } else if (--nextLook <= 0) {
                startLook(p);
            }
        }
        return moved;
    }

    private void startWander(ClientWorld w, Vec3d pp) {
        for (int i = 0; i < 8; i++) {
            double a = r.nextDouble() * Math.PI * 2;
            double rad = 4.0 + r.nextDouble() * 6.0;
            BlockPos g = Router.ground(w, MathHelper.floor(pp.x + Math.cos(a) * rad), MathHelper.floor(pp.y) + 1,
                    MathHelper.floor(pp.z + Math.sin(a) * rad));
            if (g == null) continue;
            List<BlockPos> found = Router.find(w, getBlockPos(), g);
            if (found != null && !found.isEmpty()) {
                path = found;
                idx = 0;
                goal = g;
                wandering = true;
                return;
            }
        }
        pauseLeft = 100;
    }

    private void startLook(ClientPlayerEntity p) {
        Vec3d eye = getEyePos();
        int roll = r.nextInt(100);
        Vec3d interest = BoryaClient.BRAIN != null ? BoryaClient.BRAIN.interest() : null;
        if (skyCd <= 0 && roll < 20) {
            lookTarget = new Vec3d(eye.x + (r.nextDouble() - 0.5) * 10, eye.y + 60, eye.z + (r.nextDouble() - 0.5) * 10);
            lookLeft = 60 + r.nextInt(40);
            skyCd = 1200 + r.nextInt(1800);
            if (BoryaClient.BRAIN != null) BoryaClient.BRAIN.onSkyLook();
        } else if (roll < 55 && interest != null) {
            lookTarget = interest;
            lookLeft = 30 + r.nextInt(30);
        } else {
            double a = Math.toRadians(getYaw() + (r.nextDouble() - 0.5) * 270.0);
            lookTarget = new Vec3d(eye.x - Math.sin(a) * 8, eye.y + (r.nextDouble() - 0.3) * 3, eye.z + Math.cos(a) * 8);
            lookLeft = 30 + r.nextInt(30);
        }
    }

    // ------------------------------------------------------------------ физика

    private double physics(double vx, double vz, boolean jumpWanted, boolean upWanted) {
        boolean water = isTouchingWater();
        if (water) { vx *= 0.5; vz *= 0.5; }
        Vec3d cur = getVelocity();
        double vy;
        if (isSubmergedInWater()) vy = 0.08;
        else if (water) vy = 0.0;
        else if (isOnGround()) vy = -0.08;
        else vy = (cur.y - 0.08) * 0.98;

        if (hopTimer > 0) hopTimer--;
        boolean blocked = (vx != 0 || vz != 0) && horizontalCollision;
        if ((jumpWanted || blocked) && (isOnGround() || water) && hopTimer == 0) {
            vy = 0.42;
            hopTimer = 6;
        }
        move(MovementType.SELF, new Vec3d(vx, vy, vz));
        setVelocity(vx * 0.5, vy, vz * 0.5);
        return Math.hypot(vx, vz);
    }

    public void teleportNear(ClientPlayerEntity p) {
        Vec3d pp = p.getPos();
        resetNav();
        puff(getX(), getY(), getZ());
        for (int i = 0; i < 14; i++) {
            double a = r.nextDouble() * Math.PI * 2;
            double d = 1.8 + r.nextDouble() * 1.2;
            double x = pp.x + Math.cos(a) * d, z = pp.z + Math.sin(a) * d;
            for (double dy : new double[]{0, 1, -1, 2}) {
                double y = pp.y + dy;
                Box b = new Box(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
                if (getWorld().isSpaceEmpty(this, b)) {
                    arrive(x, y, z, p);
                    return;
                }
            }
        }
        arrive(pp.x, pp.y, pp.z, p);
    }

    private void arrive(double x, double y, double z, ClientPlayerEntity p) {
        refreshPositionAndAngles(x, y, z, p.getYaw() + 180f, 0f);
        setVelocity(Vec3d.ZERO);
        fallDistance = 0f;
        probe = null;
        puff(x, y, z);
    }

    private void puff(double x, double y, double z) {
        try {
            for (int i = 0; i < 10; i++) {
                getWorld().addParticle(ParticleTypes.PORTAL,
                        x + (r.nextDouble() - 0.5), y + 0.2 + r.nextDouble() * 1.6, z + (r.nextDouble() - 0.5),
                        (r.nextDouble() - 0.5) * 0.4, 0.1, (r.nextDouble() - 0.5) * 0.4);
            }
        } catch (Throwable ignored) {}
    }

    private void lookToward(Vec3d pos, float maxStep) {
        Vec3d eye = getEyePos();
        double dx = pos.x - eye.x, dy = pos.y - eye.y, dz = pos.z - eye.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float ty = (float) (MathHelper.atan2(dz, dx) * 57.29577951308232) - 90f;
        float tp = (float) -(MathHelper.atan2(dy, h) * 57.29577951308232);
        setYaw(approach(getYaw(), ty, maxStep));
        setPitch(approach(getPitch(), MathHelper.clamp(tp, -60f, 60f), maxStep));
        setHeadYaw(getYaw());
    }

    private static float approach(float cur, float target, float maxStep) {
        float d = MathHelper.wrapDegrees(target - cur);
        d = MathHelper.clamp(d, -maxStep, maxStep);
        return cur + d;
    }

    private static double lerpAngle(double a, double b, double t) {
        double d = ((b - a) % 360 + 540) % 360 - 180;
        return a + d * t;
    }
}
