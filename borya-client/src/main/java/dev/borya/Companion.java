package dev.borya;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.Random;
import java.util.UUID;

/** Следит, чтобы Боря существовал в текущем мире и был рядом. */
public final class Companion {
    private BoryaEntity entity;
    private final Eyes eyes = new Eyes();
    private final Random r = new Random();

    public BoryaEntity entity() { return entity; }

    public Eyes eyes() { return eyes; }

    public void tick(MinecraftClient mc) {
        if (mc.world == null || mc.player == null || !BoryaClient.CONFIG.visible) {
            remove();
            return;
        }
        if (entity == null || entity.isRemoved() || entity.getWorld() != mc.world) {
            spawn(mc);
        }
    }

    private void spawn(MinecraftClient mc) {
        remove();
        eyes.init(mc);
        BoryaEntity n = new BoryaEntity(mc.world, new GameProfile(UUID.randomUUID(), "Borya"));
        n.setId(-424242);
        n.teleportNear(mc.player);
        mc.world.addEntity(n);
        entity = n;
    }

    public void remove() {
        if (entity != null) {
            try { entity.discard(); } catch (Throwable ignored) {}
            entity = null;
        }
    }

    public void come(MinecraftClient mc) {
        if (entity != null && mc.player != null) entity.teleportNear(mc.player);
    }

    public void glance(Vec3d pos, int ticks) {
        if (entity != null) entity.glance(pos, ticks);
    }

    /** Боря что-то сказал: меняет выражение глаз, мяукает (спокойно или сердито), иногда подпрыгивает. */
    public void speak(boolean angry, String eye, int holdTicks) {
        eyes.express(eye, holdTicks);
        if (entity == null) return;
        if (BoryaClient.CONFIG.meow) {
            try {
                String id = angry ? "mad" + (1 + r.nextInt(5)) : "calm" + (1 + r.nextInt(6));
                SoundEvent ev = SoundEvent.of(Identifier.of("borya", id));
                entity.getWorld().playSound(entity.getX(), entity.getY(), entity.getZ(), ev, SoundCategory.NEUTRAL, 0.9f, 1.0f, false);
            } catch (Throwable ignored) {}
        }
        if (!angry && r.nextInt(8) == 0) entity.hop();
    }
}
